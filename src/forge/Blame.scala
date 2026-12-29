package forge

import java.nio.file.Path
import java.time.{Instant, ZoneId}
import java.time.format.DateTimeFormatter

/** Who changed a line last. A line that is not committed has no author and no commit. */
final case class BlameLine(commit: String, author: String, date: String, title: String):
  def committed: Boolean = commit.exists(_ != '0')
  def short: String =
    if committed then date + "  " + (if author.length > 16 then author.take(15) + "…" else author) else "not committed"

object Blame:
  private val day = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())

  /** The answer of `git blame --line-porcelain`: a block for every line, closed by the line itself after a tab. */
  def read(output: String): Vector[BlameLine] =
    val found = Vector.newBuilder[BlameLine]
    var fields = Map.empty[String, String]
    var commit = ""
    output.linesIterator.foreach { line =>
      if line.startsWith("\t") then
        found += BlameLine(
          commit,
          fields.getOrElse("author", ""),
          fields.get("author-time").flatMap(_.toLongOption).fold("")(time => day.format(Instant.ofEpochSecond(time))),
          fields.getOrElse("summary", "")
        )
        fields = Map.empty
      else
        val at = line.indexOf(' ')
        val name = if at < 0 then line else line.take(at)
        if name.length >= 40 && name.forall(char => "0123456789abcdef".contains(char)) then commit = name
        else fields += name -> line.drop(at + 1)
    }
    found.result()

  /** `text` is what the editor shows, so lines that are not saved are marked as not committed. Never call it on the
    * window's thread.
    */
  def of(file: Path, text: String, trusted: Path => Boolean = _ => false): Vector[BlameLine] =
    val (root, kind) = VersionControl.locate(
      file.getParent
    ).getOrElse(throw IllegalStateException("This project is not a Git repository"))
    require(kind == Vcs.Git, "Authors of lines are shown for Git only")
    require(
      trusted(root) || VersionControl.ownPrograms(root, kind).isEmpty,
      "The settings of this repository start programs. Trust it in Source control first"
    )
    val path = root.toRealPath().relativize(file.toRealPath()).toString.replace('\\', '/')
    read(VersionControl(
      root,
      kind
    ).execute(Vector("blame", "--line-porcelain", "--contents", "-", "--", path), text, 60))
