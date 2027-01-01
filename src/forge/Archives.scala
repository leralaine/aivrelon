package forge

import java.io.{BufferedInputStream, InputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.{GZIPInputStream, ZipFile}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Unpacks the archives tools come in: zip, tar.gz and a single gzip file. Nothing may leave the target folder: a path
  * with `..` or an absolute path stops it, and so does a link that points outside the folder. What was unpacked before
  * the stop is removed by the caller with the folder.
  */
object Archives:
  enum Kind:
    /** Package: aivrelon's own format (`Packages`), in which the packs of aivrelon's code come. */
    case Zip, TarGz, Gzip, Package

    /** The single file a gzip holds is named by the caller. */
    def title: String = this match
      case Zip     => "zip"
      case TarGz   => "tar.gz"
      case Gzip    => "gzip"
      case Package => "aivrelon package"

  object Kind:
    def of(name: String): Option[Kind] =
      val lower = name.toLowerCase(java.util.Locale.ROOT)
      if lower.endsWith(".zip") then Some(Zip)
      else if lower.endsWith(".tar.gz") || lower.endsWith(".tgz") then Some(TarGz)
      else if lower.endsWith(".gz") then Some(Gzip)
      else if lower.endsWith(Packages.extension) then Some(Package)
      else None

  /** No tool needs more: a JDK has about 500 files, the .NET SDK about 5000. */
  val maxFiles = 100000
  val maxBytes: Long = 4L * 1024 * 1024 * 1024

  /** Unpacks `archive` into `target`, which must exist and be empty. `single` names the file of a gzip. */
  def unpack(archive: Path, kind: Kind, target: Path, single: String = "program"): Unit =
    val root = target.toAbsolutePath.normalize
    kind match
      case Kind.Zip   => zip(archive, root)
      case Kind.TarGz =>
        Using.resource(GZIPInputStream(BufferedInputStream(Files.newInputStream(archive))))(tar(_, root))
      case Kind.Gzip =>
        val file = inside(root, single)
        Using.resource(GZIPInputStream(BufferedInputStream(Files.newInputStream(archive))))(in => write(in, file, 0))
        executable(file)
      case Kind.Package =>
        unpackPackage(archive, root)
        ()

  /** Unpacks a package of the kind `pack` with the checks of [[Packages.read]] into `target`, which must exist and be
    * empty.
    */
  def unpackPackage(archive: Path, target: Path): PackageManifest =
    val root = target.toAbsolutePath.normalize
    Files.delete(root)
    val manifest =
      Packages.read(archive, None, root, ContentPacks.limits).fold(reason => throw ArchiveError(reason), identity)
    if manifest.kind != "pack" then
      PluginRepositories.deleteTree(root)
      throw ArchiveError(s"The package is a ${manifest.kind}, not a pack.")
    manifest

  /** The path of an entry inside `root`, or a failure when it would leave it. */
  private[forge] def inside(root: Path, name: String): Path =
    val clean = name.replace('\\', '/').stripPrefix("./")
    if clean.isEmpty || clean.startsWith("/") || clean.contains(':') || clean.contains(0.toChar) then
      throw ArchiveError(s"The archive has an unsafe path: \"${name.take(80)}\".")
    if clean.split('/').exists(part => part == "..") then
      throw ArchiveError(s"The archive has an unsafe path: \"${name.take(80)}\".")
    val file = root.resolve(clean).normalize
    if !file.startsWith(root) then throw ArchiveError(s"The archive has an unsafe path: \"${name.take(80)}\".")
    file

  /** A folder on the way to the file that is a link would let the file land elsewhere. */
  private def parents(root: Path, file: Path): Unit =
    var at = file.getParent
    while at != null && at.startsWith(root) && at != root do
      if Files.isSymbolicLink(at) then
        throw ArchiveError(s"The archive writes through a link: \"${root.relativize(file)}\".")
      at = at.getParent
    Files.createDirectories(file.getParent)

  private def write(in: InputStream, file: Path, before: Long): Long =
    Using.resource(Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) { out =>
      val buffer = new Array[Byte](65536)
      var written = 0L
      var count = in.read(buffer)
      while count >= 0 do
        written += count
        if before + written > maxBytes then throw ArchiveError("The archive unpacks to more than 4 GB.")
        out.write(buffer, 0, count)
        count = in.read(buffer)
      written
    }

  private def zip(archive: Path, root: Path): Unit =
    val modes = Packages.centralDirectory(archive).map(listed => listed.name -> listed.mode).toMap
    Using.resource(ZipFile(archive.toFile, UTF_8)) { file =>
      val entries = file.entries().asScala.toVector
      if entries.size > maxFiles then throw ArchiveError(s"The archive has more than $maxFiles files.")
      var total = 0L
      entries.foreach { entry =>
        val target = inside(root, entry.getName)
        // Unix keeps the kind of the file in the upper half of the external attributes: 0xA000 is a link.
        val mode = modes.getOrElse(entry.getName, 0)
        if (mode & 0xf000) == 0xa000 then
          val link = Using.resource(file.getInputStream(entry))(in => String(in.readNBytes(4096), UTF_8))
          symlink(root, target, link)
        else if entry.isDirectory then
          parents(root, target.resolve("x"))
        else
          parents(root, target)
          total += Using.resource(file.getInputStream(entry))(write(_, target, total))
          if (mode & 0x40) != 0 then executable(target)
      }
    }

  /** Reads a tar stream: ustar, GNU long names and pax paths. Only files, folders and links are unpacked. */
  private[forge] def tar(in: InputStream, root: Path): Unit =
    val header = new Array[Byte](512)
    var longName: Option[String] = None
    var longLink: Option[String] = None
    var files = 0
    var total = 0L
    def full(bytes: Array[Byte]): Boolean =
      var read = 0
      while read < bytes.length do
        val count = in.read(bytes, read, bytes.length - read)
        if count < 0 then
          if read == 0 then return false
          throw ArchiveError("The archive ends too early.")
        read += count
      true
    def text(from: Int, length: Int): String =
      val part = header.slice(from, from + length)
      String(part.takeWhile(_ != 0), UTF_8)
    def octal(from: Int, length: Int): Long =
      val raw = header.slice(from, from + length)
      if (raw(0) & 0x80) != 0 then raw.drop(1).foldLeft(0L)((sum, byte) => sum << 8 | (byte & 0xff))
      else
        val digits = String(raw, UTF_8).trim.takeWhile(char => char >= '0' && char <= '7')
        if digits.isEmpty then 0L else java.lang.Long.parseLong(digits, 8)
    def body(size: Long): Array[Byte] =
      if size > 1024 * 1024 then throw ArchiveError("A header of the archive is too long.")
      val bytes = new Array[Byte](size.toInt)
      if !full(bytes) then throw ArchiveError("The archive ends too early.")
      skip((512 - size % 512) % 512)
      bytes
    def skip(count: Long): Unit =
      var left = count
      while left > 0 do
        val skipped = in.skip(left)
        if skipped <= 0 then
          if in.read() < 0 then throw ArchiveError("The archive ends too early.")
          left -= 1
        else left -= skipped
    var done = false
    while !done do
      if !full(header) then done = true
      else if header.forall(_ == 0) then done = true
      else
        val size = octal(124, 12)
        val kind = header(156).toChar
        val prefix = text(345, 155)
        val plain = text(0, 100)
        val name = longName.getOrElse(if prefix.isEmpty then plain else prefix + "/" + plain)
        val link = longLink.getOrElse(text(157, 100))
        val mode = octal(100, 8)
        longName = None
        longLink = None
        kind match
          case 'L' => longName = Some(String(body(size), UTF_8).takeWhile(_ != 0))
          case 'K' => longLink = Some(String(body(size), UTF_8).takeWhile(_ != 0))
          case 'x' =>
            val fields = pax(String(body(size), UTF_8))
            longName = fields.get("path")
            longLink = fields.get("linkpath")
          case 'g'                  => skip(size + (512 - size % 512) % 512)
          case '0' | '\u0000' | '7' =>
            files += 1
            if files > maxFiles then throw ArchiveError(s"The archive has more than $maxFiles files.")
            val target = inside(root, name)
            parents(root, target)
            total += write(BoundedStream(in, size), target, total)
            skip((512 - size % 512) % 512)
            if (mode & 0x40) != 0 then executable(target)
          case '5' =>
            parents(root, inside(root, name).resolve("x"))
            skip(size + (512 - size % 512) % 512)
          case '2' =>
            symlink(root, inside(root, name), link)
            skip(size + (512 - size % 512) % 512)
          case '1' =>
            val target = inside(root, name)
            val source = inside(root, link)
            parents(root, target)
            if !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) then
              throw ArchiveError(s"The archive links \"${name.take(80)}\" to a file it does not have.")
            Files.copy(source, target)
            skip(size + (512 - size % 512) % 512)
          case other =>
            throw ArchiveError(s"The archive holds \"${name.take(80)}\" of a kind aivrelon does not unpack ($other).")

  /** `length key=value\n` records of a pax header. */
  private def pax(text: String): Map[String, String] =
    text.linesIterator.flatMap { line =>
      val record = line.dropWhile(_ != ' ').drop(1)
      record.indexOf('=') match
        case -1 => None
        case at => Some(record.take(at) -> record.drop(at + 1))
    }.toMap

  /** A link whose target, seen from where the link lies, stays inside the folder. */
  private def symlink(root: Path, at: Path, target: String): Unit =
    if target.isEmpty || target.startsWith("/") || target.contains(':') || target.contains('\\') then
      throw ArchiveError(s"The archive has a link that points outside: \"${root.relativize(at)}\".")
    val resolved = at.getParent.resolve(target).normalize
    if !resolved.startsWith(root) then
      throw ArchiveError(s"The archive has a link that points outside: \"${root.relativize(at)}\".")
    parents(root, at)
    Files.createSymbolicLink(at, Path.of(target))

  /** Lets the owner and everyone run the file, as `chmod +x` does. Windows has no such bit. */
  def executable(file: Path): Unit =
    if Files.getFileStore(file).supportsFileAttributeView("posix") then
      val now = Files.getPosixFilePermissions(file)
      now.addAll(java.util.Set.of(
        PosixFilePermission.OWNER_EXECUTE,
        PosixFilePermission.GROUP_EXECUTE,
        PosixFilePermission.OTHERS_EXECUTE
      ))
      Files.setPosixFilePermissions(file, now)

/** Reads no more than `size` bytes of the stream, and fails when it has fewer. */
private final class BoundedStream(in: InputStream, size: Long) extends InputStream:
  private var left = size
  override def read(): Int =
    if left <= 0 then -1
    else
      val byte = in.read()
      if byte < 0 then throw ArchiveError("The archive ends too early.")
      left -= 1
      byte
  override def read(buffer: Array[Byte], offset: Int, length: Int): Int =
    if left <= 0 then -1
    else
      val count = in.read(buffer, offset, math.min(length.toLong, left).toInt)
      if count < 0 then throw ArchiveError("The archive ends too early.")
      left -= count
      count

/** An archive that cannot be unpacked. The message is for the user. */
final class ArchiveError(message: String) extends Exception(message)
