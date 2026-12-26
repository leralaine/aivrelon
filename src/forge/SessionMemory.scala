package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.util.Try

/** What the last window had open: its project folder, its tabs in order and the tab in front. */
final case class SavedSession(project: Path, files: Vector[String], current: Option[String])

/** Keeps the last window's state between starts. A folder that no longer exists is not restored. */
final class SessionMemory(prefs: Preferences):
  def load: Option[SavedSession] = Try {
    val root = prefs.get("project", "")
    Option.when(root.nonEmpty && Files.isDirectory(Path.of(root))) {
      val files = prefs.get("files", "").split('\n').toVector.filter(_.nonEmpty)
      val current = Option(prefs.get("current", "")).filter(_.nonEmpty)
      SavedSession(Path.of(root), files, current)
    }
  }.toOption.flatten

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
          prefs.put("files", files.mkString("\n"))
          current match
            case Some(name) => prefs.put("current", name)
            case None => prefs.remove("current")
      prefs.flush()
    }

/** The command that starts one more window of this program on a folder. See openInNewWindow in ForgeIde. */
object NewWindow:
  /** `sun.java.command` starts with the main class, then its arguments. A jar run has no class to repeat. */
  def mainClassOf(javaCommand: String): Option[String] =
    javaCommand.trim.split(' ').headOption.filter(name => name.nonEmpty && !name.endsWith(".jar"))

  def command(java: String, options: Seq[String], classpath: String, mainClass: String, folder: String): Seq[String] =
    Seq(java) ++ options ++ Seq("-cp", classpath, mainClass, folder)
