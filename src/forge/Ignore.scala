package forge

import java.nio.file.{Files, Path}
import java.util.regex.Pattern
import scala.util.Try

/** What `.gitignore` files leave out. Such files are still shown in the tree; search and analysis do not read them. */
final class Ignore private (rules: Vector[Ignore.Rule]):
  /** The rules of a folder add to those above it; `inside` is its path in the project, empty for the root. */
  def with_(folder: Path, inside: String): Ignore =
    val file = folder.resolve(".gitignore")
    if Files.isRegularFile(file) then
      Ignore(rules ++ Try(Ignore.read(Files.readString(file), inside)).getOrElse(Vector.empty))
    else this
  def apply(inside: String, folder: Boolean): Boolean =
    rules.foldLeft(false)((ignored, rule) =>
      if ignored != rule.negated || (rule.folderOnly && !folder) then ignored
      else if rule.matches(inside) then !rule.negated
      else ignored
    )

object Ignore:
  val none: Ignore = Ignore(Vector.empty)

  /** Whether the rules on the way down from `root` leave out this file, given by its path in the project. */
  def leftOut(root: Path, path: String): Boolean =
    val names = path.split('/').toVector
    var rules = none.with_(root, "")
    names.indices.drop(1).exists { depth =>
      val folder = names.take(depth).mkString("/")
      val left = rules(folder, folder = true)
      if !left then rules = rules.with_(root.resolve(folder), folder)
      left
    } || rules(path, folder = false)
  private final case class Rule(
    base: String,
    pattern: Pattern,
    anchored: Boolean,
    folderOnly: Boolean,
    negated: Boolean
  ):
    def matches(path: String): Boolean =
      path.startsWith(base) && {
        val local = path.substring(base.length)
        pattern.matcher(if anchored then local else local.substring(local.lastIndexOf('/') + 1)).matches()
      }

  private def read(text: String, inside: String): Vector[Rule] =
    val base = if inside.isEmpty then "" else inside + "/"
    text.linesIterator.map(_.replaceAll("(?<!\\\\)\\s+$", "")).filter(line =>
      line.nonEmpty && !line.startsWith("#")
    ).flatMap { line =>
      val negated = line.startsWith("!")
      var rest = if negated then line.drop(1) else line
      val folderOnly = rest.endsWith("/")
      rest = rest.stripSuffix("/")
      val anchored = rest.contains('/')
      rest = rest.stripPrefix("/")
      Option.when(rest.nonEmpty)(Try(Rule(
        base,
        Pattern.compile(regex(rest)),
        anchored,
        folderOnly,
        negated
      )).toOption).flatten
    }.toVector

  private def regex(glob: String): String =
    val out = StringBuilder()
    var i = 0
    while i < glob.length do
      glob.charAt(i) match
        case '*' if glob.startsWith("**/", i) && (i == 0 || glob.charAt(i - 1) == '/') => out ++= "(?:.*/)?"; i += 2
        case '*' if glob.startsWith("**", i)                                           => out ++= ".*"; i += 1
        case '*'                                                                       => out ++= "[^/]*"
        case '?'                                                                       => out ++= "[^/]"
        case '[' if glob.indexOf(']', i + 2) > 0                                       =>
          val end = glob.indexOf(']', i + 2)
          val set = glob.substring(i + 1, end)
          out ++= (if set.startsWith("!") then "[^" + set.drop(1) else "[" + set) + "]"
          i = end
        case '\\' if i + 1 < glob.length => i += 1; out ++= Pattern.quote(glob.charAt(i).toString)
        case c                           => out ++= Pattern.quote(c.toString)
      i += 1
    out.toString
