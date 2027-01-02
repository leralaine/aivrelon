package forge

import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import javafx.animation.{KeyFrame, Timeline}
import javafx.application.Platform
import javafx.scene.Node
import javafx.scene.control.{CheckBox, ComboBox, ListCell, Spinner, TextArea, TextField, Tooltip}
import javafx.scene.layout.{HBox, Priority, VBox}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success, Try}

import Pipeline.{Run, Stage, Status}

/** Tools → Issue to Pull Request: a feature made from a GitHub issue, or a local task from a message of the person,
  * drawn as its stages one after another. Each stage has its switch; a stage that waits has Approve, Redo and Remarks,
  * and apply with a checked local commit has Publish. Questions of the AI wait for the person's answers, and the dialog
  * of the run is shown. Merging is a button of its own and asks first.
  */
object PipelineWindow:
  /** GitHub, the AI and the working copies for the window; a test gives stand-ins. */
  trait Hands:
    /** owner/name on GitHub, empty when the project has no remote there. Read beside the window. */
    def repo: String
    def issues(): Vector[Issue]
    def issue(number: Int): Issue
    def work(stopped: () => Boolean): Pipeline.Work
    def refresh(run: Run): Either[String, Run]
    def merge(run: Run): Either[String, Run]

    /** What the checks of a task may do, shown before its first run (aivrelon-178); None asks nothing. */
    def scope(): Option[ScopeQuestion] = None

    /** The person accepted the scope: the check recipe it shows is approved with it. */
    def accepted(): Unit = ()

    /** The names of the assistants that may give a second opinion. */
    def reviewers: Vector[String] = Vector.empty

  /** The scope of a task's checks with the words that show it, and whether a sandbox holds it. */
  case class ScopeQuestion(scope: RunScope.Scope, words: Vector[String], sandboxed: Boolean)

  /** `reviewer` finds an assistant by its name for the second opinion; `reviewers` names those that may give one. */
  def hands(
    root: Path,
    provider: () => Option[AiProvider],
    host: () => Option[CodeHost] = () => PipelineWork.github(),
    tasks: Path = PipelineWork.usual,
    approvals: Option[Recipes.Approvals] = None,
    queue: Option[TaskQueue] = None,
    sandbox: () => RunScope.Sandbox = () => RunScope.current,
    reviewer: String => Option[AiProvider] = _ => None,
    named: () => Vector[String] = () => Vector.empty
  ): Hands = new Hands:
    lazy val repo: String = PipelineWork.repo(root)
    private def api =
      host().getOrElse(throw IllegalArgumentException("Sign in to GitHub first: open the Pull Requests tab"))
    private def known =
      require(repo.nonEmpty, "The project has no remote on github.com")
      repo
    def issues() = api.issues(known)
    def issue(number: Int) = api.issue(known, number)
    // The assistant is chosen when the run starts, on the thread of the window, as the settings are read there.
    def work(stopped: () => Boolean) =
      val chosen = provider()
      PipelineWork(
        root,
        () => chosen,
        host,
        tasks,
        stopped = stopped,
        approvals = approvals,
        sandbox = sandbox(),
        queue = queue,
        reviewer = reviewer
      )
    def refresh(run: Run) = PipelineWork(root, provider, host, tasks).refresh(run)
    def merge(run: Run) = PipelineWork(root, provider, host, tasks).merge(run)
    override def scope() =
      val held = Recipes.pipelineScope(root)
      val found = sandbox()
      val recipe = Recipes.read(root).toOption.flatten.flatMap(_.get(Recipes.Step.Check))
      val approval = recipe.filter(one => approvals.exists(!_.approved(root, one))).map(_ =>
        s"Allowing also approves the check recipe of ${Recipes.file} as it stands now, and no other recipe."
      )
      Some(ScopeQuestion(
        held,
        ("The checks run in the task's working copy under " + tasks + ".") +:
          (RunScope.describe(held, found)
            .drop(1) ++ approval),
        found.available
      ))
    override def accepted() =
      for
        recipe <- Recipes.read(root).toOption.flatten.flatMap(_.get(Recipes.Step.Check))
        approve <- approvals
      do approve.approve(root, recipe)
    override def reviewers = named()

  /** What the window asks before a step that cannot be taken back: the dialog's headline, its text and the button that
    * says yes.
    */
  case class Question(headline: String, words: String, action: String, danger: Boolean)

  /** `open` opens the working copy as a project, `browse` the pull request, `confirm` asks before merging or finishing
    * without publishing. `start` is a message to start a local task with as soon as the window has read its runs.
    */
  def content(
    root: Path,
    hands: Hands,
    confirm: Question => Boolean,
    open: Path => Unit = _ => (),
    browse: String => Unit = _ => (),
    every: javafx.util.Duration = javafx.util.Duration.seconds(60),
    start: Option[String] = None
  ): VBox = View(root, hands, confirm, open, browse, every, start).whole

  private final class TaskStarter(val task: String => Unit)
  private val starter = "aivrelon.pipeline.start"

  /** Starts a local task in a window `content` made; false when the node is not such a window. */
  def startTask(view: javafx.scene.Node, message: String): Boolean =
    view.getProperties.get(starter) match
      case found: TaskStarter =>
        found.task(message)
        true
      case _ => false

  /** A message of a run's dialog as the window shows it. */
  def line(turn: ChatTurn): String =
    val who = turn.role match
      case ChatTurn.Role.Person   => "You"
      case ChatTurn.Role.Agent    => "AI"
      case ChatTurn.Role.Aivrelon => "aivrelon"
    s"$who: ${turn.text}"

  private final class View(
    root: Path,
    hands: Hands,
    confirm: Question => Boolean,
    open: Path => Unit,
    browse: String => Unit,
    every: javafx.util.Duration,
    start: Option[String]
  ):
    val store = Pipeline.Store(root)
    var shown = Option.empty[Run]
    // After the window closed, what arrives late changes nothing and starts nothing.
    var closed = false
    // The Stop of each run that works, by its id.
    var stops = Map.empty[String, AtomicBoolean]
    // What the person switched while a stage works: the run that works takes it at its next step.
    val wanted = java.util.concurrent.ConcurrentHashMap[String, Run => Run]()
    def steer(run: Run): Run = Option(wanted.get(run.id)).fold(run)(_(run))

    val note = Ui.label("", "muted wrap")
    def say(text: String): Unit = note.setText(text)

    // The issue to start from.
    val issues = ComboBox[Issue]()
    issues.setPromptText("Load the open issues")
    issues.setPrefWidth(320)
    def named(item: Issue) = s"#${item.number} ${Foreign.plain(item.title)}"
    issues.setCellFactory(_ => cell(named))
    issues.setButtonCell(cell(named))
    issues.setAccessibleText("Issue")
    val branch = TextField()
    branch.setPromptText("issue-<number>")
    branch.setPrefColumnCount(14)
    branch.setAccessibleText("Branch")
    issues.valueProperty.addListener((_, _, chosen) =>
      Option(chosen).foreach(one => branch.setText(Pipeline.branchFor(one)))
    )

    // A local task from a message: no issue and no GitHub.
    val message = TextField()
    message.setPromptText("Or describe a task: Add search to the settings")
    message.setAccessibleText("Task")
    HBox.setHgrow(message, Priority.ALWAYS)
    def startTask(text: String): Unit =
      Try(Pipeline.local(text)) match
        case Failure(problem) => say(Pipeline.said(problem))
        case Success(run)     =>
          message.clear()
          following = true
          keep(run)
          drive(run)
    message.setOnAction(_ => startTask(message.getText))
    val startLocal = Ui.button("Start task", "primary-button")(startTask(message.getText))
    startLocal.setTooltip(Tooltip("Makes a local task of the message: it needs no issue and no GitHub"))

    // Questions of the AI: each waits for an answer, one of its options or the person's own words.
    val questionsBox = VBox(8)
    questionsBox.setAccessibleText("Questions")
    var askedNow = ("", Vector.empty[Int])
    def questions(run: Run): Unit =
      val open = run.questions
      val key = run.id -> open.map(_.id)
      // Made anew only when the questions change, so that an answer being typed stays.
      if key != askedNow then
        askedNow = key
        questionsBox.getChildren.setAll(open.map { one =>
          val answer = TextField()
          answer.setPromptText("Your answer")
          answer.setAccessibleText(s"Answer to question ${one.id}")
          HBox.setHgrow(answer, Priority.ALWAYS)
          def give(text: String): Unit =
            if shown.exists(Pipeline.underWay) then say("Wait until the stage ends")
            else act(Pipeline.decide(_, one.id, text))
          answer.setOnAction(_ => give(answer.getText))
          val choices = one.options.map(option => Ui.button(option)(give(option)): Node)
          VBox(
            4,
            Ui.label(s"Question ${one.id}: ${one.question}", "window-title wrap"),
            Ui.row((choices ++ Vector(answer, Ui.button("Answer", "primary-button")(give(answer.getText))))*)
          ): Node
        }.asJava)
      questionsBox.setVisible(open.nonEmpty)
      questionsBox.setManaged(open.nonEmpty)

    // The dialog of the run, and a message to add to it.
    val dialog = TextArea()
    dialog.setEditable(false)
    dialog.setWrapText(true)
    dialog.setPrefRowCount(6)
    dialog.setAccessibleText("Dialog")
    val saying = TextField()
    saying.setPromptText("A message for the task: the next question to the AI carries it")
    saying.setAccessibleText("Message")
    HBox.setHgrow(saying, Priority.ALWAYS)
    def tell(): Unit =
      shown.foreach { run =>
        if Pipeline.underWay(run) then say("Wait until the stage ends: its work would not keep the message")
        else
          Try(Pipeline.message(run, saying.getText)) match
            case Failure(problem) => say(Pipeline.said(problem))
            case Success(next)    =>
              saying.clear()
              keep(next)
      }
    saying.setOnAction(_ => tell())
    val tellButton = Ui.button("Send")(tell())

    // The runs of the project.
    val runs = ComboBox[Run]()
    runs.setPromptText("No pipeline yet")
    runs.setPrefWidth(420)
    def told(run: Run) =
      run.title + " — " +
        (if run.archived then "archived"
         else run.current.fold("done")(step => s"${step.stage.title.toLowerCase} ${step.status.word}"))
    runs.setCellFactory(_ => cell(told))
    runs.setButtonCell(cell(told))
    runs.setAccessibleText("Pipelines")

    val stages = HBox(10)
    stages.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
    stages.setPadding(javafx.geometry.Insets(8))
    var chosen = Stage.Explore
    // What is shown follows the stage at work, until the person clicks another one.
    var following = true
    val detail = TextArea()
    detail.setEditable(false)
    detail.setWrapText(true)
    detail.setPrefRowCount(9)
    detail.setAccessibleText("What the stage did")
    val journal = TextArea()
    journal.setEditable(false)
    journal.setPrefRowCount(6)
    journal.setAccessibleText("Journal")
    VBox.setVgrow(journal, Priority.ALWAYS)

    val asking = Ui.label("", "window-title wrap")
    // With a checked draft waiting, approving ends the run without Publish: the person is asked first.
    val approve = Ui.button("Approve", "primary-button") {
      shown.foreach { run =>
        if !Pipeline.unpublished(run) || confirm(
            Question(
              "Finish without publishing?",
              s"Commit ${run.draft.take(7)} is not pushed and no pull request is opened. Archive removes the working " +
                s"copy; the commit stays on the local branch ${run.branch} of this project, and you can push it later " +
                "with Git.",
              "Finish",
              danger = false
            )
          )
        then act(Pipeline.approve(_, chosenWaiting))
      }
    }
    val redo = Ui.button("Redo")(act(Pipeline.redo(_, chosenWaiting)))
    val weaker = Ui.button("Allow weaker checks") {
      shown.foreach { run =>
        if confirm(
            Question(
              "Allow the weaker checks?",
              "The answer weakens tests that name criteria:\n\n" + Guards.shown(run.guards.decision).take(3000) +
                "\n\nApply runs the checks and commits the work as it is; the record of each criterion keeps your " +
                "approval with the commit.",
              "Allow",
              danger = true
            )
          )
        then act(Pipeline.allowWeaker)
      }
    }
    weaker.setTooltip(Tooltip("Keeps the weaker tests: they are checked, committed, and your approval is recorded"))
    val publish = Ui.button("Publish", "primary-button")(act(Pipeline.publish))
    publish.setTooltip(Tooltip("Pushes the checked local commit and opens the pull request; later rounds push too"))
    val writing = TextArea()
    writing.setPromptText("One remark per paragraph: leave an empty line between remarks")
    writing.setPrefRowCount(4)
    writing.setWrapText(true)
    writing.setAccessibleText("Remarks")
    val send = Ui.button("Send remarks", "primary-button") {
      val texts = writing.getText.split("\\n\\s*\\n").toVector.map(_.trim).filter(_.nonEmpty)
      act(Pipeline.remark(_, chosenWaiting, texts))
      writing.clear()
      remarksBox.setVisible(false)
      remarksBox.setManaged(false)
    }
    lazy val remarksBox: VBox = VBox(
      6,
      writing,
      Ui.row(
        send,
        Ui.button("Cancel") {
          remarksBox.setVisible(false); remarksBox.setManaged(false)
        }
      )
    )
    remarksBox.setVisible(false)
    remarksBox.setManaged(false)
    val remarks = Ui.button("Remarks…") {
      remarksBox.setVisible(true); remarksBox.setManaged(true); writing.requestFocus()
    }
    val checks = Ui.button("Run checks")(act(Pipeline.check))
    val checksTip = "Runs the checks on the working copy as it is and commits the task's files; the AI is not asked"
    val gate = VBox(6, asking, Ui.row(publish, weaker, approve, checks, redo, remarks), remarksBox)

    def chosenWaiting: Stage = shown.flatMap(_.current).map(_.stage).getOrElse(chosen)

    val allow = CheckBox("Allow tests (they run the code of the task)")
    allow.setOnAction { _ =>
      val allowed = allow.isSelected
      // Off forgets the scope: on again shows the scope of the check as it is now, to accept it anew.
      if !allowed then setting(_.copy(allowTests = false, scope = None))
      else
        shown.foreach(run =>
          scoped(run.copy(allowTests = true)) match
            case Some(held) => setting(_.copy(allowTests = true, scope = held.scope))
            case None       => allow.setSelected(false)
        )
    }

    /** The run with the scope of its checks, asked for once before the first run (aivrelon-178). None when the person
      * said no: then nothing runs the code of the task.
      */
    def scoped(run: Run): Option[Run] =
      if !run.allowTests || run.scope.nonEmpty then Some(run)
      else
        hands.scope() match
          case None        => Some(run)
          case Some(asked) =>
            val yes = confirm(Question(
              "What the checks of this task may do",
              asked.words.mkString("\n"),
              if asked.sandboxed then "Allow tests" else "Allow without a sandbox",
              danger = !asked.sandboxed
            ))
            if yes then
              hands.accepted()
              Some(run.copy(scope = Some(asked.scope)))
            else
              say("Tests stay off: nothing runs the code of the task")
              None
    val minutes = Spinner[Integer](0, 120, 10)
    minutes.setEditable(true)
    minutes.setPrefWidth(80)
    minutes.setAccessibleText("Minutes to wait for the review of bots")
    minutes.valueProperty.addListener((_, _, value) =>
      if shown.exists(_.reviewMinutes != value.intValue) then setting(_.copy(reviewMinutes = value.intValue))
    )
    // The limits of the task (F8): rounds of apply, minutes of work, thousands of tokens.
    def limit(low: Int, high: Int, start: Int, about: String)(change: (Guards.Limits, Int) => Guards.Limits) =
      val spinner = Spinner[Integer](low, high, start)
      spinner.setEditable(true)
      spinner.setPrefWidth(84)
      spinner.setAccessibleText(about)
      spinner.setTooltip(Tooltip(about))
      spinner.valueProperty.addListener((_, _, value) =>
        shown.filter(run => change(run.guards.limits, value.intValue) != run.guards.limits).foreach(_ =>
          setting(run => Pipeline.limit(run, change(run.guards.limits, value.intValue)))
        )
      )
      spinner
    val usual = Guards.Limits.usual
    val none = "None"
    val rounds = limit(1, 20, usual.rounds, "Rounds of apply at most")((all, n) => all.copy(rounds = n))
    val minutesOfWork = limit(5, 1440, usual.minutes, "Minutes of work at most")((all, n) => all.copy(minutes = n))
    val tokens = limit(10, 10_000, usual.tokens, "Thousands of tokens at most")((all, n) => all.copy(tokens = n))
    val second = ComboBox[String]()
    second.getItems.setAll((none +: hands.reviewers).asJava)
    second.setValue(none)
    second.setAccessibleText("Second opinion")
    second.setTooltip(Tooltip(
      "Another model reviews a risky change; only a finding with a criterion, a file and a reproduction counts, and " +
        "its agreement is never proof"
    ))
    second.setOnAction { _ =>
      val chosen = Option(second.getValue).filter(_ != none).getOrElse("")
      if shown.exists(_.guards.reviewer != chosen) then setting(Pipeline.reviewer(_, chosen))
    }
    val go = Ui.button("Run", "primary-button")(shown.foreach(drive))
    val halt = Ui.button("Stop")(shown.flatMap(run => stops.get(run.id)).foreach(_.set(true)))
    val copy = Ui.button("Open working copy")(shown.flatMap(_.copy).foreach(open))
    val pull = Ui.button("Open pull request")(shown.map(_.pullUrl).filter(_.nonEmpty).foreach(browse))
    val merge = Ui.button("Merge…") {
      shown.filter(run => run.pull > 0).foreach { run =>
        if confirm(
            Question(
              "Merge the pull request?",
              s"Merge pull request #${run.pull} (${run.title}) into ${
                  if run.base.isEmpty then "its base" else run.base
                }?\n\n" +
                "Merging is your decision: the pipeline never merges by itself. If the project publishes every change " +
                "of its main branch, this publishes it.",
              "Merge",
              danger = true
            )
          )
        then
          say("Merging…")
          InBackground(hands.merge(run)) {
            case Success(Right(merged)) =>
              if shown.contains(run) then keep(merged)
              say(s"Merged pull request #${run.pull}")
            case Success(Left(problem)) => say(problem)
            case Failure(problem)       => say(InBackground.message(problem))
          }
      }
    }

    def cell[A](text: A => String) = new ListCell[A]:
      override def updateItem(item: A, empty: Boolean): Unit =
        super.updateItem(item, empty)
        setText(if empty || item == null then null else text(item))

    /** A change the person makes: kept at once, and taken by the stage that works at its next step. */
    def setting(edit: Run => Run): Unit =
      shown.foreach { run =>
        val before = Option(wanted.get(run.id)).getOrElse((same: Run) => same)
        wanted.put(run.id, before.andThen(edit))
        // While a stage works, the run that works saves it: a save from here could put back an older state.
        if Pipeline.underWay(run) then show(edit(run)) else keep(edit(run))
      }

    /** A decision on the stage that waits, then the stages go on. */
    def act(decide: Run => Run): Unit =
      shown.foreach { run =>
        Try(decide(run)) match
          case Failure(problem) => say(Pipeline.said(problem))
          case Success(next)    =>
            following = true
            keep(next)
            drive(next)
      }

    /** Saves of the window, one after another, and the start of a run after them: a save that was asked for first is
      * never written after what the run that works saves.
      */
    val saver = Threads.single("pipeline-window")

    def keep(run: Run): Unit =
      saver.execute(() =>
        Try(store.save(run)).failed.foreach(problem =>
          Platform.runLater(() => say("Not saved: " + InBackground.message(problem)))
        )
      )
      show(run)

    /** A change of a run that works: shown when it is the run on screen, else only its row is brought up to date. */
    def arrived(next: Run): Unit =
      if !closed then
        if shown.forall(_.id == next.id) then show(next)
        else runs.getItems.replaceAll(one => if one.id == next.id then steer(next) else one)

    def drive(asked: Run): Unit =
      // A run from before scopes existed shows its scope before its checks run.
      val held = scoped(asked)
      if held.isEmpty then setting(_.copy(allowTests = false))
      else if held.exists(_.scope != asked.scope) then keep(held.get)
      val run = held.getOrElse(asked.copy(allowTests = false))
      if !closed && !Pipeline.underWay(run) && !run.archived then
        val flag = AtomicBoolean(false)
        stops += run.id -> flag
        say("Working…")
        val work = hands.work(() => flag.get)
        saver.execute(() =>
          InBackground(Pipeline.drive(
            run,
            work,
            next => { store.save(next); Platform.runLater(() => arrived(next)) },
            () => flag.get,
            steer
          )) { result =>
            if stops.get(run.id).contains(flag) then stops -= run.id
            result match
              case Success(last) if closed || !shown.forall(_.id == last.id) => arrived(last)
              case Success(last)                                             =>
                show(last)
                say(last.waiting.fold(if flag.get then "Stopped" else "")(step => step.stage.title + " waits for you"))
              case Failure(problem) => say(InBackground.message(problem))
            refresh()
          }
        )
        refresh()

    def box(run: Run, step: Pipeline.Step): Node =
      val state =
        Ui.label(step.status.word + (if step.attempts > 0 then s" · try ${step.attempts + 1}" else ""), "muted")
      val title = Ui.label(step.stage.title, "window-title")
      val trusted = CheckBox("AI goes on")
      trusted.setSelected(step.trusted)
      trusted.setTooltip(Tooltip(
        if step.stage.waitsBefore then "Off: it waits for your approval before it starts"
        else "Off: it waits for your approval when it has done its work"
      ))
      trusted.setAccessibleText(s"${step.stage.title}: the AI goes on by itself")
      trusted.setDisable(run.archived)
      trusted.setOnAction { _ =>
        val on = trusted.isSelected
        setting(Pipeline.trust(_, step.stage, on))
      }
      val card = VBox(4, title, state, trusted)
      card.getStyleClass.add("workflow-step")
      step.status match
        case Status.Passed  => card.getStyleClass.add("workflow-passed")
        case Status.Failed  => card.getStyleClass.add("workflow-failed")
        case Status.Waiting => card.getStyleClass.add("workflow-waiting")
        case Status.Running => card.getStyleClass.add("workflow-running")
        case Status.Pending => ()
      if step.stage == chosen then card.getStyleClass.add("workflow-chosen")
      card.setAccessibleText(s"Stage ${step.stage.title}, ${step.status.word}")
      card.setUserData(step.stage)
      Tooltip.install(card, Tooltip(step.stage.about))
      card.setOnMouseClicked(_ =>
        chosen = step.stage
        following = false
        shown.foreach(show)
      )
      card

    def about(run: Run, step: Pipeline.Step): String =
      val remarks = step.remarks.map(one =>
        s"${one.id}. (${one.from}) ${one.text}" +
          (if one.answer.isEmpty then "\n   no answer yet"
           else s"\n   ${if one.fixed then "fixed" else "not fixed"}: ${one.answer}")
      )
      (Vector(s"${step.stage.title}: ${step.stage.about}", s"State: ${step.status.word}") ++
        Option.when(step.words.nonEmpty)(step.words) ++
        files(step.files) ++
        Option.when(step.stage == Stage.Apply && run.guards.decision.nonEmpty)(
          "Needs your decision. Weaker checks, each beside its criterion:\n" + Guards.shown(run.guards.decision)
        ) ++
        Option.when(remarks.nonEmpty)("Remarks:\n" + remarks.mkString("\n")) ++
        Option.when(step.stage == Stage.Apply)(guards(run)) ++
        Option.when(step.stage == Stage.Apply)(
          if run.publish then "Publishing: allowed, apply pushes the branch"
          else if run.draft.nonEmpty then s"Publishing: not started, the checked commit ${run.draft.take(7)} is local"
          else "Publishing: not started, nothing is pushed"
        ) ++
        Option.when(step.stage == Stage.Apply && run.pull > 0)(s"Pull request #${run.pull}: ${run.pullUrl}"))
        .mkString("\n\n")

    /** Code and test files apart: a change of a check is seen as one (F1). */
    def files(all: Vector[String]): Option[String] =
      val (tests, code) = Guards.split(all)
      val lines = Option.when(code.nonEmpty)("Code: " + code.mkString(", ")).toVector ++
        Option.when(tests.nonEmpty)("Tests: " + tests.mkString(", "))
      Option.when(lines.nonEmpty)(lines.mkString("\n"))

    /** The lock, the limits and what was spent and tried. */
    def guards(run: Run): String =
      val g = run.guards
      val lock = g.lock.fold("Criteria: not locked yet, apply locks them before its first answer") { lock =>
        s"Criteria locked at ${lock.revision.take(7)}: ${lock.criteria.size}, with " +
          s"${lock.checks.count(_.file.nonEmpty)} test parts" +
          lock.checks.filter(_.file.nonEmpty).take(20).map(one =>
            s"\n  ${one.criterion} ${one.file}: " +
              (if one.tests.isEmpty then "no test named"
               else one.tests.map(t => s"${t.name} (${t.base})").mkString(", "))
          ).mkString +
          lock.allowed.map(one =>
            s"\n  allowed by a person in ${one.commit.take(7)}: ${one.criterion} ${one.file}, ${one.what}"
          )
            .mkString
      }
      val spent = s"Limits: ${g.limits.words}; spent ${g.spent.millis / 60_000} minutes, about " +
        s"${g.spent.tokens / 1000}k tokens"
      (Vector(lock, spent) ++ Option.when(g.tried.nonEmpty)("Tried:\n" + g.tried.takeRight(10).mkString("\n")) ++
        Option.when(g.flaky.nonEmpty)("Flaky, never proof: " + g.flaky.mkString(", "))).mkString("\n")

    def show(run: Run): Unit =
      val now = steer(run)
      shown = Some(now)
      if following then chosen = now.current.fold(Stage.Archive)(_.stage)
      if !runs.getItems.asScala.exists(_.id == now.id) then runs.getItems.add(0, now)
      else runs.getItems.replaceAll(one => if one.id == now.id then now else one)
      if runs.getValue == null || runs.getValue.id != now.id then runs.setValue(now)
      stages.getChildren.setAll(now.steps.zipWithIndex.flatMap((step, at) =>
        Option.when(at > 0)(Ui.label("→", "workflow-arrow"): Node).toVector :+ box(now, step)
      ).asJava)
      detail.setText(about(now, now.step(chosen)))
      journal.setText(now.journal.takeRight(200).map(one =>
        s"${FlightRecorder.when(FlightRecorder.Event(one.time, "", ""))} ${one.stage}: ${one.text}"
      ).mkString("\n"))
      journal.positionCaret(journal.getLength)
      val busy = Pipeline.underWay(now)
      val waiting = now.waiting.filter(_ => !busy)
      val failed = now.current.filter(step => step.status == Status.Failed && !busy)
      val decide = waiting.orElse(failed)
      questions(now)
      dialog.setText(now.chat.map(line).mkString("\n\n"))
      dialog.positionCaret(dialog.getLength)
      tellButton.setDisable(busy)
      gate.setVisible(decide.nonEmpty)
      gate.setManaged(decide.nonEmpty)
      val ready = waiting.exists(_.stage == Stage.Apply) && now.draft.nonEmpty
      publish.setVisible(ready)
      publish.setManaged(ready)
      val deciding = waiting.exists(_.stage == Stage.Apply) && now.guards.decision.nonEmpty
      weaker.setVisible(deciding)
      weaker.setManaged(deciding)
      // Run checks: for an apply that failed with work in the copy, a draft whose checks never ran among them.
      val failedApply = failed.exists(_.stage == Stage.Apply) && now.copy.nonEmpty &&
        now.step(Stage.Apply).files.nonEmpty
      checks.setVisible(failedApply)
      checks.setManaged(failedApply)
      checks.setDisable(!now.allowTests || now.step(Stage.Apply).open.nonEmpty)
      checks.setTooltip(Tooltip(
        if !now.allowTests then "Allow tests first: the checks run the code of the task"
        else if now.step(Stage.Apply).open.nonEmpty then "A remark is still open: redo apply so that it is answered"
        else checksTip
      ))
      val finishing = Pipeline.unpublished(now)
      approve.setText(if finishing then "Finish without publishing…" else "Approve")
      approve.getStyleClass.remove("primary-button")
      if !finishing then approve.getStyleClass.add("primary-button")
      approve.setTooltip(
        if finishing then Tooltip("Ends apply without pushing; the commit stays on the local branch") else null
      )
      val questioning = decide.exists(step => now.questions.exists(_.stage == step.stage))
      decide.foreach { step =>
        asking.setText(
          if step.status == Status.Failed then s"${step.stage.title} failed: ${step.words}"
          else if questioning then
            s"${step.stage.title} waits for your answers: the AI asked ${now.questions.size} " +
              (if now.questions.size == 1 then "question" else "questions") + ", below"
          else if deciding then
            "Apply needs your decision: the answer weakens tests that name criteria (see below). Allow weaker " +
              "checks keeps them, or have it done again, or write remarks"
          else if ready && now.local then
            "Apply waits for you: the checks passed and the work is committed locally, nothing is pushed. Publish " +
              "pushes the branch (a local task opens no pull request); or finish without publishing, have it done " +
              "again, or write remarks"
          else if step.stage.waitsBefore then s"${step.stage.title} waits for your approval before it starts"
          else if ready then
            "Apply waits for you: the checks passed and the work is committed locally, nothing is pushed. Publish " +
              "pushes it and opens the pull request; or finish without publishing, have it done again, or write " +
              "remarks"
          else s"${step.stage.title} waits for you: approve it, have it done again, or write remarks"
        )
        approve.setDisable(step.status != Status.Waiting || questioning || deciding)
        redo.setDisable(step.stage.waitsBefore && step.status != Status.Failed)
        remarks.setDisable(step.stage.waitsBefore)
      }
      allow.setSelected(now.allowTests)
      if minutes.getValue.intValue != now.reviewMinutes then minutes.getValueFactory.setValue(now.reviewMinutes)
      val limits = now.guards.limits
      if rounds.getValue.intValue != limits.rounds then rounds.getValueFactory.setValue(limits.rounds)
      if minutesOfWork.getValue.intValue != limits.minutes then minutesOfWork.getValueFactory.setValue(limits.minutes)
      if tokens.getValue.intValue != limits.tokens then tokens.getValueFactory.setValue(limits.tokens)
      val reviewer = if now.guards.reviewer.isEmpty then none else now.guards.reviewer
      if !second.getItems.contains(reviewer) then second.getItems.add(reviewer)
      if second.getValue != reviewer then second.setValue(reviewer)
      go.setDisable(busy || now.archived || now.current.forall(step => step.status != Status.Pending))
      halt.setDisable(!busy)
      copy.setDisable(now.copy.isEmpty)
      pull.setDisable(now.pullUrl.isEmpty)
      merge.setDisable(now.pull == 0 || busy)

    def refresh(): Unit =
      val busy = shown.exists(Pipeline.underWay)
      go.setDisable(busy || shown.forall(run => run.archived || run.current.forall(_.status != Status.Pending)))
      halt.setDisable(!busy)

    runs.setOnAction(_ =>
      Option(runs.getValue).filter(run => !shown.exists(_.id == run.id)).foreach { run =>
        following = true
        show(run)
      }
    )

    val load = Ui.button("Load issues") {
      say("Reading the issues…")
      InBackground(hands.repo -> hands.issues()) {
        case Success((repo, found)) =>
          issues.getItems.setAll(found.asJava)
          if found.nonEmpty then issues.setValue(found.head)
          say(if found.isEmpty then s"$repo has no open issues" else s"${found.size} open issues of $repo")
        case Failure(problem) => say(InBackground.message(problem))
      }
    }
    val begin = Ui.button("Start", "primary-button") {
      Option(issues.getValue) match
        case None        => say("Load the issues and choose one first")
        case Some(issue) =>
          say(s"Reading issue #${issue.number}…")
          val name = branch.getText.trim
          InBackground {
            val full = hands.issue(issue.number)
            val run = Pipeline.create(full, hands.repo, name)
            store.save(run)
            run
          } {
            case Success(run) =>
              following = true
              show(run)
              drive(run)
            case Failure(problem) => say(InBackground.message(problem))
          }
    }

    // Bots' new comments come back while apply waits for the person.
    val watch = Timeline(KeyFrame(
      every,
      _ =>
        shown.filter(run =>
          run.pull > 0 && !run.archived && !Pipeline.underWay(run) && run.current.exists(_.stage == Stage.Apply)
        ).foreach { run =>
          InBackground(hands.refresh(run)) {
            // Only when nothing changed since the look began: a decision taken meanwhile is never undone.
            case Success(Right(found)) if !closed && found != run && shown.contains(run) =>
              keep(found)
              drive(found)
            case _ => ()
          }
        }
    ))
    watch.setCycleCount(javafx.animation.Animation.INDEFINITE)
    watch.play()

    InBackground(store.runs) {
      case Success(found) =>
        runs.getItems.setAll(found.asJava)
        found.headOption.foreach(show)
        start.foreach(startTask)
      case Failure(problem) =>
        say(InBackground.message(problem))
        start.foreach(startTask)
    }

    val scroll = javafx.scene.control.ScrollPane(stages)
    scroll.setFitToHeight(true)
    scroll.setPrefHeight(130)
    val whole: VBox = VBox(
      10,
      Ui.row(Ui.label("Issue:", "muted"), issues, load, Ui.label("Branch:", "muted"), branch, begin),
      Ui.row(Ui.label("Task:", "muted"), message, startLocal),
      Ui.row(Ui.label("Pipeline:", "muted"), runs),
      scroll,
      gate,
      questionsBox,
      detail,
      dialog,
      Ui.row(saying, tellButton),
      Ui.row(go, halt, copy, pull, merge, Ui.space(), allow, Ui.label("Bots' review, minutes:", "muted"), minutes),
      Ui.row(
        Ui.label("Limits: rounds", "muted"),
        rounds,
        Ui.label("minutes", "muted"),
        minutesOfWork,
        Ui.label("k tokens", "muted"),
        tokens,
        Ui.space(),
        Ui.label("Second opinion:", "muted"),
        second
      ),
      journal,
      Ui.label(
        "Stages: explore writes explore.md, propose spec.md and tasks.md, apply the code, tests and done.md and " +
          "commits them in the working copy, archive puts the working copy away and keeps a branch whose commit " +
          "the remote does not have. Without Allow tests " +
          "the work stays a local draft. Publish pushes a checked commit and opens the pull request, so the checks " +
          "of the repository run its code: start only from an issue whose text you trust. A task from a message " +
          "needs no issue or GitHub: its AI may ask you questions, which wait for your answers, it writes one " +
          "requirements.md, and Publish only pushes its branch.",
        "muted wrap"
      ),
      note
    )
    refresh()
    gate.setVisible(false)
    gate.setManaged(false)
    whole.getProperties.put(starter, TaskStarter(startTask))
    Ui.whenClosed(whole) {
      closed = true
      saver.shutdown()
      watch.stop()
      stops.values.foreach(_.set(true))
    }
