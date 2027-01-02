package forge

import com.google.gson.{JsonArray, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** A feature made from an issue, stage after stage as in spec-driven development: explore, propose, apply, archive.
  * Each stage is trusted (the AI goes on by itself) or waits for a person, who approves it, has it done again, or
  * writes remarks that the AI must answer and fix before it may ask again. Merging is never done here by itself.
  *
  * This object is the model and its rules, without the disk of the task or GitHub: `Work` does a stage, `drive` runs
  * the stages until one waits, fails or the run is stopped, and `Store` keeps the runs of a project.
  */
object Pipeline:
  enum Stage:
    case Explore, Propose, Apply, Archive
    def title: String = toString
    def about: String = this match
      case Explore => "reads the issue and the project, writes explore.md"
      case Propose => "writes spec.md and tasks.md"
      case Apply   => "writes the code, the tests and done.md and commits them; Publish opens the pull request"
      case Archive =>
        "puts away the working copy and the journal, and the branch when the remote has its last commit"

    /** Explore, propose and apply wait after their work; archive waits before it, as nothing in it can be redone. */
    def waitsBefore: Boolean = this == Archive

  enum Status:
    case Pending, Running, Waiting, Passed, Failed
    def word: String = toString.toLowerCase

  /** The switches nobody changed: the person reads the proposal, and the pull request before it may be merged. */
  def trustedAtFirst(stage: Stage): Boolean = stage == Stage.Explore || stage == Stage.Archive

  /** How much the person controls a run, chosen for the project and for each task apart from the format of its
    * requirements, which is the same at every level.
    */
  enum Control:
    case Fast, Approved, StepByStep
    def title: String = this match
      case Fast       => "Fast"
      case Approved   => "Approved"
      case StepByStep => "Step by step"
    def about: String = this match
      case Fast       => "a short look at the project, then the code; assumptions are shown, not asked"
      case Approved   => "the requirements and the plan are approved before the code"
      case StepByStep => "every stage is approved before it starts and after its work"

    /** Whether the stage goes on by itself after its work at this level. */
    def trusts(stage: Stage): Boolean = this match
      case Fast       => true
      case Approved   => trustedAtFirst(stage)
      case StepByStep => false

  object Control:
    def named(name: String): Option[Control] = Control.values.find(one => one.toString == name || one.title == name)

  /** The level of control of a project: what a new task takes unless the person chooses another for it. */
  trait Levels:
    def level: Control
    def keep(level: Control): Unit

  object Levels:
    /** Kept in the settings (`Settings.level`), one per project folder. */
    def of(preferences: java.util.prefs.Preferences, root: Path): Levels = new Levels:
      private val setting = Settings.level(root)
      def level: Control = Control.named(setting(preferences)).getOrElse(Control.Approved)
      def keep(level: Control): Unit = setting.update(preferences, level.toString)

    /** Held in memory only, for a view whose choice nobody keeps, and for tests. */
    def held(start: Control = Control.Approved): Levels = new Levels:
      @volatile private var now = start
      def level: Control = now
      def keep(level: Control): Unit = now = level

  /** What each stage does at a level, as the person reads it before the task starts. */
  def plan(level: Control): Vector[(Stage, String)] = Stage.values.toVector.map { stage =>
    val how = level match
      case Control.StepByStep          => "waits for you before it starts and after its work"
      case _ if stage == Stage.Archive =>
        "puts the task away when apply is finished; merging stays yours"
      case Control.Fast if stage == Stage.Apply =>
        "writes and checks the code by itself, then waits for Publish or Finish"
      case Control.Fast                => "goes on by itself; a question becomes an assumption you can change"
      case _ if level.trusts(stage)    => "goes on by itself; an open question makes it wait for your answer"
      case _ if stage == Stage.Propose => "waits until you accept the requirements and the plan"
      case _                           => "waits for your approval after its work"
    stage -> how
  }

  val person = "person"

  /** `from` is `person`, the login of a bot, `tests` or `check <name>`. A remark of a review thread knows the thread,
    * so that the answer goes there too.
    */
  case class Remark(
    id: Int,
    text: String,
    from: String = person,
    answer: String = "",
    fixed: Boolean = false,
    thread: String = "",
    path: String = ""
  ):
    def open: Boolean = answer.isBlank || !fixed

  /** `cleared`: the wait before the stage is behind it: a person approved its start, or it has begun its work. */
  case class Step(
    stage: Stage,
    trusted: Boolean,
    status: Status = Status.Pending,
    words: String = "",
    files: Vector[String] = Vector.empty,
    remarks: Vector[Remark] = Vector.empty,
    attempts: Int = 0,
    cleared: Boolean = false
  ):
    def open: Vector[Remark] = remarks.filter(_.open)

  case class Entry(time: Long, stage: String, text: String)

  /** A question the AI of a local task asked at `stage`, with the options it offered, and the person's answer: a
    * decision once answered, at `time`. An open question makes its stage wait.
    */
  case class Decision(
    id: Int,
    question: String,
    stage: Stage,
    options: Vector[String] = Vector.empty,
    answer: String = "",
    time: Long = 0,
    kind: String = "",
    effects: Vector[String] = Vector.empty,
    default: String = "",
    assumed: Boolean = false
  ):
    def open: Boolean = answer.isBlank

    /** What the option would change, as the AI said it; empty when it did not. */
    def effect(option: String): String = effects.lift(options.indexOf(option)).getOrElse("")

  /** A question as the AI asks it: its kind, its options with what each would change, and its default. */
  case class Asked(
    question: String,
    kind: String,
    options: Vector[String] = Vector.empty,
    effects: Vector[String] = Vector.empty,
    default: String = ""
  )

  /** The kinds of question whose answer changes the result: the AI asks about nothing else. */
  val kinds: Vector[String] = Vector("behaviour", "compatibility", "data access", "cost")

  /** `repo` is owner/name on GitHub, empty when the project has none; `base` is the branch the pull request goes into.
    * `seen` are the review comments already taken as remarks. `publish`: the person allowed the push and the pull
    * request for this branch. `draft`: the local commit of apply whose checks passed and that waits for Publish.
    * `recheck`: the person asked apply to run the checks on the working copy as it is, without a new answer of the AI.
    * `local`: made from a message of the person, not from an issue (see `local`); `decisions` are its questions and
    * answers, `chat` the dialog about the run.
    */
  case class Run(
    id: String,
    issue: Issue,
    repo: String,
    branch: String,
    base: String = "",
    copy: Option[Path] = None,
    pull: Int = 0,
    pullUrl: String = "",
    steps: Vector[Step] = Stage.values.toVector.map(stage => Step(stage, trustedAtFirst(stage))),
    journal: Vector[Entry] = Vector.empty,
    seen: Set[String] = Set.empty,
    allowTests: Boolean = false,
    reviewMinutes: Int = 10,
    archived: Boolean = false,
    created: Long = 0,
    publish: Boolean = false,
    draft: String = "",
    recheck: Boolean = false,
    local: Boolean = false,
    decisions: Vector[Decision] = Vector.empty,
    chat: Vector[ChatTurn] = Vector.empty,
    control: Control = Control.Approved
  ):
    def step(stage: Stage): Step = steps.find(_.stage == stage).get
    def questions: Vector[Decision] = decisions.filter(_.open)

    /** The one question the person answers now; the other open ones wait after it. */
    def question: Option[Decision] = questions.headOption
    def assumptions: Vector[Decision] = decisions.filter(_.assumed)

    /** The stage that waits for the person before it starts: its work has not begun. */
    def waitsToStart: Option[Step] = waiting.filter(step => startsAfterApproval(this, step.stage) && !step.cleared)

    /** The first stage that has not passed. */
    def current: Option[Step] = steps.find(_.status != Status.Passed)
    def waiting: Option[Step] = current.filter(_.status == Status.Waiting)
    def folder: String = "specs/" + branch
    def title: String = if local then issue.title else s"#${issue.number} ${issue.title}"

    /** How the Flight Recorder names it: the issue's number, or the branch of a local task. */
    def short: String = if local then branch else "#" + issue.number

  private val mostJournal = 500

  /** The words of an error as a person reads them. */
  def said(problem: Throwable): String = Problems.text(problem).stripPrefix("requirement failed: ")

  def note(run: Run, stage: Stage, text: String, now: Long = System.currentTimeMillis()): Run =
    run.copy(journal = (run.journal :+ Entry(now, stage.title, text)).takeRight(mostJournal))

  /** A branch name of Git made of the issue: `issue-12`. */
  def branchFor(issue: Issue): String = "issue-" + issue.number

  /** The dialog of the run gets a message, when it has words; the oldest go beyond `ChatHistory.most`. */
  def talk(run: Run, role: ChatTurn.Role, text: String): Run =
    val said = text.trim
    if said.isEmpty then run else run.copy(chat = (run.chat :+ ChatTurn(role, said)).takeRight(ChatHistory.most))

  /** A branch of a local task: `task-`, the Latin words of its title, and four letters of the time, so that two tasks
    * with one title get two branches.
    */
  def taskBranch(title: String, now: Long): String =
    val words = title.toLowerCase.replaceAll("[^a-z0-9]+", "-").stripPrefix("-").take(40).stripSuffix("-")
    "task-" + (if words.isEmpty then "" else words + "-") + java.lang.Long.toString(now, 36).takeRight(4)

  /** A local task: a run made from what the person wrote, without an issue or GitHub. The first line is its title, the
    * whole message its request and the first message of its dialog. Publish pushes its branch; no pull request is
    * opened, as there is no issue it closes.
    */
  def local(
    message: String,
    branch: String = "",
    now: Long = System.currentTimeMillis(),
    level: Control = Control.Approved
  ): Run =
    val text = message.trim
    require(text.nonEmpty, "Write what the task should do first")
    val title = Foreign.plain(text.linesIterator.map(_.trim).find(_.nonEmpty).get).take(100)
    val name = if branch.isBlank then taskBranch(title, now) else branch.trim
    requireBranch(name)
    val run = Run(
      "task-" + java.lang.Long.toString(now, 36),
      Issue(0, title, text, person, ""),
      "",
      name,
      created = now,
      local = true
    )
    talk(
      note(leveled(run, level), Stage.Explore, s"created from a message of the person, level ${level.title}", now),
      ChatTurn.Role.Person,
      text
    )

  /** A new run at a level: its control and the trust of its stages. */
  private def leveled(run: Run, level: Control): Run =
    run.copy(control = level, steps = run.steps.map(step => step.copy(trusted = level.trusts(step.stage))))

  private def requireBranch(name: String): Unit =
    require(
      name.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}") && !name.contains("..") && !name.endsWith(".lock"),
      "Not a name for a branch: " + name
    )

  def create(
    issue: Issue,
    repo: String,
    branch: String = "",
    base: String = "",
    now: Long = System.currentTimeMillis(),
    level: Control = Control.Approved
  ): Run =
    val name = if branch.isBlank then branchFor(issue) else branch.trim
    requireBranch(name)
    note(
      leveled(
        Run(s"${issue.number}-${java.lang.Long.toString(now, 36)}", issue, repo, name, base, created = now),
        level
      ),
      Stage.Explore,
      "created for " + issue.url + (if level == Control.Approved then "" else ", level " + level.title),
      now
    )

  private def change(run: Run, stage: Stage)(edit: Step => Step): Run =
    run.copy(steps = run.steps.map(step => if step.stage == stage then edit(step) else step))

  def trust(run: Run, stage: Stage, trusted: Boolean): Run = change(run, stage)(_.copy(trusted = trusted))

  /** Whether the stage waits for the person before it starts: archive always, every stage step by step. */
  def startsAfterApproval(run: Run, stage: Stage): Boolean = stage.waitsBefore || run.control == Control.StepByStep

  /** The level of control of a run: the stages that have not passed trust the AI as the level says. A stage that waits
    * to start at a level with no such wait may start.
    */
  def control(run: Run, level: Control): Run =
    if run.control == level && run.steps.forall(step =>
        step.status == Status.Passed || step.trusted == level.trusts(
          step.stage
        )
      )
    then run
    else
      val set = run.copy(
        control = level,
        steps = run.steps.map(step =>
          if step.status == Status.Passed then step
          else
            val before = step.status == Status.Waiting && !step.cleared && startsAfterApproval(run, step.stage) &&
              !step.stage.waitsBefore && level != Control.StepByStep
            step.copy(trusted = level.trusts(step.stage), status = if before then Status.Pending else step.status)
        )
      )
      if run.control == level then set
      else note(set, run.current.fold(Stage.Archive)(_.stage), "level of control: " + level.title.toLowerCase)

  /** What a stage did. `problem` makes it fail; otherwise a remark still open makes it fail too, because the AI may not
    * ask for approval while one is. A trusted stage passes, an untrusted one waits; `waits` makes a trusted one wait.
    */
  def finished(
    run: Run,
    stage: Stage,
    problem: Option[String],
    words: String,
    files: Vector[String],
    waits: Boolean = false
  ): Run =
    val open = run.step(stage).open
    val asking = run.questions.exists(_.stage == stage)
    val (status, said) = problem match
      case Some(why)             => Status.Failed -> why
      case None if open.nonEmpty =>
        Status.Failed -> ("not answered and fixed: " + open.map(one => "remark " + one.id).mkString(", "))
      case None if !waits && !asking && (stage.waitsBefore || run.step(stage).trusted) => Status.Passed -> words
      case None                                                                        => Status.Waiting -> words
    val done = change(run, stage)(_.copy(status = status, words = said, files = files))
    // What the AI said is its message in the dialog; a failure and the words of archive are aivrelon's.
    val told =
      if status == Status.Failed then talk(done, ChatTurn.Role.Aivrelon, s"${stage.title} failed: $said")
      else if stage == Stage.Archive then talk(done, ChatTurn.Role.Aivrelon, s"${stage.title}: $said")
      else talk(done, ChatTurn.Role.Agent, if said.isBlank then "" else s"${stage.title}: $said")
    note(
      told.copy(archived = told.archived || stage == Stage.Archive && status == Status.Passed),
      stage,
      status.word +
        ": " + said
    )

  /** Answers of the AI to remarks, by their numbers. */
  def answered(run: Run, stage: Stage, answers: Map[Int, (String, Boolean)]): Run =
    change(run, stage)(step =>
      step.copy(remarks =
        step.remarks.map(one =>
          answers.get(one.id).fold(one)((said, fixed) => one.copy(answer = said.trim, fixed = fixed))
        )
      )
    )

  /** The files a stage wrote so far, kept before the stage ends: after a stop or a crash they are still the task's. */
  def wrote(run: Run, stage: Stage, files: Vector[String]): Run = change(run, stage)(_.copy(files = files))

  /** New remarks of a stage, numbered after the ones it has. */
  def added(run: Run, stage: Stage, remarks: Vector[Remark]): Run =
    change(run, stage) { step =>
      val first = step.remarks.map(_.id).maxOption.getOrElse(0) + 1
      step.copy(remarks = step.remarks ++ remarks.zipWithIndex.map((one, at) => one.copy(id = first + at)))
    }

  /** Most questions the AI may ask in one answer: the person answers one decision at a time, not a questionnaire. */
  val mostQuestions = 3

  /** Questions the AI asked at a stage, numbered after the ones the run has. A question it asked before and is still
    * open is not asked twice; one whose kind is not in `kinds` is not asked at all, and the journal says so. The
    * default is one of the options, the first when the AI named none. At the Fast level a question is not asked: its
    * default is taken as an assumption that the person may change later. Each goes into the dialog.
    */
  def ask(run: Run, stage: Stage, questions: Vector[Asked], now: Long = System.currentTimeMillis()): Run =
    val first = run.decisions.map(_.id).maxOption.getOrElse(0) + 1
    val known = run.questions.map(_.question).toSet
    val cleaned = questions.map { one =>
      val pairs = one.options.zipAll(one.effects, "", "")
        .map((option, effect) => Foreign.plain(option).trim.take(200) -> Foreign.plain(effect).trim.take(300))
        .filter(_._1.nonEmpty).distinctBy(_._1).take(6)
      val default = Foreign.plain(one.default).trim
      Asked(
        Foreign.plain(one.question).trim.take(500),
        one.kind.trim.toLowerCase,
        pairs.map(_._1),
        pairs.map(_._2),
        pairs.map(_._1).find(_ == default).orElse(pairs.headOption.map(_._1)).getOrElse("")
      )
    }.filter(one => one.question.nonEmpty && !known(one.question)).distinctBy(_.question)
    val (kept, dropped) = cleaned.partition(one => kinds.contains(one.kind))
    val fast = run.control == Control.Fast
    val fresh = kept.take(mostQuestions).zipWithIndex.map { (one, at) =>
      val decision = Decision(
        first + at,
        one.question,
        stage,
        one.options,
        kind = one.kind,
        effects = one.effects,
        default = one.default
      )
      if fast then decision.copy(answer = assumption(decision), time = now, assumed = true) else decision
    }
    val told = dropped.foldLeft(run)((was, one) =>
      note(was, stage, s"question not asked, it is not about ${kinds.mkString(", ")}: ${one.question.take(200)}", now)
    )
    if fresh.isEmpty then told
    else
      val more = fresh.foldLeft(told.copy(decisions = told.decisions ++ fresh))((was, one) =>
        talk(
          was,
          ChatTurn.Role.Agent,
          if one.assumed then s"Assumed for question ${one.id} (${one.kind}): ${one.question}\nAssumed: ${one.answer}"
          else
            s"Question ${one.id} (${one.kind}): ${one.question}" +
              (if one.options.isEmpty then ""
               else
                 one.options.map(option =>
                   option + Option(one.effect(option)).filter(_.nonEmpty).fold("")(" — " + _) +
                     (if option == one.default then " (default)" else "")
                 ).mkString("\nOptions: ", " · ", ""))
        )
      )
      note(more, stage, if fast then s"${fresh.size} assumptions" else s"${fresh.size} questions for the person", now)

  /** What the Fast level takes for an answer: the default, or the AI's own judgement when it gave no options. */
  def assumption(question: Decision): String =
    if question.default.nonEmpty then question.default else "No default given: the AI decides"

  /** The person's answer to a question: a decision, kept with its time. An answer may be changed later; the journal
    * keeps the old one. When the last open question of a trusted explore or propose that waited only for answers is
    * answered, that stage passes, so the run can go on.
    */
  def decide(run: Run, id: Int, answer: String, now: Long = System.currentTimeMillis()): Run =
    require(!run.archived, "The run is archived")
    val one = run.decisions.find(_.id == id).getOrElse(throw IllegalArgumentException(s"There is no question $id"))
    val said = answer.trim
    require(said.nonEmpty, "Write the answer first")
    // One open question at a time: the others wait their turn. A decision or an assumption may change at any time.
    run.question.filter(first => one.open && first.id != id).foreach(first =>
      throw IllegalArgumentException(s"Answer question ${first.id} first: the others wait after it")
    )
    val changed = run.decisions.map(d => if d.id == id then d.copy(answer = said, time = now, assumed = false) else d)
    val decided = talk(
      note(
        run.copy(decisions = changed),
        one.stage,
        if one.open then s"question $id answered"
        else if one.assumed then s"assumption $id changed, it was: ${one.answer.take(200)}"
        else s"decision $id changed, it was: ${one.answer.take(200)}",
        now
      ),
      ChatTurn.Role.Person,
      s"Answer to question $id (${one.question.take(200)}): $said"
    )
    val step = decided.step(one.stage)
    val ready = decided.current.exists(_.stage == one.stage) && step.status == Status.Waiting && step.trusted &&
      Set(Stage.Explore, Stage.Propose)(one.stage) && step.open.isEmpty &&
      !decided.questions.exists(_.stage == one.stage)
    if !one.open then again(decided, one)
    else if ready then
      note(change(decided, one.stage)(_.copy(status = Status.Passed)), one.stage, "passed: every question is answered")
    else decided

  /** A decision or an assumption that later stages already went by has changed: their work follows the old answer, so
    * they are done again, and the checked draft is dropped so that nothing of the old answer is published. Archive is
    * left as it is: it comes after them anyway.
    */
  private def again(run: Run, changed: Decision): Run =
    val later = run.steps.filter(step =>
      step.stage.ordinal > changed.stage.ordinal && step.stage != Stage.Archive &&
        (step.status != Status.Pending || step.attempts > 0)
    )
    if later.isEmpty then run
    else
      val names = later.map(_.stage.title.toLowerCase).mkString(" and ")
      val reset = later.foldLeft(run.copy(draft = "", recheck = false))((was, step) =>
        change(was, step.stage)(_.copy(
          status = Status.Pending,
          words = s"to be done again: decision ${changed.id} changed",
          cleared = false
        ))
      )
      note(
        talk(reset, ChatTurn.Role.Aivrelon, s"Decision ${changed.id} changed, so $names will be done again."),
        changed.stage,
        s"decision ${changed.id} changed: $names to be done again"
      )

  /** A message of the person about the run: it goes into the dialog, which the next question to the AI carries. */
  def message(run: Run, text: String): Run =
    require(text.trim.nonEmpty, "Write the message first")
    val stage = run.current.fold(Stage.Archive)(_.stage)
    note(talk(run, ChatTurn.Role.Person, text), stage, "a message of the person")

  private def asked(run: Run, stage: Stage, allowed: Set[Status], what: String): Step =
    val step = run.step(stage)
    require(!run.archived, "The run is archived")
    require(run.current.exists(_.stage == stage), s"${stage.title} is not the stage the run stands at")
    require(allowed(step.status), s"${stage.title} is ${step.status.word}: it cannot be $what now")
    step

  def approve(run: Run, stage: Stage): Run =
    val step = asked(run, stage, Set(Status.Waiting), "approved")
    require(step.open.isEmpty, "A remark is still open")
    require(!run.questions.exists(_.stage == stage), "A question is still open: answer it first")
    if run.waitsToStart.exists(_.stage == stage) && !stage.waitsBefore then
      note(
        talk(
          change(run, stage)(_.copy(status = Status.Pending, cleared = true, words = "")),
          ChatTurn.Role.Person,
          s"Start ${stage.title.toLowerCase}."
        ),
        stage,
        "approved to start"
      )
    else if stage.waitsBefore then
      note(
        talk(
          change(run, stage)(_.copy(status = Status.Pending, cleared = true)),
          ChatTurn.Role.Person,
          s"Approved ${
              stage.title.toLowerCase
            }."
        ),
        stage,
        "approved"
      )
    else
      val finishing = unpublished(run) && stage == Stage.Apply
      note(
        talk(
          change(run, stage)(_.copy(status = Status.Passed)),
          ChatTurn.Role.Person,
          if finishing then "Finished without publishing." else s"Approved ${stage.title.toLowerCase}."
        ),
        stage,
        if finishing then s"approved without publishing ${run.draft.take(7)}"
        else "approved"
      )

  /** Apply waits with a checked local commit that nobody asked to push: approving it ends the run without Publish. */
  def unpublished(run: Run): Boolean =
    run.draft.nonEmpty && !run.publish && run.waiting.exists(_.stage == Stage.Apply)

  /** The person starts publishing: apply pushes the draft it committed and whose checks passed, opens the pull request,
    * and pushes its later rounds too. What is pushed must be that very draft.
    */
  def publish(run: Run): Run =
    val step = asked(run, Stage.Apply, Set(Status.Waiting), "published")
    require(run.draft.nonEmpty, "There is no checked draft to publish: allow tests and run apply again")
    require(step.open.isEmpty, "A remark is still open")
    note(
      talk(
        change(run.copy(publish = true), Stage.Apply)(_.copy(status = Status.Pending)),
        ChatTurn.Role.Person,
        s"Publish ${run.draft.take(7)}."
      ),
      Stage.Apply,
      s"a person approved publishing ${run.draft.take(7)}"
    )

  /** Run checks: apply checks the working copy as it is and commits the task's files, without asking the AI. It is for
    * a draft whose checks never ran, or a working copy the person fixed by hand. A failure ends there: a new answer is
    * Redo's work, or remarks'.
    */
  def check(run: Run): Run =
    val step = asked(run, Stage.Apply, Set(Status.Failed), "checked")
    require(run.copy.nonEmpty && step.files.nonEmpty, "There is no work of apply to check: run apply first")
    require(run.allowTests, "Allow tests first: the checks run the code of the task")
    require(step.open.isEmpty, "A remark is still open: apply must answer it, so redo apply")
    note(
      talk(
        change(run.copy(recheck = true), Stage.Apply)(_.copy(status = Status.Pending, words = "")),
        ChatTurn.Role.Person,
        "Run the checks on the working copy as it is."
      ),
      Stage.Apply,
      "a person asked to run the checks without a new answer"
    )

  /** The stage starts again from its beginning; its remarks are dropped. */
  def redo(run: Run, stage: Stage): Run =
    require(!run.waitsToStart.exists(_.stage == stage), s"${stage.title} has not started: approve it to start")
    // Archive is tried again only when it failed, for example over a file left in the working copy.
    asked(
      run,
      stage,
      if stage.waitsBefore then Set(Status.Failed) else Set(Status.Waiting, Status.Failed),
      "done again"
    )
    // New work for apply makes the approved draft old: it must be checked and approved again. Its open questions go:
    // the stage asks again what it still needs.
    val fresh = (if stage == Stage.Apply then run.copy(draft = "", recheck = false) else run)
      .copy(decisions = run.decisions.filterNot(one => one.open && one.stage == stage))
    note(
      change(talk(fresh, ChatTurn.Role.Person, s"Do ${stage.title.toLowerCase} again."), stage)(step =>
        step.copy(
          status = Status.Pending,
          words = "",
          remarks = Vector.empty,
          attempts = step.attempts + 1,
          // Asking for it again is the approval to start it.
          cleared = step.cleared || startsAfterApproval(run, stage)
        )
      ),
      stage,
      "to be done again"
    )

  /** Remarks of the person: the stage works again and must answer each of them. */
  def remark(run: Run, stage: Stage, texts: Vector[String]): Run =
    require(!stage.waitsBefore, "Archive takes no remarks")
    require(!run.waitsToStart.exists(_.stage == stage), s"${stage.title} has not started: approve it to start")
    asked(run, stage, Set(Status.Waiting, Status.Failed), "given remarks")
    val written = texts.map(_.trim).filter(_.nonEmpty)
    require(written.nonEmpty, "Write a remark first")
    // Remarks ask for new work: the draft that waited for Publish is not what will be published any more.
    val more = written.foldLeft(
      added(
        if stage == Stage.Apply then run.copy(draft = "", recheck = false) else run,
        stage,
        written.map(text => Remark(0, text))
      )
    )((was, text) => talk(was, ChatTurn.Role.Person, s"Remark on ${stage.title.toLowerCase}: $text"))
    note(
      change(more, stage)(step => step.copy(status = Status.Pending, attempts = step.attempts + 1)),
      stage,
      s"${written.size} remarks of a person"
    )

  /** Remarks a bot left on the pull request. Apply works again for them, unless the run is archived or archive is under
    * way. Comments already taken are not taken twice.
    */
  def review(run: Run, found: Vector[(String, Remark)]): Run =
    val fresh = found.filterNot((key, _) => run.seen(key)).distinctBy(_._1)
    val apply = run.step(Stage.Apply)
    val archive = run.step(Stage.Archive)
    if fresh.isEmpty || run.archived || archive.status == Status.Running || apply.status == Status.Running ||
      apply.status == Status.Pending && apply.attempts == 0
    then run
    else
      val more = added(run.copy(seen = run.seen ++ fresh.map(_._1)), Stage.Apply, fresh.map(_._2))
      note(
        change(change(more, Stage.Apply)(_.copy(status = Status.Pending)), Stage.Archive)(
          _.copy(status = Status.Pending, cleared = false)
        ),
        Stage.Apply,
        s"${fresh.size} review remarks: " + fresh.map(_._2.from).distinct.mkString(", ")
      )

  /** Why the pull request must not be merged; None when nothing speaks against it. Merging stays the person's. */
  def mergeBlocker(run: Run, pull: Option[PullRequest], checks: Vector[Check]): Option[String] =
    val apply = run.step(Stage.Apply)
    val open = run.steps.flatMap(step => step.open.map(one => s"${step.stage.title} remark ${one.id}"))
    pull match
      case None                     => Some("There is no pull request yet")
      case Some(_) if open.nonEmpty => Some("Remarks are open: " + open.mkString(", "))
      case Some(_) if !Set(Status.Waiting, Status.Passed)(apply.status) =>
        Some("Apply has not finished: it is " + apply.status.word)
      case Some(found) => Check.blocker(found, checks)

  /** What a stage sees while it works: the run as it is now, words of what it does, and changes it keeps at once (the
    * working copy, the pull request, answers), so that they are saved also when the stage fails or the program ends.
    */
  trait Progress:
    def now: Run
    def say(text: String): Unit
    def keep(edit: Run => Run): Unit

  /** Does one stage. */
  trait Work:
    def perform(stage: Stage, progress: Progress): Outcome

  /** `waits`: the stage waits for the person even when it is trusted. */
  case class Outcome(
    problem: Option[String],
    words: String,
    files: Vector[String] = Vector.empty,
    waits: Boolean = false
  )

  /** Runs stages one after another until one waits or fails, all passed or `stopped` says so. Every change is given to
    * `save` at once, so a window sees it and nothing is lost when the program ends. `steer` puts in what the person
    * changed meanwhile (a switch, Allow tests), so that the next step goes by it.
    */
  def drive(
    start: Run,
    work: Work,
    save: Run => Unit,
    stopped: () => Boolean = () => false,
    steer: Run => Run = identity
  ): Run =
    require(driven.add(start.id), "This run is already under way")
    try going(steer(start), work, save, stopped, steer)
    finally
      driven.remove(start.id)
      ()

  /** Runs that a `drive` works on now: two at once would do one stage twice. */
  private val driven = java.util.concurrent.ConcurrentHashMap.newKeySet[String]()
  def underWay(run: Run): Boolean = driven.contains(run.id)

  /** What the person changed while a stage works (a switch, Allow tests, the level), shared by every view of the
    * project: the stage that works takes it at its next step, whichever view started the stage. Each change is named
    * (`what`): a newer one of the same name replaces the older, which is never applied again.
    */
  private val wishes = java.util.concurrent.ConcurrentHashMap[String, Vector[(String, Run => Run)]]()
  private def wishKey(root: Path, run: Run) = root.toAbsolutePath.normalize.toString + "\u0000" + run.id
  def wish(root: Path, run: Run, what: String, edit: Run => Run): Unit =
    wishes.merge(wishKey(root, run), Vector(what -> edit), (before, after) => before.filterNot(_._1 == what) ++ after)
    ()
  def wished(root: Path)(run: Run): Run =
    Option(wishes.get(wishKey(root, run))).fold(run)(_.foldLeft(run)((was, one) => one._2(was)))

  private def going(start: Run, work: Work, save: Run => Unit, stopped: () => Boolean, steer: Run => Run): Run =
    var run = start
    def put(next: Run): Unit = synchronized { run = steer(next); save(run) }
    var going = true
    while going && !stopped() do
      run.current match
        case Some(step) if !run.archived && Set(Status.Pending, Status.Running)(step.status) =>
          val stage = step.stage
          // Archive waits when it is not trusted; step by step, every stage waits before it starts.
          if !step.cleared &&
            (stage.waitsBefore && !step.trusted || !stage.waitsBefore && startsAfterApproval(run, stage))
          then
            val words = if stage.waitsBefore then "waits for approval" else "waits for your approval to start"
            put(note(change(run, stage)(_.copy(status = Status.Waiting, words = words)), stage, words))
            going = false
          else
            // Begun: a wait before the stage is behind it, whatever level comes later.
            put(note(change(run, stage)(_.copy(status = Status.Running, words = "", cleared = true)), stage, "started"))
            val progress = new Progress:
              def now: Run = synchronized(run)
              def say(text: String): Unit = synchronized(put(note(run, stage, text)))
              def keep(edit: Run => Run): Unit = synchronized(put(edit(run)))
            val outcome = Try(work.perform(stage, progress)).fold(
              problem => Outcome(Some(said(problem)), ""),
              identity
            )
            put(finished(run, stage, outcome.problem, outcome.words, outcome.files, outcome.waits))
        case _ => going = false
    run

  /** The runs of a project in `.aivrelon/pipelines`, archived ones in its `archive` folder. A change of a stage is also
    * written into the Flight Recorder, by name and state only.
    */
  final class Store(val root: Path):
    private val folder = root.resolve(".aivrelon").resolve("pipelines")
    private val kept = folder.resolve("archive")
    private var told = Map.empty[String, Vector[Status]]

    def save(run: Run): Unit = synchronized {
      val own = root.resolve(".aivrelon")
      if !Files.exists(own.resolve(".gitignore"), LinkOption.NOFOLLOW_LINKS) then
        OwnFiles.write(root, ".aivrelon/.gitignore", "*\n")
      val name = run.id + ".json"
      val where = if run.archived then ".aivrelon/pipelines/archive/" else ".aivrelon/pipelines/"
      OwnFiles.write(root, where + name, Store.json(run).toString).left.foreach(problem =>
        throw IllegalStateException(problem)
      )
      if run.archived then Files.deleteIfExists(folder.resolve(name))
      val before = told.getOrElse(run.id, read(run.id).map(_.steps.map(_.status)).getOrElse(Vector.empty))
      run.steps.zipWithIndex.foreach((step, at) =>
        if before.lift(at).forall(_ != step.status) then
          FlightRecorder.record(
            root,
            "pipeline",
            s"${run.short} ${step.stage.title.toLowerCase}: " +
              step.status.word
          )
      )
      told += run.id -> run.steps.map(_.status)
    }

    private def all(in: Path): Vector[Run] =
      if !Files.isDirectory(in, LinkOption.NOFOLLOW_LINKS) then Vector.empty
      else
        scala.util.Using.resource(Files.list(in))(_.iterator.asScala.toVector)
          .filter(file =>
            file.getFileName.toString.endsWith(".json") && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
          )
          .flatMap(file => Try(Store.read(Files.readString(file, UTF_8))).toOption)
          .sortBy(-_.created)

    def runs: Vector[Run] = synchronized(all(folder))
    def archived: Vector[Run] = synchronized(all(kept))

    private def read(id: String): Option[Run] = (runs ++ archived).find(_.id == id)

    /** The run as saved now, active or archived: one file, read to see whether another view changed it. */
    def find(id: String): Option[Run] = synchronized {
      Vector(folder, kept).map(_.resolve(id + ".json"))
        .find(file => Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
        .flatMap(file => Try(Store.read(Files.readString(file, UTF_8))).toOption)
    }

    /** True when the saved run went on past `shown`: another view (the AI screen, the pipeline window) decided or ran
      * it meanwhile, so a decision on `shown` would put an older state back. A save of this view that has not landed
      * yet leaves the file behind `shown`, not past it.
      */
    def moved(shown: Run): Boolean =
      find(shown.id).exists(_.journal.lastOption.exists(last => !shown.journal.contains(last)))

  object Store:
    def json(run: Run): JsonObject =
      def array[A](items: Vector[A])(one: A => JsonObject): JsonArray =
        val list = JsonArray()
        items.foreach(item => list.add(one(item)))
        list
      def comment(one: ReviewComment) =
        val o = JsonObject()
        o.addProperty("author", one.author)
        o.addProperty("body", one.body)
        o.addProperty("at", one.at)
        o
      val issue = JsonObject()
      issue.addProperty("number", run.issue.number)
      issue.addProperty("title", run.issue.title)
      issue.addProperty("body", run.issue.body)
      issue.addProperty("author", run.issue.author)
      issue.addProperty("url", run.issue.url)
      issue.add("comments", array(run.issue.comments)(comment))
      val o = JsonObject()
      o.addProperty("id", run.id)
      o.add("issue", issue)
      o.addProperty("repo", run.repo)
      o.addProperty("branch", run.branch)
      o.addProperty("base", run.base)
      run.copy.foreach(path => o.addProperty("copy", path.toString))
      o.addProperty("pull", run.pull)
      o.addProperty("pullUrl", run.pullUrl)
      o.add(
        "steps",
        array(run.steps) { step =>
          val s = JsonObject()
          s.addProperty("stage", step.stage.toString)
          s.addProperty("trusted", step.trusted)
          s.addProperty("status", step.status.toString)
          s.addProperty("words", step.words)
          val files = JsonArray()
          step.files.foreach(files.add)
          s.add("files", files)
          s.add(
            "remarks",
            array(step.remarks) { one =>
              val r = JsonObject()
              r.addProperty("id", one.id)
              r.addProperty("text", one.text)
              r.addProperty("from", one.from)
              r.addProperty("answer", one.answer)
              r.addProperty("fixed", one.fixed)
              r.addProperty("thread", one.thread)
              r.addProperty("path", one.path)
              r
            }
          )
          s.addProperty("attempts", step.attempts)
          s.addProperty("cleared", step.cleared)
          s
        }
      )
      o.add(
        "journal",
        array(run.journal) { one =>
          val e = JsonObject()
          e.addProperty("time", one.time)
          e.addProperty("stage", one.stage)
          e.addProperty("text", one.text)
          e
        }
      )
      val seen = JsonArray()
      run.seen.toVector.sorted.foreach(seen.add)
      o.add("seen", seen)
      o.addProperty("allowTests", run.allowTests)
      o.addProperty("reviewMinutes", run.reviewMinutes)
      o.addProperty("archived", run.archived)
      o.addProperty("created", run.created)
      o.addProperty("publish", run.publish)
      o.addProperty("draft", run.draft)
      o.addProperty("recheck", run.recheck)
      o.addProperty("local", run.local)
      o.add(
        "decisions",
        array(run.decisions) { one =>
          val d = JsonObject()
          d.addProperty("id", one.id)
          d.addProperty("question", one.question)
          d.addProperty("stage", one.stage.toString)
          val options = JsonArray()
          one.options.foreach(options.add)
          d.add("options", options)
          d.addProperty("answer", one.answer)
          d.addProperty("time", one.time)
          d.addProperty("kind", one.kind)
          val effects = JsonArray()
          one.effects.foreach(effects.add)
          d.add("effects", effects)
          d.addProperty("default", one.default)
          d.addProperty("assumed", one.assumed)
          d
        }
      )
      o.addProperty("control", run.control.toString)
      o.add(
        "chat",
        array(run.chat) { turn =>
          val t = JsonObject()
          t.addProperty("role", turn.role.productPrefix)
          t.addProperty("text", turn.text)
          t
        }
      )
      o

    def read(text: String): Run =
      val o = JsonParser.parseString(text).getAsJsonObject
      def str(of: JsonObject, key: String) =
        Option(of.get(key)).filterNot(_.isJsonNull).map(_.getAsString).getOrElse("")
      def num(of: JsonObject, key: String) = Option(of.get(key)).filterNot(_.isJsonNull).map(_.getAsLong).getOrElse(0L)
      def yes(of: JsonObject, key: String) = Option(of.get(key)).filterNot(_.isJsonNull).exists(_.getAsBoolean)
      def objects(of: JsonObject, key: String) =
        Option(of.getAsJsonArray(key)).toVector.flatMap(_.asScala.toVector).map(_.getAsJsonObject)
      val i = o.getAsJsonObject("issue")
      val issue = Issue(
        num(i, "number").toInt,
        str(i, "title"),
        str(i, "body"),
        str(i, "author"),
        str(i, "url"),
        objects(i, "comments").map(c => ReviewComment(str(c, "author"), str(c, "body"), str(c, "at")))
      )
      val steps = objects(o, "steps").map { s =>
        val stage = Stage.valueOf(str(s, "stage"))
        Step(
          stage,
          yes(s, "trusted"),
          // A stage that ran when the program ended is done again from its start.
          Status.valueOf(str(s, "status")) match
            case Status.Running => Status.Pending
            case other          => other,
          str(s, "words"),
          Option(s.getAsJsonArray("files")).toVector.flatMap(_.asScala.toVector).map(_.getAsString),
          objects(s, "remarks").map(r =>
            Remark(
              num(r, "id").toInt,
              str(r, "text"),
              str(r, "from"),
              str(r, "answer"),
              yes(r, "fixed"),
              str(r, "thread"),
              str(r, "path")
            )
          ),
          num(s, "attempts").toInt,
          yes(s, "cleared")
        )
      }
      require(steps.map(_.stage) == Stage.values.toVector, "The stages of the run are not the known ones")
      Run(
        str(o, "id"),
        issue,
        str(o, "repo"),
        str(o, "branch"),
        str(o, "base"),
        Option(str(o, "copy")).filter(_.nonEmpty).map(Path.of(_)),
        num(o, "pull").toInt,
        str(o, "pullUrl"),
        steps,
        objects(o, "journal").map(e => Entry(num(e, "time"), str(e, "stage"), str(e, "text"))),
        Option(o.getAsJsonArray("seen")).toVector.flatMap(_.asScala.toVector).map(_.getAsString).toSet,
        yes(o, "allowTests"),
        num(o, "reviewMinutes").toInt,
        yes(o, "archived"),
        num(o, "created"),
        // A run saved before Publish existed and that has a pull request was published already.
        yes(o, "publish") || !o.has("publish") && num(o, "pull") > 0,
        str(o, "draft"),
        yes(o, "recheck"),
        yes(o, "local"),
        // Runs saved before local tasks have neither: an issue run without decisions or dialog.
        objects(o, "decisions").flatMap(d =>
          Try(
            Decision(
              num(d, "id").toInt,
              str(d, "question"),
              Stage.valueOf(str(d, "stage")),
              Option(d.getAsJsonArray("options")).toVector.flatMap(_.asScala.toVector).map(_.getAsString),
              str(d, "answer"),
              num(d, "time"),
              str(d, "kind"),
              Option(d.getAsJsonArray("effects")).toVector.flatMap(_.asScala.toVector).map(_.getAsString),
              str(d, "default"),
              yes(d, "assumed")
            )
          ).toOption
        ),
        objects(o, "chat").flatMap(t => Try(ChatTurn(ChatTurn.Role.valueOf(str(t, "role")), str(t, "text"))).toOption),
        // Runs saved before the levels of control went as Approved goes.
        Control.named(str(o, "control")).getOrElse(Control.Approved)
      )
