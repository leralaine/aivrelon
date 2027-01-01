package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

/** Reads the rows of one table of an SQLite file, as VS Code keeps its state (`state.vscdb`), without a driver: the
  * file is read whole and never written. Only what such a file needs is understood: tables, overflow pages and the
  * usual kinds of values. What the write-ahead log holds and has not been written back yet is not seen.
  */
object SqliteRead:
  final class SqliteError(message: String) extends Exception(message)

  /** Larger files are not state files. */
  val limit: Long = 64L << 20

  /** The rows of `table`, each as its values: null, Long, Double, String or Array[Byte]. */
  def rows(file: Path, table: String): Vector[Vector[Any]] =
    if Files.size(file) > limit then throw SqliteError("The file is larger than a state file.")
    read(Files.readAllBytes(file), table)

  def read(bytes: Array[Byte], table: String): Vector[Vector[Any]] =
    if bytes.length < 100 || String(bytes, 0, 15, UTF_8) != "SQLite format 3" then
      throw SqliteError("This is not an SQLite file.")
    val pageSize = short(bytes, 16) match
      case 1    => 65536
      case size => size
    if pageSize < 512 || (pageSize & (pageSize - 1)) != 0 then throw SqliteError("The page size is not valid.")
    val usable = pageSize - (bytes(20) & 0xff)
    val pages = bytes.length / pageSize

    def page(number: Int): Int =
      if number < 1 || number > pages then throw SqliteError(s"Page $number is outside the file.")
      (number - 1) * pageSize

    /** The payload of a cell: the part on the page and the overflow pages after it. */
    def payload(at: Int, size: Long): Array[Byte] =
      if size > limit then throw SqliteError("A value is larger than the file.")
      val total = size.toInt
      val most = usable - 35
      val least = (usable - 12) * 32 / 255 - 23
      val local =
        if total <= most then total
        else
          val k = least + (total - least) % (usable - 4)
          if k <= most then k else least
      val out = new Array[Byte](total)
      if at + local > bytes.length then throw SqliteError("A cell goes past the end of the file.")
      System.arraycopy(bytes, at, out, 0, local)
      var done = local
      var next = if local < total then int(bytes, at + local) else 0
      var seen = Set.empty[Int]
      while done < total do
        if next == 0 || seen(next) then throw SqliteError("An overflow chain is broken.")
        seen += next
        val start = page(next)
        val count = math.min(usable - 4, total - done)
        System.arraycopy(bytes, start + 4, out, done, count)
        done += count
        next = int(bytes, start)
      out

    /** Every payload of the table b-tree that starts at `root`, in the order of the keys. */
    def walk(root: Int): Vector[Array[Byte]] =
      val found = Vector.newBuilder[Array[Byte]]
      var seen = Set.empty[Int]
      def visit(number: Int, depth: Int): Unit =
        if depth > 40 || seen(number) then throw SqliteError("The tree of a table is broken.")
        seen += number
        val start = page(number)
        val header = if number == 1 then start + 100 else start
        val kind = bytes(header) & 0xff
        val cells = short(bytes, header + 3)
        val interior = kind == 0x05
        if kind != 0x05 && kind != 0x0d then throw SqliteError(s"Page $number is not a page of a table.")
        val pointers = header + (if interior then 12 else 8)
        (0 until cells).foreach { index =>
          val cell = start + short(bytes, pointers + 2 * index)
          if interior then visit(int(bytes, cell), depth + 1)
          else
            val (size, afterSize) = varint(bytes, cell)
            val (_, afterKey) = varint(bytes, afterSize)
            found += payload(afterKey, size)
        }
        if interior then visit(int(bytes, header + 8), depth + 1)
      visit(root, 0)
      found.result()

    val schema = walk(1).map(record)
    val root = schema.collectFirst {
      case Vector("table", name: String, _, root: Long, _*) if name.equalsIgnoreCase(table) => root.toInt
    }.getOrElse(throw SqliteError(s"The file has no table $table."))
    walk(root).map(record)

  /** The values of one record. */
  def record(bytes: Array[Byte]): Vector[Any] =
    val (headerSize, first) = varint(bytes, 0)
    val types = Vector.newBuilder[Long]
    var at = first
    while at < headerSize do
      val (kind, next) = varint(bytes, at)
      types += kind
      at = next
    var data = headerSize.toInt
    types.result().map { kind =>
      def signed(length: Int): Long =
        var value = bytes(data).toLong // the first byte keeps the sign
        (1 until length).foreach(i => value = (value << 8) | (bytes(data + i) & 0xff))
        data += length
        value
      kind match
        case 0                          => null
        case 1                          => signed(1)
        case 2                          => signed(2)
        case 3                          => signed(3)
        case 4                          => signed(4)
        case 5                          => signed(6)
        case 6                          => signed(8)
        case 7                          => java.lang.Double.longBitsToDouble(signed(8))
        case 8                          => 0L
        case 9                          => 1L
        case n if n >= 12 && n % 2 == 0 =>
          val length = ((n - 12) / 2).toInt
          val value = java.util.Arrays.copyOfRange(bytes, data, data + length)
          data += length
          value
        case n if n >= 13 =>
          val length = ((n - 13) / 2).toInt
          val value = String(bytes, data, length, UTF_8)
          data += length
          value
        case n => throw SqliteError(s"Unknown kind of value $n.")
    }

  /** A value as text: SQLite keeps text as either TEXT or BLOB, as VS Code writes it. */
  def text(value: Any): Option[String] = value match
    case text: String       => Some(text)
    case bytes: Array[Byte] => Some(String(bytes, UTF_8))
    case _                  => None

  private def short(bytes: Array[Byte], at: Int): Int = ((bytes(at) & 0xff) << 8) | (bytes(at + 1) & 0xff)
  private def int(bytes: Array[Byte], at: Int): Int =
    ((bytes(at) & 0xff) << 24) | ((bytes(at + 1) & 0xff) << 16) | ((bytes(at + 2) & 0xff) << 8) | (bytes(at + 3) & 0xff)

  /** A number of one to nine bytes, high bits first; returns it and where the next thing starts. */
  private def varint(bytes: Array[Byte], start: Int): (Long, Int) =
    var value = 0L
    var at = start
    var count = 0
    while count < 8 && (bytes(at) & 0x80) != 0 do
      value = (value << 7) | (bytes(at) & 0x7f)
      at += 1
      count += 1
    if count == 8 then ((value << 8) | (bytes(at) & 0xff), at + 1)
    else ((value << 7) | (bytes(at) & 0x7f), at + 1)
