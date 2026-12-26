package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** A file as it was before a save. `time` is in milliseconds. */
final case class Version(time: Long, path: Path):
  def text: String = Files.readString(path)

/** Earlier versions of saved files, without Git. They stay on this computer, outside of the project, for its owner only. */
final class LocalHistory(home: Path, most: Int = 50, days: Int = 30):
  private def folder(file: Path): Path =
    home.resolve(MessageDigest.getInstance("SHA-256").digest(file.toString.getBytes(UTF_8)).take(12).map(byte => f"$byte%02x").mkString)

  /** The newest first. */
  def versions(file: Path): Vector[Version] =
    Try(Using.resource(Files.list(folder(file)))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
      .flatMap(path => path.getFileName.toString.toLongOption.map(Version(_, path))).sortBy(-_.time)

  /** Never stops a save: a history that cannot be written is left out. */
  def keep(file: Path, text: String, now: Long = System.currentTimeMillis()): Unit = Try {
    val old = versions(file)
    if !old.headOption.exists(_.text == text) then
      val where = folder(file)
      if PlatformTools.windows then Files.createDirectories(where)
      else
        val owner = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        Files.createDirectories(where, owner)
      // Two saves in one millisecond are two versions.
      val time = old.headOption.map(_.time + 1).fold(now)(_.max(now))
      Files.writeString(where.resolve(time.toString), text)
      val border = now - days * 86400000L
      versions(file).zipWithIndex.filter((version, index) => index >= most || index > 0 && version.time < border).foreach((version, _) => Files.deleteIfExists(version.path))
  }

object LocalHistory:
  lazy val usual: LocalHistory = LocalHistory(Path.of(System.getProperty("user.home"), ".aivrelon", "history"))

  /** What changes from `before` to `after`: lines taken away start with "-", new ones with "+", three lines around them stay. */
  def diff(before: String, after: String): String =
    val (a, b) = (before.split("\n", -1), after.split("\n", -1))
    var head = 0
    while head < a.length && head < b.length && a(head) == b(head) do head += 1
    var tail = 0
    while tail < a.length - head && tail < b.length - head && a(a.length - 1 - tail) == b(b.length - 1 - tail) do tail += 1
    val (x, y) = (a.slice(head, a.length - tail), b.slice(head, b.length - tail))
    if x.isEmpty && y.isEmpty then ""
    else
      val middle =
        // A very large change is shown whole: comparing every line with every line would take too long.
        if x.length.toLong * y.length > 4000000L then x.map("-" + _) ++ y.map("+" + _)
        else
          val common = Array.ofDim[Int](x.length + 1, y.length + 1)
          for i <- x.indices.reverse; j <- y.indices.reverse do
            common(i)(j) = if x(i) == y(j) then common(i + 1)(j + 1) + 1 else common(i + 1)(j).max(common(i)(j + 1))
          val out = Array.newBuilder[String]
          var (i, j) = (0, 0)
          while i < x.length || j < y.length do
            if i < x.length && j < y.length && x(i) == y(j) then { out += " " + x(i); i += 1; j += 1 }
            else if i < x.length && (j == y.length || common(i + 1)(j) >= common(i)(j + 1)) then { out += "-" + x(i); i += 1 }
            else { out += "+" + y(j); j += 1 }
          out.result()
      val lines = a.take(head).map(" " + _) ++ middle ++ a.takeRight(tail).map(" " + _)
      val changed = lines.indices.filter(index => !lines(index).startsWith(" "))
      val shown = changed.flatMap(index => (index - 3) to (index + 3)).distinct.filter(lines.indices.contains)
      shown.zipWithIndex.flatMap((line, index) => if index > 0 && shown(index - 1) != line - 1 then Vector("@@", lines(line)) else Vector(lines(line))).mkString("\n")
