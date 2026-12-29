package forge

import java.nio.file.Path
import java.util.prefs.Preferences

final case class Bookmark(file: String, line: Int)

/** The files looked at last and the lines the person marked. Bookmarks stay between starts, for every project its own.
  */
final class Places(prefs: Preferences):
  private var seen = Vector.empty[String]

  def opened(file: String): Unit = seen = (file +: seen.filterNot(_ == file)).take(30)

  /** The newest first, without the one in front: choosing it would change nothing. */
  def recent(current: String): Vector[String] = seen.filterNot(_ == current)

  // A key of Preferences is short, a path may not be.
  private def key(project: Path): String = "bookmarks-" + Integer.toHexString(project.toString.hashCode)

  def bookmarks(project: Path): Vector[Bookmark] =
    prefs.get(key(project), "").split('\n').toVector.flatMap(_.split('\t') match
      case Array(line, file) => line.toIntOption.map(Bookmark(file, _))
      case _                 => None)

  /** Marks the line or takes the mark away. True when it is marked now. */
  def toggle(project: Path, mark: Bookmark): Boolean =
    val old = bookmarks(project)
    val added = !old.contains(mark)
    val next = if added then (old :+ mark).sortBy(item => (item.file, item.line)) else old.filterNot(_ == mark)
    // A value of Preferences has a limit of length: the first marks stay.
    val text = next.map(item => s"${item.line}\t${item.file}").scanLeft(
      ""
    )((all, line) => all + line + "\n").takeWhile(_.length <= Preferences.MAX_VALUE_LENGTH).last
    Problems.ignore("Places are written again with the next change") { prefs.put(key(project), text); prefs.flush() }
    added
