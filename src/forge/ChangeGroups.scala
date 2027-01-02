package forge

import com.google.gson.{JsonArray, JsonElement, JsonNull, JsonObject}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import scala.util.Try
import LineDiff.Edit

/** A proposal split into groups by meaning (roadmap F7). Each group has its files and hunks; it is accepted, rejected,
  * or remarked on a line, and what it needs of the other groups is told before a part is accepted. The proposal keeps
  * the text each file was written against: a file that differs from it was edited by hand, and that edit is never
  * written over. Hunks apart from it move over it; those that touch it leave their group, which is prepared again.
  * Accepted hunks are made through `ChangeSets`, one entry of its journal, so that they can be taken back, checked and
  * committed as exactly that set.
  */
object ChangeGroups:
  /** A hunk of a file; `group` is the id of the group it belongs to. */
  case class Hunk(id: Int, file: String, edit: Edit, group: String)

  /** A file of the proposal: `base` is the text the hunks are made against, None when the file is not there yet;
    * `deletes` when the one hunk takes the file away.
    */
  case class Part(file: String, base: Option[String], deletes: Boolean, hunks: Vector[Hunk])

  /** A remark on line `line` (from 1) of the group's own text of `file`; `quote` is that line. */
  case class Remark(file: String, line: Int, quote: String, text: String)
  case class Need(group: String, why: String)

  /** `stale` are the hunks that touched a hand edit: they are only shown, until the group is prepared again. */
  case class Group(
    id: String,
    title: String,
    why: String,
    needs: Vector[Need] = Vector.empty,
    remarks: Vector[Remark] = Vector.empty,
    conflict: Option[String] = None,
    stale: Vector[Hunk] = Vector.empty
  ):
    def again: Boolean = conflict.nonEmpty || remarks.nonEmpty

  case class Split(id: String, title: String, parts: Vector[Part], groups: Vector[Group], next: Int):
    def group(id: String): Option[Group] = groups.find(_.id == id)
    def hunks(group: String): Vector[Hunk] = parts.flatMap(_.hunks).filter(_.group == group)
    def files(group: String)
      : Vector[String] = (hunks(group) ++ this.group(group).toVector.flatMap(_.stale)).map(_.file).distinct

    /** What the chosen groups need and is not chosen: the group, the one it needs, and why. */
    def missing(chosen: Set[String]): Vector[(Group, Group, String)] =
      groups.filter(one => chosen(one.id)).flatMap(one =>
        one.needs.filterNot(need => chosen(need.group)).flatMap(need => group(need.group).map((one, _, need.why)))
      )

    /** The text of the file of `part` with the chosen hunks made; None when the file is not there after them. */
    def text(part: Part, chosen: Hunk => Boolean): Option[String] =
      val picked = part.hunks.filter(chosen)
      if part.deletes then Option.when(picked.isEmpty)(part.base).flatten
      else
        part.base match
          case None       => Option.when(picked.nonEmpty)(picked.flatMap(_.edit.fresh).mkString)
          case Some(base) => Some(LineDiff.make(LineDiff.lines(base), picked.map(_.edit)).mkString)

  /** A group as the assistant names it: its files, each maybe with lines of its new text (from 1, both included). */
  case class Named(title: String, why: String, files: Vector[(String, Option[(Int, Int)])], needs: Vector[String])

  /** What a partial accept made: the entry of the journal, its files and the groups. */
  case class Accepted(journal: String, title: String, files: Vector[String], groups: Vector[String])
  case class Decided(accepted: Option[Accepted], left: Option[Split], said: String)

  /** One line of the differences of a group as they are shown: `number` is its line in the group's own text. */
  case class Line(file: String, number: Option[Int], mark: Char, text: String, stale: Boolean = false)

  private val byAssistant = "named by the assistant"

  /** The groups of an answer: `"groups": [{"title", "why", "files": ["a/B.java", "a/C.java:10-40"], "needs": [...]}]`.
    * Anything that cannot be read is left out: the hunks then go by the kind of their file.
    */
  def named(answer: JsonObject): Vector[Named] =
    Option(answer.get("groups")).filter(_.isJsonArray).fold(Vector.empty[Named])(_.getAsJsonArray.asScala.toVector
      .flatMap(one =>
        Try {
          val group = one.getAsJsonObject
          def words(name: String) = Option(group.get(name)).filter(_.isJsonArray).fold(Vector.empty[String])(
            _.getAsJsonArray.asScala.toVector.map(_.getAsString)
          )
          val ranged = """(.+):(\d+)(?:-(\d+))?""".r
          Named(
            group.get("title").getAsString.trim.take(120),
            Option(group.get("why")).filterNot(_.isJsonNull).fold("")(_.getAsString.trim.take(400)),
            words("files").map {
              case ranged(file, from, until) =>
                file -> Some((from.toInt, Option(until).fold(from.toInt)(_.toInt)))
              case file => file -> None
            },
            words("needs")
          )
        }.toOption.filter(_.title.nonEmpty)
      ))

  /** What the assistant is told about groups in its answer. */
  val instructions: String =
    """Split the changes into groups by meaning, such as "search by synonyms", "showing the result" and "the checks",
      |so that the person can accept one group and reject another. Add to the JSON:
      |"groups": [{"title": "what this part does", "why": "one sentence", "files": ["path/from/the/root", "path:10-40"], "needs": ["title of a group this one needs"]}]
      |A file may be split between groups by lines of its new text.""".stripMargin

  /** Saves a proposal split into groups. `seen` has the texts the assistant was shown, None for a file that was not
    * there; a file that differs from it now was edited by hand meanwhile: that edit stays, and the part of the proposal
    * that touches it is marked to be prepared again.
    */
  def propose(
    root: Path,
    title: String,
    wanted: Vector[(String, Option[String])],
    named: Vector[Named] = Vector.empty,
    seen: Map[String, Option[String]] = Map.empty
  ): Either[String, Split] = locked(ChangeSets.attempt {
    val changes = ChangeSets.prepared(root, wanted)
    var next = 0
    val parts = changes.flatMap { change =>
      val made = part(change.file, seen.getOrElse(change.file, now(root, change.file)), change.after, next)
      next += made.hunks.size
      Option.when(made.hunks.nonEmpty)(made)
    }
    require(parts.nonEmpty, "The changes change nothing")
    val (assigned, groups) = grouped(parts, named)
    val split = Split("", title.trim.take(200), assigned, needed(assigned, groups, named), next)
    store(root, rebase(root, split)._1, None)
  })

  /** One change of the stored proposals at a time: a question to the assistant is not held under it. */
  private def locked[A](work: => A): A = synchronized(work)

  /** A waiting proposal split into groups, with the hand edits made since it was last looked at. A proposal written
    * without groups gets them by the kind of its files.
    */
  def refresh(root: Path, id: String): Either[String, Split] = locked(load(root, id).flatMap(split =>
    ChangeSets.attempt {
      val (moved, changed) = rebase(root, split)
      if changed then store(root, moved, Some(id)) else moved
    }
  ))

  private def load(root: Path, id: String): Either[String, Split] =
    ChangeSets.raw(root, id).toRight("No proposal " + id).flatMap { stored =>
      ChangeSets.attempt {
        Option(stored.get("grouped")).filter(_.isJsonObject) match
          case Some(grouped) => read(id, stored.get("title").getAsString, grouped.getAsJsonObject)
          case None          => upgrade(root, ChangeSets.find(root, id).fold(problem => sys.error(problem), identity))
      }
    }

  /** Accepts some groups and rejects others; the groups not named stay proposed. Nothing is made when a chosen group is
    * in conflict, when a file of it has unsaved edits, or when `shown` is not the proposal as it is now. A group that
    * an accepted one needs and that is not accepted stops the accept, unless `despite`: the caller shows the
    * dependencies first.
    */
  def decide(
    root: Path,
    id: String,
    accept: Set[String],
    reject: Set[String],
    unsaved: Set[String] = Set.empty,
    shown: Option[Split] = None,
    despite: Boolean = false
  ): Either[String, Decided] = locked(refresh(root, id).flatMap { split =>
    def title(group: String) = split.group(group).fold(group)(one => "\"" + one.title + "\"")
    val unknown = (accept ++ reject).filterNot(group => split.group(group).nonEmpty)
    val missing = split.missing(accept)
    val stale = accept.toVector.filter(group => split.group(group).exists(_.conflict.nonEmpty))
    val busy = accept.toVector.flatMap(split.files).distinct.filter(unsaved)
    val lost = reject.toVector.flatMap(group =>
      split.groups.filter(one =>
        accept(one.id) &&
          one.needs.exists(_.group == group)
      ).map(one => title(one.id) + " needs " + title(group))
    )
    if shown.exists(_ != split) then Left("The proposal changed after it was shown. Look at it again")
    else if (accept ++ reject).isEmpty then Left("Choose a group to accept or reject")
    else if (accept & reject).nonEmpty then Left("A group is both accepted and rejected")
    else if unknown.nonEmpty then Left("No group " + unknown.mkString(", "))
    else if stale.nonEmpty then
      Left(stale.map(group =>
        s"${title(group)} must be prepared again, or rejected: " +
          split.group(group).flatMap(_.conflict).getOrElse("")
      ).mkString("; "))
    else if busy.nonEmpty then Left("Save or close first, there are unsaved edits in: " + busy.mkString(", "))
    else if !despite && (missing.nonEmpty || lost.nonEmpty) then
      Left((missing.map((one, other, why) => s"${title(one.id)} needs ${title(other.id)} ($why)") ++ lost)
        .mkString("; "))
    else
      val chosen = split.groups.filter(one => accept(one.id))
      val made =
        if chosen.isEmpty then Right(None)
        else
          val changes = split.parts.filter(_.hunks.exists(hunk => accept(hunk.group))).map(part =>
            ChangeSets.Change(
              part.file,
              part.base.map(text => ChangeSets.hash(text.getBytes(UTF_8))),
              split.text(part, hunk => accept(hunk.group))
            )
          )
          val named = split.title + ": " + chosen.map(_.title).mkString(", ")
          ChangeSets.make(root, named, changes, unsaved).map(proposal =>
            Some(Accepted(proposal.id, named, changes.map(_.file), chosen.map(_.id)))
          )
      made.flatMap(accepted =>
        ChangeSets.attempt {
          val left = remainder(split, accept, reject)
          if reject.nonEmpty then
            FlightRecorder.record(
              root,
              "rejected",
              split.groups.filter(one => reject(one.id)).map(_.title).mkString(", ")
            )
          val kept =
            if left.groups.isEmpty then
              ChangeSets.drop(root, id)
              None
            else Some(store(root, left, Some(id)))
          val said =
            (accepted.map(one => "Accepted: " + chosen.map(_.title).mkString(", ")) ++
              Option.when(reject.nonEmpty)("Rejected: " + split.groups.filter(one => reject(one.id)).map(_.title)
                .mkString(", ")) ++ kept.map(one => s"${one.groups.size} more waiting")).mkString(". ")
          Decided(accepted, kept, said)
        }
      )
  })

  /** What stays proposed: the hunks of the groups not decided, moved over the accepted ones. */
  private def remainder(split: Split, accept: Set[String], reject: Set[String]): Split =
    var stale = Map.empty[String, Vector[Hunk]]
    val parts = split.parts.flatMap { part =>
      val (taken, others) = part.hunks.filterNot(hunk => reject(hunk.group)).partition(hunk => accept(hunk.group))
      if taken.isEmpty then Option.when(others.nonEmpty)(part.copy(hunks = others))
      else
        val text = split.text(part, hunk => accept(hunk.group))
        val moved = others.flatMap(hunk =>
          LineDiff.move(hunk.edit, taken.map(_.edit)) match
            case Some(edit) if text.nonEmpty => Some(hunk.copy(edit = edit))
            case _                           =>
              stale += hunk.group -> (stale.getOrElse(hunk.group, Vector.empty) :+ hunk)
              None
        )
        Option.when(moved.nonEmpty)(Part(part.file, text, deletes = false, moved))
    }
    val groups = split.groups.filterNot(one => accept(one.id) || reject(one.id)).map(one =>
      stale.get(one.id).fold(one)(more =>
        one.copy(
          stale = one.stale ++ more,
          conflict = Some(one.conflict.fold("")(_ + "; ") + "an accepted group changed the same lines")
        )
      )
    )
    val left = groups.map(_.id).toSet
    // A need met by an accepted group is done; one whose group was rejected cannot be met any more: the group that
    // needs it is to be prepared again (or rejected), so that it is never accepted without a word.
    val lost = (one: Group) =>
      one.needs.filter(need => reject(need.group)).flatMap(need => split.group(need.group).map(_.title))
    split.copy(
      parts = parts,
      groups = groups.map { one =>
        val gone = lost(one)
        one.copy(
          needs = one.needs.filter(need => left(need.group)),
          conflict =
            if gone.isEmpty then one.conflict
            else
              Some(one.conflict.fold("")(_ + "; ") + gone.map(title => s"it needs \"$title\", which was rejected")
                .mkString("; "))
        )
      }.filter(one => parts.exists(_.hunks.exists(_.group == one.id)) || one.stale.nonEmpty)
    )

  /** Puts a remark on a line of the group's own text of a file. The group is then to be prepared again. */
  def remark(root: Path, id: String, group: String, file: String, line: Int, text: String): Either[String, Split] =
    locked(refresh(root, id).flatMap(split =>
      ChangeSets.attempt {
        require(text.trim.nonEmpty, "Write the remark")
        val one = split.group(group).getOrElse(sys.error("No group " + group))
        val part = split.parts.find(_.file == file).getOrElse(sys.error("The group does not change " + file))
        val lines = split.text(part, _.group == group).fold(Vector.empty[String])(LineDiff.lines)
        require(line >= 1 && line <= lines.size.max(1), s"No line $line in $file")
        val quote = lines.lift(line - 1).fold("")(_.stripLineEnd)
        val marked = one.copy(remarks = one.remarks :+ Remark(file, line, quote, text.trim.take(2000)))
        store(
          root,
          split.copy(groups = split.groups.map(other => if other.id == group then marked else other)),
          Some(id)
        )
      }
    ))

  /** The question that asks the assistant to prepare one group again: the files as they are now, with the hand edits,
    * why the group is prepared again, and what it changed before.
    */
  def againPrompt(root: Path, split: Split, group: String, seen: Option[Map[String, Option[String]]] = None)
    : String =
    val one = split.group(group).getOrElse(throw IllegalArgumentException("No group " + group))
    val shownTexts = seen.getOrElse(snapshot(root, split, group))
    val texts = split.files(group).map(file =>
      s"--- $file\n" + shownTexts.get(file).flatten.getOrElse("(there is no such file now)\n")
    )
    val remarks = one.remarks.map(remark => s"- ${remark.file}:${remark.line}: \"${remark.quote}\": ${remark.text}")
    s"""You proposed changes to this project. One part of them must be prepared again.
       |Answer with JSON only, without other words:
       |{"title": "what was done", "changes": [{"file": "path/from/the/root", "content": "the whole new text of the file, or null to delete it"}]}
       |
       |The part: ${one.title}${if one.why.isEmpty then "" else " (" + one.why + ")"}
       |${one.conflict.fold("")(why => "It touched lines the person edited by hand: " + why + ".\n")}${
        if remarks.isEmpty then "" else "Remarks of the person:\n" + remarks.mkString("\n") + "\n"
      }
       |Change only what this part is about, and keep every edit the person made: the texts below are the files as they
       |are now. The other parts of the proposal are kept apart and are not in these texts.
       |
       |What this part changed before:
       |${shown(split, group).map(line => line.mark.toString + line.text).mkString("\n")}
       |
       |The files now:
       |${texts.mkString("\n")}""".stripMargin

  /** Asks the assistant to prepare the group again and puts its answer in place of the group's hunks. */
  def prepareAgain(root: Path, id: String, group: String, provider: AiProvider, job: Option[Jobs.Job] = None)
    : Either[String, Split] =
    refresh(root, id).flatMap { split =>
      // The answer is written against these texts: an edit saved while the question is out is told by them.
      val seen = snapshot(root, split, group)
      val request = provider.ask(againPrompt(root, split, group, Some(seen)))
      job.foreach(_.onCancel(() => request.cancel()))
      Try(request.result.get(15, TimeUnit.MINUTES)).toEither.left.map(Problems.text).flatMap(result =>
        if result.cancelled || result.timedOut || result.exitCode != 0 then
          Left(provider.name + " did not answer: " + result.combinedOutput.takeRight(300))
        else again(root, id, group, result.stdout, seen)
      )
    }

  /** The files of a group as they are now, as the assistant is shown them. */
  def snapshot(root: Path, split: Split, group: String): Map[String, Option[String]] =
    split.files(group).map(file => file -> now(root, file)).toMap

  /** Puts an answer of the assistant in place of the group's hunks in the files it names. Hunks of other groups that
    * the new ones touch leave those groups, which are then prepared again too. `seen` are the texts the assistant was
    * shown: a hand edit saved since then stays, and the hunks of the answer that touch it keep the group in conflict.
    */
  def again(root: Path, id: String, group: String, said: String, seen: Map[String, Option[String]] = Map.empty)
    : Either[String, Split] =
    locked(refresh(root, id).flatMap(split =>
      Battle.parse(said).flatMap(answer =>
        ChangeSets.attempt {
          val one = split.group(group).getOrElse(sys.error("No group " + group))
          val changes = ChangeSets.prepared(root, answer.changes)
          var next = split.next
          var stale = Map.empty[String, Vector[Hunk]]
          def leave(hunk: Hunk) = stale += hunk.group -> (stale.getOrElse(hunk.group, Vector.empty) :+ hunk)
          var mine = Vector.empty[(Hunk, String)]
          val answered = changes.map(_.file).toSet
          val touched = changes.flatMap { change =>
            val current = now(root, change.file)
            val before = split.parts.find(_.file == change.file)
            val others = before.fold(Vector.empty[Hunk])(_.hunks.filterNot(_.group == group))
            val base = seen.getOrElse(change.file, current)
            val written = part(change.file, base, change.after, next)
            next += written.hunks.size
            // Against the text the answer was written for; an edit saved meanwhile is moved over or is a conflict.
            val made =
              if base == current then written
              else
                (base, current) match
                  case (Some(was), Some(text)) if !written.deletes =>
                    val hand = LineDiff.edits(LineDiff.lines(was), LineDiff.lines(text))
                    written.copy(
                      base = current,
                      hunks = written.hunks.flatMap(hunk =>
                        LineDiff.move(hunk.edit, hand) match
                          case Some(edit) => Some(hunk.copy(edit = edit))
                          case None       =>
                            val near = hand.find(LineDiff.touch(_, hunk.edit)).fold(hunk.edit.start)(_.start) + 1
                            mine :+= (hunk.copy(group = group), s"${change.file} was edited by hand near line $near")
                            None
                      )
                    )
                  case _ =>
                    written.hunks.foreach(hunk =>
                      mine :+= (hunk.copy(group = group), s"${change.file} was changed by hand while it was prepared")
                    )
                    Part(change.file, current, false, Vector.empty)
            val fresh = made.hunks.map(_.copy(group = group))
            val kept =
              if made.deletes || before.exists(_.deletes) then
                others.foreach(leave)
                Vector.empty
              else
                others.filter { hunk =>
                  val free = !fresh.exists(mine => LineDiff.touch(mine.edit, hunk.edit))
                  if !free then leave(hunk)
                  free
                }
            Option.when(fresh.nonEmpty || kept.nonEmpty)(
              made.copy(hunks = (kept ++ fresh).sortBy(_.edit.start))
            )
          }
          val parts = split.parts.filterNot(part => answered(part.file)) ++ touched
          val groups = split.groups.map { other =>
            if other.id == group then
              other.copy(
                remarks = Vector.empty,
                conflict =
                  Option.when(mine.nonEmpty)((mine.map(_._2).distinct :+ "the hand edit stays").mkString("; ")),
                stale = mine.map(_._1)
              )
            else
              stale.get(other.id).fold(other)(more =>
                other.copy(
                  stale = other.stale ++ more,
                  conflict =
                    Some(other.conflict.fold("")(_ + "; ") + s"\"${one.title}\" was prepared again over the same lines")
                )
              )
          }.filter(other => parts.exists(_.hunks.exists(_.group == other.id)) || other.stale.nonEmpty)
          val named = groups.map(other =>
            Named(
              other.title,
              other.why,
              Vector.empty,
              other.needs.filter(_.why == byAssistant).flatMap(need =>
                split.group(need.group).map(_.title)
              )
            )
          )
          FlightRecorder.record(root, "prepared again", one.title)
          store(root, split.copy(parts = parts, groups = needed(parts, groups, named), next = next), Some(id))
        }
      )
    ))

  /** The tests an accepted set needs: chosen by its files only, not by what else changed in the project. */
  def checks(accepted: Accepted, files: Vector[String], text: String => String): AffectedTests.Choice =
    AffectedTests.choose(accepted.files, files, text)

  /** Runs the tests that the accepted set needs, and says how they went. */
  def check(root: Path, accepted: Accepted, files: Vector[String], job: Option[Jobs.Job] = None)
    : Either[String, String] =
    val choice = (if files.nonEmpty then Right(files) else listed(root)).fold(
      unread => AffectedTests.Choice(None, s"$unread could not be read, so no test can be left out"),
      known => checks(accepted, known, file => Files.readString(root.resolve(file), UTF_8))
    )
    val chosen = choice.why + choice.files.fold("")(found => ": " + found.mkString(", "))
    if choice.files.exists(_.isEmpty) then Right(chosen + ". No test to run")
    else
      AffectedTests.run(root, choice.files, job).map(runs =>
        chosen + ". " + Battle.verdict(runs.flatMap(_._1), runs.exists(_._2.exit != 0))._1
      )

  /** The files of the project, when the place of the view did not give them: hidden folders and those of builds are
    * left out.
    */
  private def listed(root: Path): Either[String, Vector[String]] =
    val skipped = Set("target", "build", "out", "node_modules", "dist")
    val found = Vector.newBuilder[String]
    var count = 0
    var unread = Option.empty[String]
    Files.walkFileTree(
      root,
      new java.nio.file.SimpleFileVisitor[Path]:
        override def preVisitDirectory(dir: Path, attrs: java.nio.file.attribute.BasicFileAttributes) =
          val name = dir.getFileName.toString
          if dir != root && (name.startsWith(".") || skipped(name)) then java.nio.file.FileVisitResult.SKIP_SUBTREE
          else java.nio.file.FileVisitResult.CONTINUE
        override def visitFile(file: Path, attrs: java.nio.file.attribute.BasicFileAttributes) =
          found += TreeFiles.slashed(root.relativize(file))
          count += 1
          if count < 50_000 then java.nio.file.FileVisitResult.CONTINUE
          else
            // A list cut short could miss the test that the change needs.
            unread = Some("The project has more than 50000 files, so the list of them")
            java.nio.file.FileVisitResult.TERMINATE
        // A test that cannot be read could be one the change needs: then no test is left out.
        override def visitFileFailed(file: Path, problem: java.io.IOException) =
          unread = Some(TreeFiles.slashed(root.relativize(file)) + ": " + Problems.text(problem))
          java.nio.file.FileVisitResult.TERMINATE
    )
    unread.toLeft(found.result())

  /** Commits exactly the accepted set: its hunks are put onto what `HEAD` holds in an index of its own, so that neither
    * other staged files nor hand edits of the same files go in. What the person staged stays staged. Gives the commit.
    */
  def commit(root: Path, accepted: Accepted, message: String): Either[String, Committed] = ChangeSets.attempt {
    require(message.trim.nonEmpty, "Enter a commit message")
    val files = ChangeSets.journal(root, accepted.journal).getOrElse(sys.error("The accepted changes were taken back"))
    val (top, kind) = VersionControl.locate(root).getOrElse(sys.error("The project is not in a Git repository"))
    require(kind == Vcs.Git, "Committing an accepted set works with Git")
    val vcs = VersionControl(top, Vcs.Git)
    val prefix = top.toRealPath().relativize(root.toRealPath()).toString.replace('\\', '/') match
      case ""    => ""
      case other => other + "/"
    val head = Try(vcs.invoke("rev-parse", "--verify", "-q", "HEAD^{commit}").trim).toOption.filter(_.nonEmpty)
    // In the form of the working tree (line ends, filters), as the journal keeps the texts.
    def committed(path: String) =
      head.flatMap(at => Try(vcs.invoke("cat-file", "--filters", s"$at:$path")).toOption)
    val targets = files.map { (file, old, after) =>
      val path = prefix + file
      val there = committed(path)
      val wanted = onto(old, there, after).getOrElse(sys.error(
        if old.nonEmpty && there.nonEmpty then
          s"$file has lines that are not committed beside the accepted ones: commit them first, or commit by hand"
        else s"$file is not in Git as the accepted change found it: commit it first, or by hand"
      ))
      (path, there, wanted)
    }
    val index = Files.createTempFile("aivrelon-index", "")
    try
      Files.delete(index)
      val own = Map("GIT_INDEX_FILE" -> index.toString)
      def git(input: String, args: String*) = vcs.execute(args.toVector, input, 120, environment = own)
      head.fold(git("", "read-tree", "--empty"))(at => git("", "read-tree", at))
      targets.map((path, _, wanted) => path -> wanted).foreach {
        case (path, Some(text)) =>
          val blob = git(text, "hash-object", "-w", "--stdin", "--path=" + path).trim
          val mode = head.flatMap(at => Try(vcs.invoke("ls-tree", at, "--", path).trim).toOption)
            .flatMap(_.split("\\s+").headOption).filter(_.startsWith("100")).getOrElse("100644")
          git("", "update-index", "--add", "--cacheinfo", s"$mode,$blob,$path")
        case (path, None) => git("", "update-index", "--force-remove", "--", path)
      }
      val tree = git("", "write-tree").trim
      require(head.forall(at => vcs.invoke("rev-parse", at + "^{tree}").trim != tree), "Nothing to commit")
      val made = git(
        "",
        (Vector("commit-tree", tree) ++ head.toVector.flatMap(Vector("-p", _)) ++
          Vector("-m", message.trim))*
      ).trim
      // The person's index, prepared before HEAD moves: a file that had nothing staged follows the new commit; staged
      // edits are moved onto it, so that the index does not take the accepted lines back. Those that cannot be moved
      // are named.
      val lock = Path.of(vcs.invoke("rev-parse", "--path-format=absolute", "--git-path", "index.lock").trim)
      require(!Files.exists(lock), "Git is busy with the index (index.lock): try again when it is done")
      var entries = Vector.empty[String]
      var removed = Vector.empty[String]
      val kept = targets.flatMap { (path, there, wanted) =>
        val entry = Try(vcs.invoke("ls-files", "-s", "--", path).trim).toOption.filter(_.nonEmpty)
          .map(_.split("\\s+").toVector)
        val staged = entry.flatMap(_.lift(1))
        val before = head.flatMap(at => Try(vcs.invoke("rev-parse", "-q", "--verify", s"$at:$path").trim).toOption)
        if staged == before then
          git("", "ls-files", "-s", "--", path).trim.split("\\s+").toVector match
            case Vector(mode, blob, _, _*) => entries :+= s"$mode $blob\t$path"
            case _                         => removed :+= path
          None
        else
          staged.flatMap { blob =>
            val text = Try(vcs.invoke("cat-file", "--filters", "--path=" + path, blob)).toOption
            onto(there, text, wanted) match
              case Some(Some(moved)) =>
                val fresh = vcs.execute(Vector("hash-object", "-w", "--stdin", "--path=" + path), moved, 120).trim
                entries :+= s"${entry.flatMap(_.headOption).getOrElse("100644")} $fresh\t$path"
                None
              case _ => Some(path.stripPrefix(prefix))
          }
      }
      vcs.invoke((Vector("update-ref", "-m", "aivrelon: commit an accepted set", "HEAD", made) ++ head.toVector)*)
      try
        if entries.nonEmpty then
          vcs.execute(Vector("update-index", "--index-info"), entries.mkString("", "\n", "\n"), 120)
        if removed.nonEmpty then vcs.invoke((Vector("update-index", "--force-remove", "--") ++ removed)*)
      catch
        case problem: Exception =>
          // The index could not follow: HEAD goes back, so that nothing stages the accepted lines' reversal.
          head.fold(vcs.invoke("update-ref", "-d", "HEAD", made))(at => vcs.invoke("update-ref", "HEAD", at, made))
          throw problem
      FlightRecorder.record(root, "commit", message.trim.linesIterator.next())
      Committed(made, kept)
    finally Files.deleteIfExists(index)
  }

  /** What `commit` made; `staged` are files whose staged edits could not be moved onto it and still hold the old lines.
    */
  case class Committed(id: String, staged: Vector[String])

  /** The change from `base` to `theirs` put onto `ours`; None when a hunk of it touches a change of `ours`. */
  private def onto(base: Option[String], ours: Option[String], theirs: Option[String]): Option[Option[String]] =
    if ours == base then Some(theirs)
    else if theirs == base then Some(ours)
    else
      (base, ours, theirs) match
        case (Some(was), Some(text), Some(fresh)) =>
          val hand = LineDiff.edits(LineDiff.lines(was), LineDiff.lines(text))
          val mine = LineDiff.edits(LineDiff.lines(was), LineDiff.lines(fresh))
          val moved = mine.flatMap(LineDiff.move(_, hand))
          Option.when(moved.size == mine.size)(Some(LineDiff.make(LineDiff.lines(text), moved).mkString))
        case (Some(_), Some(_), None) => Some(None)
        case _                        => None

  /** The differences of a group as they are shown: each file, its hunks with two lines around them, and the hunks that
    * touched a hand edit, marked stale.
    */
  def shown(split: Split, group: String): Vector[Line] =
    val around = 2
    val files = split.parts.filter(_.hunks.exists(_.group == group)).flatMap { part =>
      val mine = part.hunks.filter(_.group == group).sortBy(_.edit.start)
      val base = part.base.fold(Vector.empty[String])(LineDiff.lines)
      val kind = if part.base.isEmpty then " (new)" else if part.deletes then " (deleted)" else ""
      var shift = 0
      Line(part.file, None, '@', part.file + kind) +: mine.flatMap { hunk =>
        val at = hunk.edit.start + shift
        val before = (hunk.edit.start - around).max(0)
        val lines =
          base.slice(before, hunk.edit.start).zipWithIndex.map((text, index) =>
            Line(part.file, Some(at - (hunk.edit.start - before) + index + 1), ' ', text.stripLineEnd)
          ) ++ hunk.edit.old.map(text => Line(part.file, None, '-', text.stripLineEnd)) ++
            hunk.edit.fresh.zipWithIndex.map((text, index) =>
              Line(part.file, Some(at + index + 1), '+', text.stripLineEnd)
            ) ++ base.slice(hunk.edit.end, hunk.edit.end + around).zipWithIndex.map((text, index) =>
              Line(part.file, Some(at + hunk.edit.fresh.size + index + 1), ' ', text.stripLineEnd)
            )
        shift += hunk.edit.delta
        Line(part.file, None, '~', "") +: lines
      }
    }
    val stale = split.group(group).toVector.flatMap(_.stale).groupBy(_.file).toVector.sortBy(_._1).flatMap {
      (file, hunks) =>
        Line(file, None, '@', file + " (not made: it touched your edit)", stale = true) +: hunks.flatMap(hunk =>
          hunk.edit.old.map(text => Line(file, None, '-', text.stripLineEnd, stale = true)) ++
            hunk.edit.fresh.map(text => Line(file, None, '+', text.stripLineEnd, stale = true))
        )
    }
    files ++ stale

  // What follows are the parts of the work above.

  private def now(root: Path, file: String): Option[String] =
    ChangeSets.read(ChangeSets.inside(root, file)).map { bytes =>
      val text = String(bytes, UTF_8)
      require(text.getBytes(UTF_8).sameElements(bytes), "Only text in UTF-8 can be changed: " + file)
      text
    }

  private def part(file: String, base: Option[String], after: Option[String], next: Int): Part =
    def hunks(edits: Vector[Edit]) = edits.zipWithIndex.map((edit, index) => Hunk(next + index, file, edit, ""))
    (base, after) match
      case (None, Some(text)) => Part(file, None, false, hunks(Vector(Edit(0, Vector.empty, LineDiff.lines(text)))))
      case (Some(text), None) => Part(file, base, true, hunks(Vector(Edit(0, LineDiff.lines(text), Vector.empty))))
      case (Some(text), Some(fresh)) if text != fresh =>
        Part(file, base, false, hunks(LineDiff.edits(LineDiff.lines(text), LineDiff.lines(fresh))))
      case _ => Part(file, base, false, Vector.empty)

  /** Moves the proposal onto the files as they are now. A hunk that touches a hand edit leaves its group, which is
    * marked to be prepared again; the others move over the edit. Tells whether anything changed.
    */
  private def rebase(root: Path, split: Split): (Split, Boolean) =
    var stale = Map.empty[String, Vector[(Hunk, String)]]
    def leave(hunk: Hunk, why: String) = stale +=
      hunk.group -> (stale.getOrElse(hunk.group, Vector.empty) :+ (hunk, why))
    var changed = false
    val parts = split.parts.flatMap { part =>
      val current = now(root, part.file)
      if current == part.base then Some(part)
      else
        changed = true
        (part.base, current) match
          case (Some(base), Some(text)) if !part.deletes =>
            val hand = LineDiff.edits(LineDiff.lines(base), LineDiff.lines(text))
            val kept = part.hunks.flatMap(hunk =>
              LineDiff.move(hunk.edit, hand) match
                case Some(edit) => Some(hunk.copy(edit = edit))
                case None       =>
                  val near = hand.find(LineDiff.touch(_, hunk.edit)).fold(hunk.edit.start)(_.start) + 1
                  leave(hunk, s"${part.file} was edited by hand near line $near")
                  None
            )
            Option.when(kept.nonEmpty)(part.copy(base = current, hunks = kept))
          case (Some(_), Some(_)) =>
            part.hunks.foreach(leave(_, s"${part.file} was edited by hand, so it is not deleted"))
            None
          case (Some(_), None) =>
            part.hunks.foreach(leave(_, s"${part.file} was deleted by hand"))
            None
          case (None, _) =>
            part.hunks.foreach(leave(_, s"${part.file} was made by hand"))
            None
    }
    val groups = split.groups.map(one =>
      stale.get(one.id).fold(one) { more =>
        val stays = "the hand edit stays"
        val why = (one.conflict.toVector.flatMap(_.split("; ")) ++ more.map(_._2)).distinct.filterNot(_ == stays)
        one.copy(stale = one.stale ++ more.map(_._1), conflict = Some((why :+ stays).mkString("; ")))
      }
    ).filter(one => parts.exists(_.hunks.exists(_.group == one.id)) || one.stale.nonEmpty)
    (split.copy(parts = parts, groups = groups), changed)

  /** A proposal written without groups: grouped by the kind of its files, against the files as they are now. A file
    * that changed since the proposal was written puts its hunks aside, as a conflict.
    */
  private def upgrade(root: Path, proposal: ChangeSets.Proposal): Split =
    var next = 0
    val all = proposal.changes.map { change =>
      val current = now(root, change.file)
      val made = part(change.file, current, change.after, next)
      next += made.hunks.size
      (made, current.map(text => ChangeSets.hash(text.getBytes(UTF_8))) == change.before)
    }
    val (assigned, groups) = grouped(all.map(_._1), Vector.empty)
    val moved = assigned.zip(all.map(_._2))
    val aside = moved.filterNot(_._2).flatMap(_._1.hunks)
    val marked = groups.map(one =>
      val mine = aside.filter(_.group == one.id)
      if mine.isEmpty then one
      else
        one.copy(
          stale = mine,
          conflict = Some(mine.map(_.file).distinct.mkString(", ") + " changed since the proposal was written")
        )
    )
    val parts = moved.filter(_._2).map(_._1).filter(_.hunks.nonEmpty)
    Split(proposal.id, proposal.title, parts, needed(parts, marked, Vector.empty), next)

  private val builds = Set(
    "project.scala",
    "build.sbt",
    "pom.xml",
    "build.gradle",
    "build.gradle.kts",
    "settings.gradle",
    "settings.gradle.kts",
    "gradle.properties",
    "package.json",
    "package-lock.json",
    "pyproject.toml",
    "requirements.txt",
    "setup.py",
    "setup.cfg",
    "cargo.toml",
    "go.mod",
    "makefile",
    "dockerfile"
  )

  /** The kind of a file, when the assistant named no group for it. */
  private def kind(file: String): String =
    val name = file.substring(file.lastIndexOf('/') + 1).toLowerCase
    val extension = TreeFiles.extension(name)
    if file.startsWith("specs/") then "Specifications"
    else if AffectedTests.isTest(file) then "Tests"
    else if extension == "md" || file.startsWith("docs/") || Set("txt", "adoc", "rst")(extension) then "Documents"
    else if builds(name) || Set("sh", "cmd", "ps1")(extension) then "Build and settings"
    else
      file.lastIndexOf('/') match
        case -1 => "Code"
        case at => "Code in " + file.take(at)

  /** Puts each hunk into the first group the assistant named for its lines, otherwise into the group of its kind. */
  private def grouped(parts: Vector[Part], named: Vector[Named]): (Vector[Part], Vector[Group]) =
    val titled = named.groupBy(_.title.toLowerCase).values.map(_.head).toVector
      .sortBy(one => named.indexWhere(_.title.equalsIgnoreCase(one.title)))
    var groups = titled.zipWithIndex.map((one, index) => Group("g" + (index + 1), one.title, one.why))
    def kindGroup(file: String): String =
      val title = kind(file)
      groups.find(one => one.title == title && one.why.startsWith("Grouped by")).fold {
        val made = Group("g" + (groups.size + 1), title, "Grouped by the kind of file: the assistant named no group")
        groups :+= made
        made.id
      }(_.id)
    val assigned = parts.map { part =>
      var shift = 0
      part.copy(hunks = part.hunks.map { hunk =>
        val from = hunk.edit.start + shift + 1
        val until = from + hunk.edit.fresh.size.max(1) - 1
        shift += hunk.edit.delta
        val owner = titled.indexWhere(_.files.exists {
          case (file, range) => file == part.file && range.forall((low, high) => low <= until && from <= high)
        })
        hunk.copy(group = if owner >= 0 then groups(owner).id else kindGroup(part.file))
      })
    }
    val used = assigned.flatMap(_.hunks.map(_.group)).toSet
    (assigned, groups.filter(one => used(one.id)))

  private val declared =
    """\b(?:def|class|object|trait|enum|val|var|fun|function|interface|struct|type|let|const|record|fn|func)\s+([A-Za-z_$][A-Za-z0-9_$]*)""".r
  private val method =
    """\b(?:public|private|protected|static|internal|override)\b[^=;(){}\n]*?\b([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""".r
  private val word = """[A-Za-z_$][A-Za-z0-9_$]*""".r

  /** The dependencies: those the assistant named, and a group that uses a name another one brings (declares it, or
    * makes the file of that name) needs it.
    */
  private def needed(parts: Vector[Part], groups: Vector[Group], named: Vector[Named]): Vector[Group] =
    val existing = parts.flatMap(_.base).flatMap(text => word.findAllIn(text)).toSet
    def added(group: String) = parts.flatMap(_.hunks).filter(_.group == group).flatMap(_.edit.fresh).mkString
    val brought = groups.map { one =>
      val text = added(one.id)
      val files = parts.filter(part => part.base.isEmpty && part.hunks.exists(_.group == one.id))
        .map(part => part.file.substring(part.file.lastIndexOf('/') + 1).takeWhile(_ != '.'))
      one.id ->
        ((declared.findAllMatchIn(text).map(_.group(1)) ++ method.findAllMatchIn(text).map(_.group(1)) ++
          files).toSet -- existing)
    }.toMap
    val used = groups.map(one => one.id -> word.findAllIn(added(one.id)).toSet).toMap
    groups.map { one =>
      val asked = named.find(_.title.equalsIgnoreCase(one.title)).toVector.flatMap(_.needs).flatMap(title =>
        groups.find(other => other.id != one.id && other.title.equalsIgnoreCase(title.trim)).map(other =>
          Need(other.id, byAssistant)
        )
      )
      val found = groups.filter(other => other.id != one.id && !asked.exists(_.group == other.id)).flatMap { other =>
        val names = (brought(other.id) -- brought(one.id)).filter(used(one.id)).toVector.sorted
        Option.when(names.nonEmpty)(Need(other.id, "uses " + names.take(3).mkString(", ")))
      }
      one.copy(needs = asked ++ found)
    }

  private def store(root: Path, split: Split, id: Option[String]): Split =
    val changes = split.parts.filter(_.hunks.nonEmpty).map(part =>
      ChangeSets.Change(
        part.file,
        part.base.map(text => ChangeSets.hash(text.getBytes(UTF_8))),
        split.text(part, _ => true)
      )
    )
    val proposal = ChangeSets.keep(root, split.title, changes, Some(json(split)), id)
    split.copy(id = proposal.id)

  private def json(split: Split): JsonObject =
    def strings(values: Vector[String]) =
      val list = JsonArray()
      values.foreach(list.add)
      list
    def hunk(one: Hunk) =
      val made = JsonObject()
      made.addProperty("id", one.id)
      made.addProperty("file", one.file)
      made.addProperty("start", one.edit.start)
      made.add("old", strings(one.edit.old))
      made.add("fresh", strings(one.edit.fresh))
      made.addProperty("group", one.group)
      made
    def list[A](values: Vector[A])(each: A => JsonElement) =
      val made = JsonArray()
      values.foreach(value => made.add(each(value)))
      made
    val all = JsonObject()
    all.addProperty("next", split.next)
    all.add(
      "files",
      list(split.parts) { part =>
        val made = JsonObject()
        made.addProperty("file", part.file)
        part.base.fold(made.add("base", JsonNull.INSTANCE))(made.addProperty("base", _))
        made.addProperty("deletes", part.deletes)
        made.add("hunks", list(part.hunks)(hunk))
        made
      }
    )
    all.add(
      "groups",
      list(split.groups) { group =>
        val made = JsonObject()
        made.addProperty("id", group.id)
        made.addProperty("title", group.title)
        made.addProperty("why", group.why)
        made.add(
          "needs",
          list(group.needs) { need =>
            val one = JsonObject()
            one.addProperty("group", need.group)
            one.addProperty("why", need.why)
            one
          }
        )
        made.add(
          "remarks",
          list(group.remarks) { remark =>
            val one = JsonObject()
            one.addProperty("file", remark.file)
            one.addProperty("line", remark.line)
            one.addProperty("quote", remark.quote)
            one.addProperty("text", remark.text)
            one
          }
        )
        group.conflict.fold(made.add("conflict", JsonNull.INSTANCE))(made.addProperty("conflict", _))
        made.add("stale", list(group.stale)(hunk))
        made
      }
    )
    all

  private def read(id: String, title: String, all: JsonObject): Split =
    def strings(of: JsonObject, name: String) = of.getAsJsonArray(name).asScala.toVector.map(_.getAsString)
    def objects(of: JsonObject, name: String) = of.getAsJsonArray(name).asScala.toVector.map(_.getAsJsonObject)
    def text(of: JsonObject, name: String) = Option(of.get(name)).filterNot(_.isJsonNull).map(_.getAsString)
    def hunk(one: JsonObject) = Hunk(
      one.get("id").getAsInt,
      one.get("file").getAsString,
      Edit(one.get("start").getAsInt, strings(one, "old"), strings(one, "fresh")),
      one.get("group").getAsString
    )
    Split(
      id,
      title,
      objects(all, "files").map(part =>
        Part(
          part.get("file").getAsString,
          text(part, "base"),
          part.get("deletes").getAsBoolean,
          objects(part, "hunks").map(hunk)
        )
      ),
      objects(all, "groups").map(group =>
        Group(
          group.get("id").getAsString,
          group.get("title").getAsString,
          group.get("why").getAsString,
          objects(group, "needs").map(need => Need(need.get("group").getAsString, need.get("why").getAsString)),
          objects(group, "remarks").map(remark =>
            Remark(
              remark.get("file").getAsString,
              remark.get("line").getAsInt,
              remark.get("quote").getAsString,
              remark.get("text").getAsString
            )
          ),
          text(group, "conflict"),
          objects(group, "stale").map(hunk)
        )
      ),
      all.get("next").getAsInt
    )
