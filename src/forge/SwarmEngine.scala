package forge

import forge.Swarm.{Board, Brief, Check, Decision, Part, Report, Role, State, Subtask, Supply}
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicBoolean
import scala.util.Try

/** Runs the swarms of one project (roadmap F10). Each worker runs on a thread of `Threads`, in a `git worktree` of its
  * own with a branch of its own, and shows in the Tasks panel where it can be stopped. Git runs through `Processes`
  * (`VersionControl`). A finished part is merged into the integration branch at once; a conflict aborts that merge and
  * goes to a fixer, or to the person when no fixer may run. When every part is in, the checks and the Passport run on
  * the integration copy, inside the scope of the task's checks (F2).
  *
  * `workers` gives the worker of a role, None when the role has none. `coordinator` answers the question of the split
  * with its words and the tokens it spent. `check` and `passport` are stand-ins for tests; by default the check is the
  * project's check recipe (approved in `approvals`), else the tests aivrelon finds, and the Passport verifies the
  * feature in the integration copy.
  */
final class SwarmEngine(
  val root: Path,
  workers: Role => Option[Swarm.Worker],
  coordinator: String => Either[String, (String, Long)],
  tasks: Path = PipelineWork.usual,
  check: (Path, RunScope.Scope) => (String, Option[Boolean]) = null,
  passport: (Path, String) => Either[String, (String, Boolean)] = null,
  approvals: Option[Recipes.Approvals] = None,
  sandbox: RunScope.Sandbox = RunScope.current,
  queue: Option[TaskQueue] = None,
  logs: Path = Recipes.logs,
  clock: () => Long = () => System.currentTimeMillis()
):
  val store: Swarm.Store = Swarm.Store(root)
  private val lock = Object()
  private val merging = Object()
  private var boards = Map.empty[String, Board]
  private var driving = Set.empty[String]
  private var stopping = Set.empty[String]
  private var stoppers = Map.empty[(String, String), AtomicBoolean]
  private var listeners = Vector.empty[Board => Unit]

  private def git(folder: Path) = VersionControl(folder, Vcs.Git)

  /** Told after every change of a board, on the thread that made it or beside it; notices may come out of order, so a
    * listener that shows the board reads `board(id)` when it shows it. Gives what ends the listening.
    */
  def listen(listener: Board => Unit): () => Unit =
    lock.synchronized { listeners :+= listener }
    () => lock.synchronized { listeners = listeners.filterNot(_ eq listener) }

  def board(id: String): Option[Board] = lock.synchronized {
    boards.get(id).orElse(store.read(id).map { found =>
      boards += id -> found
      found
    })
  }

  def running(id: String): Boolean = lock.synchronized(driving(id))

  private def update(id: String)(change: Board => Board): Board =
    val (changed, told) = lock.synchronized {
      val now = change(board(id).getOrElse(throw IllegalArgumentException("No swarm " + id)))
      boards += id -> now
      store.save(now)
      lock.notifyAll()
      now -> listeners
    }
    told.foreach(_(changed))
    changed

  // ---------------------------------------------------------------- the plan

  /** The coordinator splits the feature into subtasks. With fewer than two independent ones, the board holds one
    * subtask for one agent and says so. `task` is the local task the swarm works for: its decisions and the scope of
    * its checks come with it.
    */
  def plan(
    feature: String,
    supply: Supply,
    task: Option[Pipeline.Run] = None,
    branch: String = ""
  ): Either[String, Board] =
    for
      spec <- Specs.read(root).find(_.name == feature).toRight(s"No feature $feature in specs/")
      _ <- Either.cond(spec.requirements.exists(_.criteria.nonEmpty), (), s"$feature has no criteria to split by")
      tasksText = Try(Files.readString(spec.file.resolveSibling("tasks.md"))).getOrElse("")
      files = known(root)
      rules = projectRules(root)
      (said, tokens) <- coordinator(Swarm.coordination(spec, tasksText, files, rules))
      plan <- Swarm.plan(spec, said)
      name =
        if branch.isBlank then s"swarm-$feature-${java.lang.Long.toString(clock(), 36).takeRight(4)}" else branch.trim
      _ <- Either.cond(
        name.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}") && !name.contains("..") && !name.endsWith(".lock"),
        (),
        "Not a name for a branch: " + name
      )
    yield
      val chosen = if plan.swarmed then plan else plan.single
      val id = s"$feature-${java.lang.Long.toString(clock(), 36)}".replaceAll("[^A-Za-z0-9-]", "-").take(60)
      val made = Swarm.note(
        Board(
          id,
          feature,
          task.fold("")(_.id),
          "",
          name,
          None,
          supply,
          plan.swarmed,
          chosen.subtasks.map(Part(_)),
          spent = tokens,
          created = clock()
        ),
        if plan.swarmed then
          s"planned ${plan.subtasks.size} subtasks, ${plan.independent.size} of them independent"
        else s"one agent does the task: ${plan.independent.size} independent subtask of ${plan.subtasks.size}"
      )
      lock.synchronized { boards += id -> made }
      store.save(made)
      FlightRecorder.record(
        root,
        "swarm",
        s"$id planned: ${made.parts.size} parts" + (if made.swarmed then "" else ", one agent")
      )
      made

  private def known(folder: Path): Vector[String] =
    Try(git(folder).invoke("ls-files", "--cached", "--others", "--exclude-standard").linesIterator.map(_.trim)
      .filter(_.nonEmpty).toVector.distinct).getOrElse(Vector.empty)

  /** The rules of the project (AGENTS.md, CLAUDE.md), shortened: the coordinator plans by them. */
  private def projectRules(folder: Path): String =
    Vector("AGENTS.md", "CLAUDE.md").flatMap(name => Try(Files.readString(folder.resolve(name))).toOption)
      .map(_.take(6_000)).mkString("\nRules of the project:\n", "\n", "\n") match
      case "\nRules of the project:\n\n" => ""
      case text                          => text

  /** A new supply, for the next start. */
  def supply(id: String, supply: Supply): Board =
    update(id)(board => Swarm.note(board.copy(supply = supply), s"supply: $supply"))

  // ---------------------------------------------------------------- running

  /** Starts the swarm on a thread of its own: the window stays free. */
  def start(id: String): Unit =
    Threads.io("swarm-" + id, () => Problems.ignore("the swarm writes its failure on its board")(run(id)))

  /** Stops new workers and tells the running ones to stop. */
  def stop(id: String): Unit =
    lock.synchronized {
      if driving(id) then stopping += id
      stoppers.filter(_._1._1 == id).values.foreach(_.set(true))
      lock.notifyAll()
    }

  /** Runs the swarm to its end on this thread: workers start as the needs, the files and the supply allow, each
    * finished part is merged, and when every part is in the integration branch is checked. Gives the board at the end.
    */
  def run(id: String): Board =
    val mine = lock.synchronized {
      if driving(id) then false
      else
        driving += id
        stopping -= id
        true
    }
    if !mine then board(id).get
    else
      try
        update(id)(board =>
          Swarm.note(
            board.copy(
              started = clock(),
              spent = board.spent,
              reached = "",
              parts = board.parts.map(part =>
                if part.state == State.Left || part.state == State.Stopped then
                  part.copy(state = State.Pending, words = "")
                else part
              )
            ),
            s"started with ${board.supply.workers} workers at once, ${board.supply.tokens}k tokens, ${board.supply.minutes} minutes"
          )
        )
        prepare(id) match
          case Left(problem) => update(id)(Swarm.note(_, "the integration copy could not be made: " + problem))
          case Right(_)      =>
            loop(id)
            val now = board(id).get
            if now.finished && !lock.synchronized(stopping(id)) && now.parts.nonEmpty then integrate(id)
            else
              update(id)(board =>
                val waiting = board.parts.filterNot(one => one.state == State.Done || one.state == State.Dropped)
                Swarm.note(
                  board.copy(parts =
                    board.parts.map(part =>
                      if part.state != State.Pending then part
                      else
                        val open = part.subtask.needs.filterNot(need => board.part(need).exists(_.state == State.Done))
                        part.copy(words = if open.isEmpty then part.words else "waits for " + open.mkString(", "))
                    )
                  ),
                  s"stopped with ${waiting.size} parts not in: " +
                    waiting.map(one => s"${one.id} ${one.state.title.toLowerCase}").mkString(", ")
                )
              )
      finally
        val told = lock.synchronized {
          driving -= id
          stopping -= id
          lock.notifyAll()
          listeners
        }
        board(id).foreach(ended => told.foreach(_(ended)))

  private enum Step:
    case Start(parts: Vector[Part])
    case Wait
    case End

  private def loop(id: String): Unit =
    var going = true
    while going do
      val step = lock.synchronized {
        val now = board(id).get
        if stopping(id) then
          val stopped = now.copy(parts =
            now.parts.map(part =>
              if part.state == State.Pending then part.copy(state = State.Stopped, words = "not started: stopped")
              else part
            )
          )
          if stopped != now then saveLocked(stopped)
          if now.running.isEmpty then Step.End else Step.Wait
        else
          Swarm.reached(now, clock()) match
            case Some(why) =>
              val left = now.copy(
                reached = why,
                parts = now.parts.map(part =>
                  if part.state == State.Pending then part.copy(state = State.Left, words = "not started: " + why)
                  else part
                )
              )
              if left != now then saveLocked(Swarm.note(left, s"no new workers: $why; ${left.left.size} subtasks left"))
              if now.running.isEmpty then Step.End else Step.Wait
            case None =>
              val go = Swarm.ready(now)
              if go.nonEmpty then
                val ids = go.map(_.id).toSet
                saveLocked(now.copy(parts =
                  now.parts.map(part =>
                    if ids(part.id) then part.copy(state = State.Running, words = "working") else part
                  )
                ))
                Step.Start(go)
              else if now.running.isEmpty then Step.End
              else Step.Wait
      }
      step match
        case Step.Start(parts) => parts.foreach(part => launch(id, part))
        case Step.Wait         => lock.synchronized(lock.wait(200))
        case Step.End          => going = false

  /** Saves a board while the lock is held; the listeners hear it at once after. */
  private def saveLocked(changed: Board): Unit =
    boards += changed.id -> changed
    store.save(changed)
    val told = listeners
    // Told beside the lock, with the board as it is then: a later change may have been told already.
    Threads.io(() => board(changed.id).foreach(latest => told.foreach(_(latest))))

  private case class Finished(
    report: Report,
    commit: String,
    changed: Vector[String],
    conflict: Vector[String],
    branch: String
  )

  private def launch(id: String, part: Part): Unit =
    val flag = AtomicBoolean(false)
    lock.synchronized { stoppers += (id, part.id) -> flag }
    val now = board(id).get
    val entry = queue.map(_.start(
      s"Swarm ${now.feature}: ${part.id} (${part.subtask.role.title})",
      "swarm",
      Some(() => flag.set(true))
    ))
    Threads.io(
      "swarm-worker-" + part.id,
      () =>
        val started = clock()
        val outcome =
          Try(perform(id, part, () => flag.get || lock.synchronized(stopping(id)))).toEither.left
            .map(problem => Problems.text(problem) -> 0L).flatten
        val seconds = (clock() - started) / 1000
        lock.synchronized { stoppers -= ((id, part.id)) }
        entry.foreach(one =>
          queue.foreach(_.finish(
            one,
            outcome.fold(
              _ => if flag.get then TaskQueue.State.Stopped else TaskQueue.State.Failed,
              _ => TaskQueue.State.Done
            )
          ))
        )
        finish(id, part, outcome, seconds, flag.get)
    )

  /** What a part left on the board: its state, cost, facts and findings; a conflict goes to a fixer or the person. */
  private def finish(id: String, part: Part, outcome: Either[(String, Long), Finished], seconds: Long, stopped: Boolean)
    : Unit =
    val by = s"${part.id} (${part.subtask.role.title})"
    update(id) { board =>
      val tokens = outcome.fold(_._2, _.report.tokens)
      def set(change: Part => Part)(in: Board): Board =
        in.copy(parts = in.parts.map(one => if one.id == part.id then change(one) else one))
      val costed = set(_.copy(tokens = part.tokens + tokens, seconds = part.seconds + seconds))(
        board.copy(spent = board.spent + tokens)
      )
      outcome match
        case Left((problem, _)) =>
          val state = if stopped then State.Stopped else State.Failed
          Swarm.note(
            set(_.copy(state = state, words = problem.take(500)))(costed),
            s"${part.id} ${state.title.toLowerCase}: ${problem.take(200)}"
          )
        case Right(done) =>
          val facts = done.report.facts.map(fact => fact.copy(by = by, time = clock()))
          val withFacts = costed.copy(facts = costed.facts ++ facts, findings = costed.findings ++ done.report.findings)
          if done.conflict.nonEmpty then
            val files = done.conflict.mkString(", ")
            val fixer = workers(Role.Fixer).filter(_ => part.fixes.isEmpty && Swarm.reached(withFacts, clock()).isEmpty)
            val marked = set(_.copy(branch = done.branch, commit = done.commit, changed = done.changed))(withFacts)
            fixer match
              case Some(_) =>
                val fixId = "fix-" + part.id
                val subtask = Subtask(
                  fixId,
                  s"Resolve the conflict of ${part.id}",
                  Role.Fixer,
                  part.subtask.criteria,
                  done.conflict,
                  Vector.empty
                )
                val fixPart = Part(subtask, fixes = part.id)
                val added =
                  if marked.part(fixId).nonEmpty then
                    marked.copy(parts = marked.parts.map(one => if one.id == fixId then fixPart else one))
                  else marked.copy(parts = marked.parts :+ fixPart)
                Swarm.note(
                  set(_.copy(state = State.Conflict, words = s"conflict in $files: goes to the fixer $fixId"))(added),
                  s"${part.id} met a conflict in $files; the merge was stopped and goes to $fixId"
                )
              case None if part.fixes.nonEmpty =>
                // The fixer's own merge met another conflict: the part it fixes waits for the person.
                val failed =
                  set(_.copy(state = State.Failed, words = s"its merge met another conflict in $files"))(marked)
                Swarm.note(
                  failed.copy(parts =
                    failed.parts.map(one =>
                      if one.id == part.fixes then
                        one.copy(words = s"conflict: waits for you (the fixer ${part.id} met another in $files)")
                      else one
                    )
                  ),
                  s"${part.id} met another conflict in $files; ${part.fixes} waits for the person"
                )
              case None =>
                val words = s"conflict in $files: waits for you. Merge ${done.branch} into ${board.branch} in " +
                  s"${board.copy.getOrElse("")}, then press Merged"
                Swarm.note(
                  set(_.copy(state = State.Conflict, words = words))(marked),
                  s"${part.id} met a conflict in $files; the merge was stopped and waits for the person"
                )
          else
            val words = (if done.report.words.isBlank then "done" else done.report.words.take(300)) +
              (if done.changed.isEmpty then "" else s" (${done.changed.size} files merged)")
            val merged = set(_.copy(
              state = State.Done,
              words = words,
              branch = done.branch,
              commit = done.commit,
              changed = done.changed
            ))(withFacts)
            val fixedToo =
              if part.fixes.isEmpty then merged
              else
                merged.copy(parts =
                  merged.parts.map(one =>
                    if one.id == part.fixes then one.copy(state = State.Done, words = s"merged by the fixer ${part.id}")
                    else one
                  )
                )
            Swarm.note(
              fixedToo,
              s"${part.id} done" + (if done.commit.isEmpty then "" else s", merged ${done.commit.take(7)}")
            )
    }
    FlightRecorder.record(root, "swarm", s"$id ${part.id}: " + outcome.fold(_._1.take(120), _ => "done"))

  /** The integration branch and its working copy: made once, from the base (the current branch of the project). */
  private def prepare(id: String): Either[String, Path] =
    val now = board(id).get
    now.copy.filter(copy => Files.exists(copy.resolve(".git"))) match
      case Some(copy) => Right(copy)
      case None       =>
        Try {
          val vcs = git(root)
          val base =
            if now.base.nonEmpty then now.base
            else Try(vcs.invoke("symbolic-ref", "--short", "HEAD").trim).getOrElse(vcs.invoke("rev-parse", "HEAD").trim)
          Files.createDirectories(tasks)
          val target =
            tasks.resolve((root.getFileName.toString + "-" + now.branch).replaceAll("[^A-Za-z0-9._-]", "-")).normalize
          require(!Files.exists(target), "Something is already at " + target)
          if exists(vcs, "refs/heads/" + now.branch) then vcs.invoke("worktree", "add", target.toString, now.branch)
          else vcs.invoke("worktree", "add", "--no-track", "-b", now.branch, target.toString, base)
          update(id)(board =>
            Swarm.note(board.copy(copy = Some(target), base = base), s"integration branch ${board.branch} from $base")
          )
          target
        }.toEither.left.map(Problems.text)

  private def exists(vcs: VersionControl, ref: String): Boolean =
    Try(vcs.invoke("rev-parse", "--verify", "--quiet", ref)).isSuccess

  private def conflicted(vcs: VersionControl): Vector[String] =
    Try(vcs.invoke(
      "diff",
      "--name-only",
      "--diff-filter=U"
    )).getOrElse("").linesIterator.map(_.trim).filter(_.nonEmpty).toVector

  private val marks = "(?m)^(<<<<<<<|=======|>>>>>>>)( |$)".r

  /** The work of one part in its own copy: the worker, the check of what it changed against its role and files, its
    * commit, and the merge into the integration branch. Left: the problem and the tokens spent.
    */
  private def perform(id: String, part: Part, stopped: () => Boolean): Either[(String, Long), Finished] =
    val now = board(id).get
    val subtask = part.subtask
    workers(subtask.role).toRight(s"No worker for the role ${subtask.role.title}" -> 0L).flatMap { worker =>
      val integration = now.copy.get
      val branch = s"swarm/${now.id}/${part.id}"
      val copy =
        tasks.resolve(s"${root.getFileName}-swarm-${now.id}-${part.id}".replaceAll("[^A-Za-z0-9._-]", "-")).normalize
      val vcs = git(root)
      // A part tried again starts afresh: its old copy and branch go.
      Problems.ignore("an old copy of a part tried again may be gone already")(vcs.invoke(
        "worktree",
        "remove",
        "--force",
        copy.toString
      ))
      if exists(vcs, "refs/heads/" + branch) then vcs.invoke("branch", "-D", branch)
      val head = git(integration).invoke("rev-parse", "HEAD").trim
      vcs.invoke("worktree", "add", "--no-track", "-b", branch, copy.toString, head)
      val work = git(copy)
      val outcome = try
        val fixing = now.part(part.fixes).filter(_ => part.fixes.nonEmpty)
        val conflict = fixing.fold(Vector.empty[String]) { fixed =>
          // The merge of the part is left in progress, with its marks, for the fixer to resolve.
          Problems.ignore("a merge with conflicts ends with an error and leaves them in the copy")(
            work.invoke("merge", "--no-commit", "--no-ff", fixed.branch)
          )
          conflicted(work)
        }
        work.invoke("add", "--all")
        val before = work.invoke("write-tree").trim
        val others = now.parts.filterNot(_.id == part.id).map(one => (one.id, one.subtask.role.title, one.state.title))
        val spec = Specs.read(copy).find(_.name == now.feature)
        val criteria = subtask.criteria.map(one =>
          one -> spec.flatMap(_.requirements.flatMap(_.criteria).find(_.id == one)).fold("")(_.text)
        )
        val changes =
          if subtask.role == Role.Reviewer then
            Try(work.invoke("diff", now.base + "..HEAD")).getOrElse("").take(100_000)
          else ""
        val brief = Brief(now.feature, subtask, criteria, now.facts, decisions(now), others, conflict, copy, changes)
        worker.work(brief, stopped).flatMap { report =>
          if stopped() then Left("stopped" -> report.tokens)
          else
            work.invoke("add", "--all")
            val after = work.invoke("write-tree").trim
            val changed =
              if after == before then Vector.empty
              else
                work.invoke("diff", "--name-only", before, after).linesIterator.map(_.trim).filter(_.nonEmpty).toVector
            val refused = changed.flatMap(Swarm.refused(subtask.role, subtask, _))
            val marked = conflict.filter(file =>
              Try(Files.readString(copy.resolve(file))).toOption.exists(marks.findFirstIn(_).nonEmpty)
            )
            if refused.nonEmpty then
              Left(("Refused, nothing of it is merged: " + refused.mkString("; ")) -> report.tokens)
            else if marked.nonEmpty then Left(("Conflict marks are left in " + marked.mkString(", ")) -> report.tokens)
            else if changed.isEmpty && fixing.isEmpty then
              Right(Finished(report, "", Vector.empty, Vector.empty, ""))
            else
              work.invoke(
                "commit",
                "--no-verify",
                "-m",
                s"${now.branch}: ${subtask.id} (${subtask.role.title}): ${subtask.title}"
              )
              val commit = work.invoke("rev-parse", "HEAD").trim
              merge(now, branch).map(conflict => Finished(report, commit, changed, conflict, branch))
                .left.map(_ -> report.tokens)
        }
      finally
        Problems.ignore("the copy of a part goes when it is done; a left copy is removed on the next try")(
          vcs.invoke("worktree", "remove", "--force", copy.toString)
        )
      // A merged branch is in the integration branch, and so is the branch of a part its fixer merged.
      outcome.foreach(done =>
        if done.commit.nonEmpty && done.conflict.isEmpty then
          (branch +: now.part(part.fixes).filter(_ => part.fixes.nonEmpty).map(_.branch).toVector).foreach(merged =>
            Problems.ignore("deleting a merged branch is tidiness")(vcs.invoke("branch", "-D", merged))
          )
      )
      outcome
    }

  /** Merges a branch into the integration branch. Right: the files of a conflict, empty when it was merged. */
  private def merge(now: Board, branch: String): Either[String, Vector[String]] = merging.synchronized {
    val integration = git(now.copy.get)
    Try(integration.invoke("merge", "--no-ff", "-m", s"${now.branch}: merge $branch", branch)).fold(
      problem =>
        val files = conflicted(integration)
        Problems.ignore("no merge may be in progress when it failed before it began")(integration.invoke(
          "merge",
          "--abort"
        ))
        if files.nonEmpty then Right(files) else Left("The merge failed: " + Problems.text(problem).take(300))
      ,
      _ => Right(Vector.empty)
    )
  }

  /** The decisions of the person: those of the swarm and the answered questions of its local task. */
  private def decisions(board: Board): Vector[Decision] =
    board.decisions ++ task(board).toVector.flatMap(_.decisions.filterNot(_.open).map(one =>
      Decision(one.question, one.answer, one.time)
    ))

  private def task(board: Board): Option[Pipeline.Run] =
    Option.when(board.task.nonEmpty) {
      val tasks = Pipeline.Store(root)
      (tasks.runs ++ tasks.archived).find(_.id == board.task)
    }.flatten

  // ---------------------------------------------------------------- checks, approval, publishing

  /** The checks run again by the person: never beside a run of the same swarm. */
  def recheck(id: String): Either[String, Board] =
    val mine = lock.synchronized {
      if driving(id) then false
      else
        driving += id
        true
    }
    if !mine then Left("The swarm still runs")
    else
      try Right(integrate(id))
      finally
        val told = lock.synchronized {
          driving -= id
          listeners
        }
        board(id).foreach(ended => told.foreach(_(ended)))

  /** The checks and the Passport on the integration copy, inside the scope of the task's checks. */
  private def integrate(id: String): Board =
    val now = board(id).get
    now.copy.fold(update(id)(Swarm.note(_, "no integration copy to check"))) { copy =>
      val revision = git(copy).invoke("rev-parse", "HEAD").trim
      val scope = task(now).flatMap(_.scope).map(_.in(copy)).getOrElse(Recipes.pipelineScope(root).in(copy))
      update(id)(Swarm.note(_, s"runs the checks on ${now.branch} (${RunScope.summary(scope, sandbox)})"))
      val (words, passed) = Option(check).fold(checked(copy, scope, id))(_(copy, scope))
      val (proof, proved) = Option(passport).getOrElse(verified).apply(copy, now.feature).fold(_ -> false, identity)
      update(id)(board =>
        Swarm.note(
          board.copy(check = Some(Check(revision, passed, words, proof, proved))),
          s"checks on ${revision.take(7)}: $words; Passport: $proof"
        )
      )
    }

  private def checked(copy: Path, scope: RunScope.Scope, id: String): (String, Option[Boolean]) =
    approvals.flatMap(Recipes.check(
      root,
      copy,
      _,
      sandbox,
      queue,
      () => lock.synchronized(stopping(id)),
      logs,
      Some(scope)
    )) match
      case Some(Right(result)) => result.words -> Some(result.passed)
      case Some(Left(problem)) => problem -> None
      case None                => Battle.tests(copy, scope = Some(scope -> sandbox))

  private def verified(copy: Path, feature: String): Either[String, (String, Boolean)] =
    val runner = approvals.flatMap(Recipes.passportTests(copy, _, sandbox, logs))
    Passport.verify(Project.scan(copy), feature, tests = runner.orNull).map(found =>
      Passport.summary(found) -> (found.items.nonEmpty && found.items.forall(_.state == Passport.State.Verified))
    )

  private def head(board: Board): String =
    board.copy.fold("")(copy => Try(git(copy).invoke("rev-parse", "HEAD").trim).getOrElse(""))

  /** What stands before the one approval, if anything. */
  def unapprovable(board: Board): Option[String] =
    if running(board.id) then Some("The swarm still runs")
    else if board.approved > 0 then Some("Approved already")
    else if !board.finished then
      Some("Parts are not in: " +
        board.parts.filterNot(one => one.state == State.Done || one.state == State.Dropped).map(_.id).mkString(", "))
    else if board.check.isEmpty then Some("The integration branch is not checked yet")
    else if board.check.exists(_.revision != head(board)) then
      Some("The integration branch changed since its checks: run them again")
    else if !board.check.exists(_.passed.contains(true)) then Some("The checks did not pass: " + board.check.get.words)
    else None

  /** The person's one approval of the whole, with every part listed (`Swarm.approval`). It publishes nothing. */
  def approve(id: String): Either[String, Board] =
    val now = board(id).get
    unapprovable(now).toLeft {
      FlightRecorder.record(root, "swarm", s"$id approved by the person at ${now.revision.take(7)}")
      update(id)(board =>
        Swarm.note(board.copy(approved = clock()), "approved by the person:\n" + Swarm.approval(board))
      )
    }

  /** Publishing, after the approval: the integration branch is pushed to the remote of the project. */
  def publish(id: String): Either[String, Board] =
    val now = board(id).get
    for
      _ <- Either.cond(now.approved > 0, (), "Approve the whole first")
      _ <- Either.cond(!now.published, (), "Published already")
      copy <- now.copy.toRight("No integration copy")
      _ <- Either.cond(head(now) == now.revision, (), "The integration branch changed since the approval")
      vcs = git(copy)
      remote <- Try(vcs.invoke("remote").linesIterator.map(_.trim).filter(_.nonEmpty).toVector).getOrElse(Vector.empty)
        .sortBy(name => if name == "origin" then 0 else 1).headOption.toRight("The project has no remote to push to")
      _ <- Try(vcs.push(remote, now.branch)).toEither.left.map(Problems.text)
    yield
      FlightRecorder.record(root, "swarm", s"$id published ${now.branch} to $remote")
      update(id)(board => Swarm.note(board.copy(published = true), s"published: ${board.branch} pushed to $remote"))

  private def decided(board: Board, question: String, answer: String): Board =
    board.copy(decisions = board.decisions :+ Decision(question, answer, clock()))

  /** The person merged a part with a conflict by hand in the integration copy: it counts as merged once its branch is
    * there.
    */
  def resolved(id: String, part: String): Either[String, Board] =
    val now = board(id).get
    for
      found <- now.part(part).filter(_.state == State.Conflict).toRight(s"$part waits for no merge")
      copy <- now.copy.toRight("No integration copy")
      _ <- Either.cond(
        found.branch.nonEmpty && Try(git(copy).invoke("merge-base", "--is-ancestor", found.branch, "HEAD")).isSuccess,
        (),
        s"${found.branch} is not merged into ${now.branch} yet"
      )
    yield update(id)(board =>
      Swarm.note(
        decided(board, s"Conflict of $part", "merged by the person").copy(parts =
          board.parts.map(one =>
            if one.id == part then one.copy(state = State.Done, words = "merged by the person")
            else if one.fixes == part && one.state != State.Done then
              one.copy(state = State.Dropped, words = "the person merged it")
            else one
          )
        ),
        s"$part merged by the person"
      )
    )

  /** A part is tried again: a failed, stopped or left one waits again; a conflict goes to the fixer again. */
  def retry(id: String, part: String): Either[String, Board] =
    val now = board(id).get
    now.part(part).filter(one => Set(State.Failed, State.Stopped, State.Left, State.Conflict)(one.state))
      .toRight(s"$part cannot be tried again now").flatMap { found =>
        if found.state == State.Conflict && workers(Role.Fixer).isEmpty then
          Left("No fixer can take the conflict: merge it yourself")
        else
          Right(update(id)(board =>
            val fixId = "fix-" + part
            val parts =
              if found.state != State.Conflict then
                board.parts.map(one => if one.id == part then one.copy(state = State.Pending, words = "") else one)
              else
                val fixPart = Part(
                  Subtask(
                    fixId,
                    s"Resolve the conflict of $part",
                    Role.Fixer,
                    found.subtask.criteria,
                    found.changed,
                    Vector.empty
                  ),
                  fixes = part
                )
                if board.part(fixId).isEmpty then board.parts :+ fixPart
                else
                  board.parts.map(one => if one.id == fixId then one.copy(state = State.Pending, words = "") else one)
            Swarm.note(decided(board.copy(parts = parts), s"Try $part again", "yes"), s"$part tried again")
          ))
      }

  /** The person leaves a part out; the approval lists it as dropped. */
  def drop(id: String, part: String): Either[String, Board] =
    val now = board(id).get
    now.part(
      part
    ).filterNot(one => one.state == State.Running || one.state == State.Done).toRight(s"$part cannot be dropped now")
      .map(_ =>
        update(id)(board =>
          Swarm.note(
            decided(board, s"Drop $part", "dropped").copy(parts =
              board.parts.map(one =>
                if one.id == part then one.copy(state = State.Dropped, words = "dropped by the person") else one
              )
            ),
            s"$part dropped by the person"
          )
        )
      )
