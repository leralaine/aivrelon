package forge

import java.io.{BufferedInputStream, BufferedOutputStream, DataInputStream, DataOutputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption}
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** What is remembered about a project between questions and between starts, in `~/.aivrelon/index`, never in the
  * project. Everything here can be thrown away: an entry counts only while its file has the same time and size.
  */
object ProjectIndex:
  def folder: Path = Path.of(System.getProperty("user.home"), ".aivrelon", "index")
  def file(root: Path, kind: String): Path =
    folder.resolve(ChangeSets.hash(root.toAbsolutePath.toString.getBytes(UTF_8)).take(24) + "." + kind)

  /** When a file was written and how long it is; empty when that cannot be told. */
  def stamp(path: Path): String = Try(s"${Files.getLastModifiedTime(path).toInstant}:${Files.size(path)}").getOrElse("")

  /** Written beside and moved over, for the person alone. A failure only means the next start is a cold one. */
  def write(to: Path)(content: DataOutputStream => Unit): Unit =
    Try {
      if PlatformTools.windows then Files.createDirectories(to.getParent)
      else
        Files.createDirectories(
          to.getParent,
          PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        )
      val temp = Files.createTempFile(to.getParent, "index-", ".tmp")
      try
        Using.resource(DataOutputStream(BufferedOutputStream(Files.newOutputStream(temp))))(content)
        Files.move(temp, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
      finally Files.deleteIfExists(temp)
    }
    ()

  def read(from: Path)(content: DataInputStream => Unit): Unit =
    if Files.isRegularFile(from) then
      Problems.ignore("An index that cannot be read is built again")(
        Using.resource(DataInputStream(BufferedInputStream(Files.newInputStream(from))))(content)
      )
      ()

  /** Projects that were not looked at for a month leave nothing behind. */
  def tidy(now: Long = System.currentTimeMillis()): Unit =
    Try(Using.resource(Files.list(folder))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
      .filter(found => Try(Files.getLastModifiedTime(found).toMillis < now - 30L * 86400000).getOrElse(false))
      .foreach(found => Try(Files.delete(found)))

/** For each file, which runs of three letters it has, as a small set of bits: a search for a text skips the files that
  * cannot have it without opening them. It may say "perhaps" too often, never "no" wrongly.
  */
final class SearchIndex(root: Path):
  private val known = ConcurrentHashMap[String, (String, Array[Long])]()
  @volatile private var changed = false
  private val store = ProjectIndex.file(root, "search")
  ProjectIndex.read(store) { in =>
    if in.readInt() == 2 then
      (0 until in.readInt()).foreach { _ =>
        val (name, stamp) = (in.readUTF(), in.readUTF())
        known.put(name, stamp -> Array.fill(in.readInt().max(0).min(1024))(in.readLong()))
      }
  }

  // As a search that ignores case sees it.
  private def folded(point: Int): Int = Character.toLowerCase(Character.toUpperCase(point))
  private def places(text: String)(each: Int => Unit): Unit =
    var (first, second, i) = (0, 0, 0)
    var seen = 0
    while i < text.length do
      // A whole letter, also one that Java keeps as two halves.
      val point = text.codePointAt(i)
      val third = folded(point)
      if seen >= 2 then
        val mixed = (first * 31 * 31 + second * 31 + third) * 0x9e3779b1
        each(mixed ^ (mixed >>> 15))
      first = second
      second = third
      seen += 1
      i += Character.charCount(point)

  private def bits(text: String): Array[Long] =
    // Eight bits for a letter keep the wrong "perhaps" rare; large files stop at 64 thousand bits.
    val longs = Integer.highestOneBit((text.length / 8).max(8).min(1024))
    val made = new Array[Long](longs)
    places(text) { hash =>
      val bit = hash & (longs * 64 - 1)
      made(bit >>> 6) |= 1L << bit
    }
    made

  /** False only when the file as it is on the disk now was seen and cannot hold the text. */
  def mayHold(name: String, stamp: String, wanted: String): Boolean =
    wanted.length < 3 || stamp.isEmpty || Option(known.get(name)).filter(_._1 == stamp).forall { (_, set) =>
      var all = true
      places(wanted) { hash =>
        val bit = hash & (set.length * 64 - 1)
        if (set(bit >>> 6) & (1L << bit)) == 0 then all = false
      }
      all
    }

  /** `stamp` is from before the text was read: a change in between only makes the entry count as old. */
  def learn(name: String, stamp: String, text: String): Unit =
    if stamp.nonEmpty && Option(known.get(name)).forall(_._1 != stamp) then
      known.put(name, stamp -> bits(text))
      changed = true

  def save(present: String => Boolean): Unit = synchronized {
    if changed then
      changed = false
      val entries = known.asScala.toVector.filter((name, _) => present(name))
      ProjectIndex.write(store) { out =>
        out.writeInt(2)
        out.writeInt(entries.size)
        entries.foreach { case (name, (stamp, set)) =>
          out.writeUTF(name)
          out.writeUTF(stamp)
          out.writeInt(set.length)
          set.foreach(out.writeLong)
        }
      }
  }

  /** The files that may hold `wanted`, each with its text. What the editor holds is taken as it is; the others are read
    * from the disk only when the index cannot rule them out.
    */
  def texts(
    files: Iterator[(SourceFile, Option[String], Option[Path])],
    wanted: String,
    peek: SourceFile => String
  ): Iterator[(String, String)] =
    files.flatMap { (file, held, path) =>
      held match
        case Some(text) => Some(file.name -> text)
        case None       =>
          val stamp = path.fold("")(ProjectIndex.stamp)
          if !mayHold(file.name, stamp, wanted) then None
          else
            val text = Try(peek(file)).toOption
            text.foreach(learn(file.name, stamp, _))
            text.map(file.name -> _)
    }
