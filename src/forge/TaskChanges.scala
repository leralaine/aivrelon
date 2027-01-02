package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import scala.util.Try

/** What the working copy of a task changed since the task began, for the Changes tab of the AI screen: the files that
  * differ from the commit the task started from, committed or not, and the diff of one of them. Git only.
  */
object TaskChanges:
  enum Kind(val word: String):
    case Added extends Kind("added")
    case Changed extends Kind("changed")
    case Deleted extends Kind("deleted")

  /** `task`: a stage of the task wrote it; any other file is not the task's and stays out of its commit. */
  case class Change(file: String, kind: Kind, task: Boolean)

  private def git(copy: Path) = VersionControl(copy, Vcs.Git)
  private def exists(vcs: VersionControl, ref: String) =
    Try(vcs.invoke("rev-parse", "--verify", "--quiet", ref + "^{commit}")).isSuccess

  /** The commit the task began from: where HEAD meets its base branch, of a remote when there is one. */
  def start(copy: Path, base: String): Either[String, String] =
    Try {
      val vcs = git(copy)
      val remotes = vcs.invoke("remote").linesIterator.map(_.trim).filter(_.nonEmpty).toVector
      val refs = Option(base.trim).filter(_.nonEmpty).toVector.flatMap(name => remotes.map(_ + "/" + name) :+ name)
      refs.find(exists(vcs, _)).map(ref => vcs.invoke("merge-base", "HEAD", ref).trim)
    }.toOption.flatten.filter(_.nonEmpty).toRight(s"Where the task began is unknown: no branch $base in the copy")

  /** Every file that differs from where the task began, with the new files nobody committed. */
  def list(copy: Path, base: String, task: Set[String]): Either[String, Vector[Change]] =
    start(copy, base).flatMap(from =>
      Try {
        val vcs = git(copy)
        val tracked = vcs.invoke("diff", "--name-status", "--no-renames", "-z", from).split('\u0000').toVector
          .filter(_.nonEmpty).grouped(2).collect { case Vector(code, file) =>
            val kind = code.take(1) match
              case "A" => Kind.Added
              case "D" => Kind.Deleted
              case _   => Kind.Changed
            Change(file, kind, task(file))
          }.toVector
        val fresh = vcs.invoke("ls-files", "--others", "--exclude-standard", "-z").split('\u0000').toVector
          .filter(_.nonEmpty).map(file => Change(file, Kind.Added, task(file)))
        (tracked ++ fresh).distinctBy(_.file).sortBy(one => (!one.task, one.file))
      }.toEither.left.map(Pipeline.said)
    )

  /** The diff of one file since where the task began; a new file nobody committed shows whole, as added lines. */
  def diff(copy: Path, base: String, file: String): Either[String, String] =
    start(copy, base).flatMap(from =>
      Try {
        val vcs = git(copy)
        val path = copy.resolve(file).normalize
        require(path.startsWith(copy.normalize), "A file outside the working copy: " + file)
        val untracked =
          vcs.invoke("ls-files", "--others", "--exclude-standard", "-z", "--", file).split('\u0000').exists(_ == file)
        if untracked && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) then
          val lines = Files.readString(path, UTF_8).linesIterator.toVector
          (s"--- /dev/null\n+++ b/$file\n@@ -0,0 +1,${lines.size} @@" +: lines.map("+" + _)).mkString("\n")
        else vcs.invoke("diff", from, "--", file)
      }.toEither.left.map(Pipeline.said)
    )

  private val hunk = """@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@.*""".r

  /** The first line of the new text that a diff changes: an added line, or where lines were deleted. None when the diff
    * has no hunk.
    */
  def firstLine(diff: String): Option[Int] =
    var line = Option.empty[Int]
    diff.linesIterator.collectFirst(Function.unlift { (text: String) =>
      text match
        case hunk(start) =>
          line = Some(start.toInt.max(1))
          None
        case _ =>
          line.flatMap { at =>
            if text.startsWith("+") || text.startsWith("-") then Some(at)
            else
              if text.startsWith(" ") then line = Some(at + 1)
              None
          }
    }).orElse(line)
