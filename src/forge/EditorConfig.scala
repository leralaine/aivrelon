package forge

import java.nio.file.{Files, Path}
import java.util.regex.Pattern
import scala.util.Try

/** What `.editorconfig` files say about one file. An absent value leaves the editor as it is. See editorconfig.org. */
final case class EditorConfig(
  indent: Option[String] = None,
  endOfLine: Option[String] = None,
  finalNewline: Option[Boolean] = None,
  trimTrailing: Boolean = false
):
  /** The text as it should be saved. Line ends are chosen when the file is written. */
  def tidy(text: String): String =
    val trimmed = if trimTrailing then
      text.split(
        "\n",
        -1
      ).map(line => line.reverse.dropWhile(char => char == ' ' || char == '\t').reverse).mkString("\n")
    else text
    finalNewline match
      case Some(true) if trimmed.nonEmpty && !trimmed.endsWith("\n") => trimmed + "\n"
      case Some(false)                                               => trimmed.reverse.dropWhile(_ == '\n').reverse
      case _                                                         => trimmed

object EditorConfig:
  /** Whether the file on disk ends its lines as Windows does; the beginning tells. */
  def windowsLines(file: Path): Boolean = Try(scala.util.Using.resource(Files.newInputStream(file))(stream =>
    String(stream.readNBytes(8192), "UTF-8").contains("\r\n")
  )).getOrElse(false)

  /** The `.editorconfig` files that speak about this file, the nearest first. */
  def sources(file: Path): Vector[Path] =
    val found = Iterator.iterate(
      file.toAbsolutePath.getParent
    )(_.getParent).takeWhile(_ != null).map(_.resolve(".editorconfig")).filter(Files.isRegularFile(_))
    var result = Vector.empty[Path]
    var stop = false
    while !stop && found.hasNext do
      val next = found.next()
      result :+= next
      stop = Try(read(Files.readString(next))._1).getOrElse(false)
    result

  /** The nearest file wins, and inside one file the later section. `root = true` ends the search upwards. */
  def of(file: Path): EditorConfig =
    val found = Iterator.iterate(file.toAbsolutePath.getParent)(_.getParent).takeWhile(_ != null).flatMap { folder =>
      val config = folder.resolve(".editorconfig")
      Try(Option.when(Files.isRegularFile(config) && Files.size(config) <= 256 * 1024)(folder ->
        read(Files.readString(config)))).toOption.flatten
    }
    var chain = List.empty[(Path, (Boolean, Vector[(String, Map[String, String])]))]
    var stop = false
    while !stop && found.hasNext do
      val next = found.next()
      chain = next :: chain
      stop = next._2._1
    val values = chain.foldLeft(Map.empty[String, String]) { case (all, (folder, (_, sections))) =>
      val name = folder.relativize(file.toAbsolutePath).toString.replace('\\', '/')
      sections.foldLeft(all)((known, section) => if matches(section._1, name) then known ++ section._2 else known)
    }.filter(_._2 != "unset")
    from(values)

  private def from(values: Map[String, String]): EditorConfig =
    def number(key: String) = values.get(key).flatMap(_.toIntOption).filter(size => size > 0 && size <= 16)
    val size =
      number("indent_size").orElse(Option.when(values.get("indent_size").contains("tab"))(number("tab_width")).flatten)
    val indent = values.get("indent_style") match
      case Some("tab")   => Some("\t")
      case Some("space") => Some(" " * size.getOrElse(4))
      case _             => size.map(" " * _)
    EditorConfig(
      indent,
      values.get("end_of_line").collect { case "lf" => "\n"; case "crlf" => "\r\n"; case "cr" => "\r" },
      values.get("insert_final_newline").flatMap(_.toBooleanOption),
      values.get("trim_trailing_whitespace").contains("true")
    )

  /** Whether this is a root file, and its sections in order. */
  private def read(text: String): (Boolean, Vector[(String, Map[String, String])]) =
    var root = false
    var sections = Vector.empty[(String, Map[String, String])]
    text.stripPrefix("\ufeff").linesIterator.map(_.trim).filterNot(line =>
      line.isEmpty || line.startsWith("#") || line.startsWith(";")
    ).foreach { line =>
      if line.startsWith("[") && line.endsWith("]") then sections :+= (line.substring(1, line.length - 1) -> Map.empty)
      else
        line.split("=", 2) match
          case Array(key, value) =>
            val pair = key.trim.toLowerCase -> value.trim.toLowerCase
            if sections.isEmpty then root ||= pair == ("root" -> "true")
            else sections = sections.init :+ (sections.last._1 -> (sections.last._2 + pair))
          case _ => ()
    }
    root -> sections

  /** A pattern without a slash is for the name in any folder, with one it starts at the folder of the config. */
  def matches(glob: String, path: String): Boolean =
    val anywhere = !glob.contains('/')
    Try(Pattern.matches((if anywhere then "(?:.*/)?" else "") + regex(glob.stripPrefix("/")), path)).getOrElse(false)

  private def regex(glob: String): String =
    val out = StringBuilder()
    var at = 0
    var braces = 0
    while at < glob.length do
      glob.charAt(at) match
        case '*' if glob.startsWith("**/", at)         => out ++= "(?:.*/)?"; at += 2
        case '*' if glob.startsWith("**", at)          => out ++= ".*"; at += 1
        case '*'                                       => out ++= "[^/]*"
        case '?'                                       => out ++= "[^/]"
        case '[' if glob.indexOf(']', at + 1) > at + 1 =>
          val end = glob.indexOf(']', at + 1)
          val inside = glob.substring(at + 1, end)
          out ++= "[" + (if inside.startsWith("!") then "^" + inside.drop(1) else inside).replace("\\", "\\\\") + "]"
          at = end
        case '{' if glob.indexOf('}', at) > at =>
          braces += 1
          out ++= "(?:"
        case '}' if braces > 0            => braces -= 1; out ++= ")"
        case ',' if braces > 0            => out += '|'
        case '\\' if at + 1 < glob.length => at += 1; out ++= Pattern.quote(glob.substring(at, at + 1))
        case other                        => out ++=
            (if other.isLetterOrDigit || other == '/' then other.toString else Pattern.quote(other.toString))
      at += 1
    out.toString
