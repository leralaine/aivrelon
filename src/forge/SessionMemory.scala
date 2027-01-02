package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.util.Try

/** What the last window had open: its project folder, its tabs in order and the tab in front. */
final case class SavedSession(project: Path, files: Vector[String], current: Option[String])

/** Keeps the tabs of each project, and which project the last window had. A folder that no longer exists is not
  * restored.
  */
final class SessionMemory(prefs: Preferences):
  def load: Option[SavedSession] = Try {
    val root = prefs.get("project", "")
    Option.when(root.nonEmpty && Files.isDirectory(Path.of(root))) {
      val files = prefs.get("files", "").split('\n').toVector.filter(_.nonEmpty)
      val current = Option(prefs.get("current", "")).filter(_.nonEmpty)
      SavedSession(Path.of(root), files, current)
    }
  }.toOption.flatten

  /** The tabs this project had when it was open last, in whatever window. */
  def of(root: Path): Option[SavedSession] = Try {
    val name = node(root)
    Option.when(prefs.nodeExists(name)) {
      val kept = prefs.node(name)
      SavedSession(
        root,
        kept.get("files", "").split('\n').toVector.filter(_.nonEmpty),
        Option(kept.get("current", "")).filter(_.nonEmpty)
      )
    }
  }.toOption.flatten

  /** Names of nodes are short, so a project goes by the fingerprint of its folder. */
  private def node(root: Path): String =
    "projects/" + java.security.MessageDigest.getInstance(
      "SHA-256"
    ).digest(root.toString.getBytes("UTF-8")).take(16).map("%02x".format(_)).mkString

  private def keep(where: Preferences, files: Vector[String], current: Option[String]): Unit =
    // One value holds only so much; the last tabs are left out rather than all of them.
    var list = files
    while list.mkString("\n").length > Preferences.MAX_VALUE_LENGTH do list = list.dropRight(1)
    where.put("files", list.mkString("\n"))
    current match
      case Some(name) => where.put("current", name)
      case None       => where.remove("current")

  /** `None` means the demo project was open, so the next start shows the demo again. */
  def save(project: Option[Path], files: Vector[String], current: Option[String]): Unit =
    Try {
      project match
        case None =>
          prefs.remove("project")
          prefs.remove("files")
          prefs.remove("current")
        case Some(root) =>
          prefs.put("project", root.toString)
          keep(prefs, files, current)
          keep(prefs.node(node(root)), files, current)
      prefs.flush()
    }

/** The command that starts one more window of this program on a folder. See openInNewWindow in ForgeIde. */
object NewWindow:
  /** `sun.java.command` starts with the main class, then its arguments. A jar run has no class to repeat. */
  def mainClassOf(javaCommand: String): Option[String] =
    javaCommand.trim.split(' ').headOption.filter(name => name.nonEmpty && !name.endsWith(".jar"))

  def command(
    java: String,
    options: Seq[String],
    classpath: String,
    mainClass: String,
    folder: String,
    more: Seq[String] = Nil
  ): Seq[String] =
    Seq(java) ++ options ++ Seq("-cp", classpath, mainClass, folder) ++ more

  /** The arguments that bring a new window to a file of its folder and to a line: `--open=<file>`, `--line=<n>`. */
  def at(file: Path, line: Option[Int]): Seq[String] = Seq("--open=" + file) ++ line.map(number => "--line=" + number)

  /** The file and the line that the arguments of a new window ask for. */
  def at(args: Seq[String]): Option[(Path, Option[Int])] =
    def value(name: String) = args.collectFirst { case arg if arg.startsWith(name) => arg.stripPrefix(name) }
    value("--open=").flatMap(file => Try(Path.of(file)).toOption).map(_ -> value("--line=").flatMap(_.toIntOption))
