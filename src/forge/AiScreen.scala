package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.util.concurrent.atomic.AtomicBoolean
import javafx.application.Platform
import javafx.geometry.{Insets, Pos}
import javafx.scene.Node
import javafx.scene.control.{
  CheckBox,
  ComboBox,
  ListCell,
  ListView,
  ScrollPane,
  Tab,
  TabPane,
  TextArea,
  Tooltip
}
import javafx.scene.layout.{BorderPane, HBox, Priority, VBox}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success, Try}

import Pipeline.{Control, Run, Stage, Status}

/** The AI mode's screen: work on a task with the AI only, over the project the window has open. At the top the task,
  * its process and its stages; on the left the tasks of the project and New task; in the middle the dialog, the
  * questions and what waits for the person; on the right Requirements, Changes, Checks and Preview. Everything shown is
  * read from the run or from its working copy; what is not known is called unknown.
  *
  * The runs are the pipeline's (`Pipeline.Store`), so the Issue to Pull Request window shows the same tasks.
  */
object AiScreen:
  /** The AI and the window, for the screen; a test gives stand-ins. `openInIde` goes to IDE mode at a file of a working
    * copy; `openCopy` opens the working copy as the project; `confirm` asks before finishing without publishing.
    */
  trait Hands:
    def work(stopped: () => Boolean): Pipeline.Work
    def confirm(question: PipelineWindow.Question): Boolean
    def openInIde(copy: Path, file: String, line: Option[Int]): Unit
    def openCopy(copy: Path): Unit

  /** Where the tasks of a project are kept: its main checkout when the project is a linked Git worktree (the working
    * copy of a task among them), so that the AI screen shows the same tasks there; otherwise the project itself.
    */
  def home(root: Path): Path =
    if !Files.isRegularFile(root.resolve(".git"), LinkOption.NOFOLLOW_LINKS) then root
    else
      Try {
        val common = VersionControl(root, Vcs.Git).invoke("rev-parse", "--path-format=absolute", "--git-common-dir")
        Path.of(common.trim).toRealPath().getParent
      }.toOption.filter(found => Files.isDirectory(found)).getOrElse(root)

  /** The word of a stage's state; the colour says the same. */
  def word(status: Status): String = status match
    case Status.Passed  => "Done"
    case Status.Running => "Running"
    case Status.Waiting => "Needs your decision"
    case Status.Failed  => "Failed"
    case Status.Pending => "Not started"

  val process = "Process: the built-in one, explore → propose → apply → archive"

  final class Screen(val root: Path, hands: Hands, levels: Pipeline.Levels = Pipeline.Levels.held()):
    private val store = Pipeline.Store(root)
    private var shown = Option.empty[Run]
    private var closed = false
    private var stops = Map.empty[String, AtomicBoolean]
    private def steer(run: Run): Run = Pipeline.wished(root)(run)
    private val saver = Threads.single("ai-screen")

    /** The id of the task on screen. */
    def chosen: Option[String] = shown.map(_.id)

    private val note = Ui.label("", "muted wrap")
    private def say(text: String): Unit = note.setText(text)

    // Top: the task, the process, the stages.
    private val title = Ui.label("No task yet", "window-title wrap")
    title.setAccessibleText("Task title")
    private val stages = HBox(8)
    stages.setAlignment(Pos.CENTER_LEFT)
    // The level of control of the task on screen: the person may change it while the task goes.
    private val level = levelChooser("Level of the task")
    private var leveling = false
    level.valueProperty.addListener((_, _, chosen) =>
      if !leveling && chosen != null then
        shown.filter(_.control != chosen).foreach(_ => setting("level")(Pipeline.control(_, chosen)))
    )
    private val top = VBox(6, title, Ui.row(Ui.label(process, "muted"), Ui.label("Level:", "muted"), level), stages)
    top.setPadding(Insets(10, 12, 10, 12))

    // Left: the tasks.
    private def cell = new ListCell[Run]:
      override def updateItem(item: Run, empty: Boolean): Unit =
        super.updateItem(item, empty)
        setText(
          if empty || item == null then null
          else
            item.title + " — " +
              (if item.archived then "finished"
               else item.current.fold("done")(step => s"${step.stage.title.toLowerCase}: ${word(step.status)}"))
        )
    private val active = ListView[Run]()
    active.setAccessibleText("Active tasks")
    active.setCellFactory(_ => cell)
    private val finished = ListView[Run]()
    finished.setAccessibleText("Finished tasks")
    finished.setCellFactory(_ => cell)
    finished.setPrefHeight(140)
    VBox.setVgrow(active, Priority.ALWAYS)
    private var listing = false
    Vector(active, finished).foreach(list =>
      list.getSelectionModel.selectedItemProperty.addListener((_, _, picked) =>
        if !listing && picked != null && !shown.exists(_.id == picked.id) then show(picked)
      )
    )
    private val asking = TextArea()
    asking.setPromptText("What should the feature do? For example: Add search to the settings")
    asking.setPrefRowCount(3)
    asking.setWrapText(true)
    asking.setAccessibleText("New task")
    // The level of the new task, the project's unless the person chooses another, with its stages shown before the start.
    private val newLevel = levelChooser("Level of control")
    private val plan = Ui.label("", "muted wrap")
    plan.setAccessibleText("Stages of the level")
    newLevel.valueProperty.addListener((_, _, chosen) => Option(chosen).foreach(one => plan.setText(planText(one))))
    private val keepLevel = CheckBox("Keep this level for the project")
    keepLevel.setAccessibleText("Keep the level for the project")
    private val newBox = VBox(
      6,
      asking,
      Ui.row(Ui.label("Level:", "field-label"), newLevel),
      plan,
      keepLevel,
      Ui.row(
        Ui.button("Start", "primary-button")(startTask(asking.getText)),
        Ui.button("Cancel")(showNew(false))
      )
    )
    private def showNew(on: Boolean): Unit =
      newBox.setVisible(on)
      newBox.setManaged(on)
      if on then
        newLevel.setValue(levels.level)
        keepLevel.setSelected(false)
        asking.requestFocus()
    showNew(false)
    private val left = VBox(
      8,
      Ui.button("New task", "primary-button")(showNew(true)),
      newBox,
      Ui.label("Active", "field-label"),
      active,
      Ui.label("Finished", "field-label"),
      finished
    )
    left.setPadding(Insets(10))
    left.setPrefWidth(260)

    // Centre: the dialog, the questions, the decision and the message.
    private val talk = VBox(10)
    talk.getStyleClass.add("chat-messages")
    talk.setAccessibleText("Dialog")
    private val talkScroll = ScrollPane(talk)
    talkScroll.setFitToWidth(true)
    VBox.setVgrow(talkScroll, Priority.ALWAYS)
    // The turns themselves, not their count: once the dialog holds `ChatHistory.most` turns a new one keeps the count.
    private var talked = ("", Vector.empty[ChatTurn])
    private def dialog(run: Run): Unit =
      val key = run.id -> run.chat
      if key != talked then
        talked = key
        talk.getChildren.setAll(run.chat.map { turn =>
          val (who, kind) = turn.role match
            case ChatTurn.Role.Person   => ("You", "user")
            case ChatTurn.Role.Agent    => ("AI", "assistant")
            case ChatTurn.Role.Aivrelon => ("aivrelon", "system")
          val text = Ui.label(turn.text, "chat-text wrap")
          val bubble = VBox(4, Ui.label(who, "chat-role"), text)
          bubble.getStyleClass.addAll("chat-bubble", kind)
          bubble.setAccessibleText(PipelineWindow.line(turn))
          bubble: Node
        }.asJava)
        talkScroll.layout()
        talkScroll.setVvalue(1.0)

    private val questionsBox = VBox(8)
    questionsBox.setAccessibleText("Questions")
    private var askedNow = ("", Vector.empty[Int], Vector.empty[(Int, String)])
    private def questions(run: Run): Unit =
      val key = PipelineWindow.questionsKey(run)
      // Made anew only when the questions change, so that an answer being typed stays.
      if key != askedNow then
        askedNow = key
        questionsBox.getChildren.setAll(
          PipelineWindow.questionNodes(run, (id, text) => act(Pipeline.decide(_, id, text))).asJava
        )
      val any = run.questions.nonEmpty || run.assumptions.nonEmpty
      questionsBox.setVisible(any)
      questionsBox.setManaged(any)

    private val waitsLabel = Ui.label("", "window-title wrap")
    private val approve = Ui.button("Approve", "primary-button") {
      shown.foreach { run =>
        if !Pipeline.unpublished(run) || hands.confirm(
            PipelineWindow.Question(
              "Finish without publishing?",
              s"Commit ${run.draft.take(7)} is not pushed. Archive removes the working copy; the commit stays on the " +
                s"local branch ${run.branch} of this project, and you can push it later with Git.",
              "Finish",
              danger = false
            )
          )
        then act(Pipeline.approve(_, waitingStage))
      }
    }
    private val redo = Ui.button("Redo")(act(Pipeline.redo(_, waitingStage)))
    redo.setTooltip(Tooltip("The stage starts again and asks the AI for a new answer"))
    private val publish = Ui.button("Publish", "primary-button")(act(Pipeline.publish))
    private val checks = Ui.button("Run checks")(act(Pipeline.check))
    checks.setTooltip(Tooltip("Runs the checks on the working copy as it is, without asking the AI"))
    private val gate = VBox(6, waitsLabel, Ui.row(publish, approve, checks, redo))
    private def waitingStage: Stage = shown.flatMap(_.current).map(_.stage).getOrElse(Stage.Explore)

    private val message = TextArea()
    message.setPromptText(
      "A message for the AI. With a stage waiting or failed, Ask the AI to fix sends it as a remark"
    )
    message.setPrefRowCount(2)
    message.setWrapText(true)
    message.setAccessibleText("Message")
    HBox.setHgrow(message, Priority.ALWAYS)
    private val send = Ui.button("Send") {
      shown.foreach(run =>
        if Pipeline.underWay(run) then say("Wait until the stage ends: its work would not keep the message")
        else
          Try(Pipeline.message(latest(run), message.getText)) match
            case Failure(problem) => say(Pipeline.said(problem))
            case Success(next)    =>
              message.clear()
              keep(next)
      )
    }
    send.setTooltip(Tooltip("Keeps the message in the dialog: the next question to the AI carries it"))
    private val fix = Ui.button("Ask the AI to fix", "primary-button") {
      val text = message.getText
      if acted(Pipeline.remark(_, waitingStage, Vector(text))) then message.clear()
    }
    fix.setTooltip(Tooltip("The stage works again and must answer this remark"))
    private val progress = Ui.label("", "muted wrap")
    progress.setAccessibleText("Progress")
    private val stop = Ui.button("Stop")(shown.flatMap(run => stops.get(run.id)).foreach(_.set(true)))
    private val go = Ui.button("Go on")(shown.foreach(drive))
    go.setTooltip(Tooltip("Runs the stage that has not started, as after a restart"))
    private val empty = Ui.label("Start with New task: say what the feature should do.", "muted wrap")
    private val centre = VBox(
      10,
      empty,
      talkScroll,
      questionsBox,
      gate,
      Ui.row(message, VBox(6, fix, send)),
      Ui.row(progress, Ui.space(), go, stop),
      note
    )
    centre.setPadding(Insets(10))

    // Right: Requirements, Changes, Checks, Preview.
    private val requirements = TextArea()
    requirements.setEditable(false)
    requirements.setWrapText(true)
    requirements.setAccessibleText("Requirements")
    VBox.setVgrow(requirements, Priority.ALWAYS)
    private val changes = ListView[TaskChanges.Change]()
    changes.setAccessibleText("Changed files")
    changes.setPrefHeight(160)
    changes.setCellFactory(_ =>
      new ListCell[TaskChanges.Change]:
        override def updateItem(item: TaskChanges.Change, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(
            if empty || item == null then null
            else
              s"${item.kind.word}  ${item.file}" +
                (if item.task then "" else "  · not the task's, left out of its commit")
          )
    )
    private val changesNote = Ui.label("", "muted wrap")
    private val diff = DiffView()
    VBox.setVgrow(diff.pane, Priority.ALWAYS)
    private var chosenFile = Option.empty[String]
    private var diffText = ""
    private val openInIde = Ui.button("Open in IDE") {
      for run <- shown; copy <- run.copy; file <- chosenFile do
        hands.openInIde(copy, file, TaskChanges.firstLine(diffText))
    }
    openInIde.setTooltip(Tooltip("Goes to IDE mode at the first changed line of the file in the working copy"))
    changes.getSelectionModel.selectedItemProperty.addListener((_, _, picked) =>
      if picked != null && !listingChanges then
        chosenFile = Some(picked.file)
        showDiff(picked.file)
    )
    private var listingChanges = false
    private val allow = CheckBox("Allow tests (they run the code of the task)")
    allow.setOnAction(_ =>
      val on = allow.isSelected
      setting("allow tests")(_.copy(allowTests = on))
    )
    private val checkWords = Ui.label("", "wrap")
    checkWords.setAccessibleText("Last check")
    private val passport = TextArea()
    passport.setEditable(false)
    passport.setWrapText(true)
    passport.setAccessibleText("Criteria")
    VBox.setVgrow(passport, Priority.ALWAYS)
    private val preview = Ui.label("", "wrap")
    preview.setAccessibleText("Preview")
    private val openCopy = Ui.button("Open working copy")(shown.flatMap(_.copy).foreach(hands.openCopy))
    private val tabs = TabPane(
      Tab("Requirements", VBox(8, requirements)),
      Tab("Changes", VBox(8, changesNote, changes, Ui.row(Ui.space(), openInIde), diff.pane)),
      Tab(
        "Checks",
        VBox(8, allow, checkWords, Ui.label("Criteria of the task (Feature Passport)", "field-label"), passport)
      ),
      Tab("Preview", VBox(8, preview, openCopy))
    )
    tabs.getTabs.forEach { tab =>
      tab.setClosable(false)
      tab.getContent.asInstanceOf[VBox].setPadding(Insets(10))
    }
    tabs.setPrefWidth(460)
    // A tab chosen again reads again: the working copy may have changed meanwhile.
    tabs.getSelectionModel.selectedItemProperty.addListener((_, _, picked) =>
      Option(picked).foreach(tab => loaded -= tab.getText)
      shown.foreach(load)
    )

    val node: BorderPane = BorderPane(centre, top, tabs, null, left)
    node.getStyleClass.add("ai-screen")
    node.setAccessibleText("AI screen")

    /** A local task from the person's message; it starts at once. */
    def startTask(text: String): Unit =
      val chosen = Option(newLevel.getValue).getOrElse(levels.level)
      Try(Pipeline.local(text, level = chosen)) match
        case Failure(problem) => say(Pipeline.said(problem))
        case Success(run)     =>
          if keepLevel.isSelected then
            saver.execute(() =>
              Try(levels.keep(chosen)).failed.foreach(problem =>
                Platform.runLater(() => say("The level of the project is not kept: " + InBackground.message(problem)))
              )
            )
          asking.clear()
          showNew(false)
          keep(run)
          drive(run)

    /** The run as saved when another view (the AI screen, the pipeline window) went on with it meanwhile: a message or
      * a setting goes onto that, so the save does not put an older state back.
      */
    private def latest(run: Run): Run = if store.moved(run) then store.find(run.id).getOrElse(run) else run

    /** A change the person makes while a stage may work: kept, and taken by the stage that works at its next step. */
    private def setting(what: String)(edit: Run => Run): Unit =
      shown.foreach { run =>
        Pipeline.wish(root, run, what, edit)
        if Pipeline.underWay(run) then show(edit(run)) else keep(edit(latest(run)))
      }

    /** A decision of the person, then the stages go on. */
    /** True when the decision was taken; a refused one leaves what the person wrote for another try. */
    private def act(decide: Run => Run): Unit =
      acted(decide)
      ()

    private def acted(decide: Run => Run): Boolean =
      shown.exists { run =>
        if Pipeline.underWay(run) then
          say("Wait until the stage ends, or press Stop")
          false
        else if store.moved(run) then
          store.find(run.id).foreach(show)
          say("The task changed in another window: here it is as it is now. Decide again")
          false
        else
          Try(decide(run)) match
            case Failure(problem) =>
              say(Pipeline.said(problem))
              false
            case Success(next) =>
              say("")
              keep(next)
              drive(next)
              true
      }

    private def keep(run: Run): Unit =
      if closed then return
      saver.execute(() =>
        Try(store.save(run)).failed.foreach(problem =>
          Platform.runLater(() => say("Not saved: " + InBackground.message(problem)))
        )
      )
      show(run)

    private def drive(run: Run): Unit =
      // Go on with a run another view moved on meanwhile would run and save an older state: it is shown as it is.
      if !closed && !Pipeline.underWay(run) && store.moved(run) then
        store.find(run.id).foreach(show)
        say("The task changed in another window: here it is as it is now. Go on again if it should")
      else if !closed && !Pipeline.underWay(run) && !run.archived then
        val flag = AtomicBoolean(false)
        stops += run.id -> flag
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
              case Success(last) =>
                arrived(last)
                if shown.exists(_.id == last.id) then
                  say(last.waiting.fold(if flag.get then "Stopped" else "")(step =>
                    step.stage.title + " waits for you"
                  ))
              case Failure(problem) => say(InBackground.message(problem))
          }
        )
        shown.filter(_.id == run.id).foreach(show)

    /** A change of a run: shown when it is the one on screen, else only its row is brought up to date. */
    private def arrived(next: Run): Unit =
      if !closed then
        if shown.forall(_.id == next.id) then show(next) else list(steer(next))

    /** Puts the run in the list it belongs to, active or finished. */
    private def list(run: Run): Unit =
      listing = true
      try
        Vector(active, finished).foreach(_.getItems.removeIf(_.id == run.id))
        val into = if run.archived then finished else active
        into.getItems.add(0, run)
        if shown.exists(_.id == run.id) then
          Vector(active, finished).foreach(_.getSelectionModel.clearSelection())
          into.getSelectionModel.select(run)
      finally listing = false

    private def stage(run: Run, step: Pipeline.Step): Node =
      val deciding = step.status == Status.Waiting && run.questions.exists(_.stage == step.stage)
      val card = VBox(
        2,
        Ui.label(step.stage.title, "window-title"),
        Ui.label(word(step.status) + (if deciding then ": a question" else ""), "muted")
      )
      card.getStyleClass.add("workflow-step")
      step.status match
        case Status.Passed  => card.getStyleClass.add("workflow-passed")
        case Status.Failed  => card.getStyleClass.add("workflow-failed")
        case Status.Waiting => card.getStyleClass.add("workflow-waiting")
        case Status.Running => card.getStyleClass.add("workflow-running")
        case Status.Pending => ()
      card.setAccessibleText(s"Stage ${step.stage.title}, ${word(step.status)}")
      card.setUserData(step.stage)
      Tooltip.install(card, Tooltip(step.stage.about + (if step.words.isEmpty then "" else "\n" + step.words)))
      card

    private def show(run: Run): Unit =
      val now = steer(run)
      val other = !shown.exists(_.id == now.id)
      shown = Some(now)
      list(now)
      empty.setVisible(false)
      empty.setManaged(false)
      title.setText(Ui.shown(now.title + (if now.local then "" else s" (GitHub issue, branch ${now.branch})")))
      leveling = true
      level.setValue(now.control)
      leveling = false
      level.setDisable(now.archived)
      stages.getChildren.setAll(now.steps.zipWithIndex.flatMap((step, at) =>
        Option.when(at > 0)(Ui.label("→", "workflow-arrow"): Node).toVector :+ stage(now, step)
      ).asJava)
      dialog(now)
      questions(now)
      val busy = Pipeline.underWay(now)
      val waiting = now.waiting.filter(_ => !busy)
      val failed = now.current.filter(step => step.status == Status.Failed && !busy)
      val decide = waiting.orElse(failed)
      val questioning = decide.exists(step => now.questions.exists(_.stage == step.stage))
      val starting = now.waitsToStart.filter(step => !busy && !step.stage.waitsBefore)
      val ready = waiting.exists(_.stage == Stage.Apply) && now.draft.nonEmpty
      val finishing = Pipeline.unpublished(now)
      gate.setVisible(decide.nonEmpty)
      gate.setManaged(decide.nonEmpty)
      decide.foreach { step =>
        waitsLabel.setText(Ui.shown(
          if step.status == Status.Failed then s"${step.stage.title} failed: ${step.words}"
          else if questioning then s"${step.stage.title} waits for your answers to its questions"
          else if starting.nonEmpty then
            s"${step.stage.title} waits for your approval to start (step by step): it has not begun. " +
              step.stage.about.capitalize
          else if step.stage.waitsBefore then s"${step.stage.title} waits for your approval before it starts"
          else if step.stage == Stage.Propose then
            "Propose waits for you: read the requirements (right, Requirements) and accept them, have them done " +
              "again, or ask the AI to fix them"
          else if ready then
            "Apply waits for you: the checks passed and the work is committed locally, nothing is pushed. " +
              PipelineWork.publishes(now) + "; or finish without publishing"
          else s"${step.stage.title} waits for you: accept it, have it done again, or ask the AI to fix it"
        ))
        approve.setText(
          if finishing then Ui.shown("Finish without publishing…")
          else if starting.nonEmpty then s"Start ${step.stage.title.toLowerCase}"
          else if step.stage == Stage.Propose then "Accept requirements"
          else "Approve"
        )
        approve.setDisable(step.status != Status.Waiting || questioning)
        redo.setDisable(step.stage.waitsBefore && step.status != Status.Failed || starting.nonEmpty)
      }
      publish.setVisible(ready)
      publish.setManaged(ready)
      val failedApply =
        failed.exists(_.stage == Stage.Apply) && now.copy.nonEmpty && now.step(Stage.Apply).files.nonEmpty
      checks.setVisible(failedApply)
      checks.setManaged(failedApply)
      checks.setDisable(!now.allowTests || now.step(Stage.Apply).open.nonEmpty)
      val fixable = decide.exists(step => !step.stage.waitsBefore) && starting.isEmpty
      fix.setVisible(fixable)
      fix.setManaged(fixable)
      send.setDisable(busy)
      stop.setDisable(!busy)
      go.setDisable(busy || now.archived || now.current.forall(_.status != Status.Pending))
      progress.setText(Ui.shown(
        (if busy then "Working… " else "") +
          now.journal.lastOption.fold("")(one =>
            s"${FlightRecorder.when(FlightRecorder.Event(one.time, "", ""))} ${one.stage}: ${one.text}"
          )
      ))
      allow.setSelected(now.allowTests)
      allow.setDisable(now.archived)
      if other then
        chosenFile = None
        diffText = ""
        diff.show("", false)
      load(now)

    // What the tabs last read, so that a progress note does not make them read again.
    private var loaded = Map.empty[String, Any]

    /** Reads what the chosen tab shows, in the background, when the run changed in a way that matters to it. */
    private def load(run: Run): Unit =
      val tab = Option(tabs.getSelectionModel.getSelectedItem).map(_.getText).getOrElse("")
      val key = (run.id, run.steps.map(s => (s.status, s.files.size)), run.draft, run.copy, run.decisions, run.archived)
      if !loaded.get(tab).contains(key) then
        loaded += tab -> key
        def fresh = shown.exists(_.id == run.id) && loaded.get(tab).contains(key)
        tab match
          case "Requirements" =>
            InBackground(requirementsText(run)) {
              case Success(text) if fresh    => requirements.setText(text)
              case Failure(problem) if fresh => requirements.setText(InBackground.message(problem))
              case _                         => ()
            }
          case "Changes" =>
            InBackground(changed(run)) {
              case Success(found) if fresh =>
                found match
                  case Left(why) =>
                    changesNote.setText(why)
                    changes.getItems.clear()
                  case Right(files) =>
                    changesNote.setText(
                      if files.isEmpty then "The working copy has no changes yet"
                      else s"${files.size} files differ from where the task began; click one for its changes"
                    )
                    listingChanges = true
                    try
                      changes.getItems.setAll(files.asJava)
                      files.find(one => chosenFile.contains(one.file)).foreach(changes.getSelectionModel.select)
                    finally listingChanges = false
                    chosenFile.filter(file => files.exists(_.file == file)).foreach(showDiff)
                openInIde.setDisable(chosenFile.isEmpty || run.copy.isEmpty)
              case Failure(problem) if fresh => changesNote.setText(InBackground.message(problem))
              case _                         => ()
            }
          case "Checks" =>
            checkWords.setText(Ui.shown(checkSummary(run)))
            InBackground(criteria(run)) {
              case Success(text) if fresh    => passport.setText(text)
              case Failure(problem) if fresh => passport.setText("Unknown: " + InBackground.message(problem))
              case _                         => ()
            }
          case _ =>
            preview.setText(Ui.shown(previewText(run)))
            openCopy.setDisable(run.copy.forall(copy => !Files.isDirectory(copy)))

    // Which diff was asked for last: a late answer for another task or file is dropped.
    private var diffAsked = 0
    private def showDiff(file: String): Unit =
      for run <- shown; copy <- run.copy do
        openInIde.setDisable(false)
        diffAsked += 1
        val asked = diffAsked
        def current = asked == diffAsked && chosenFile.contains(file) && shown.exists(_.id == run.id)
        InBackground(TaskChanges.diff(copy, run.base, file)) {
          case Success(Right(text)) if current =>
            diffText = text
            diff.show(if text.isBlank then "No text changes" else text)
          case Success(Left(why)) if current =>
            diffText = ""
            diff.show(why, false)
          case Failure(problem) if current => diff.show(InBackground.message(problem), false)
          case _                           => ()
        }

    /** Kept shut down when the window closes or the project changes. */
    def close(): Unit =
      closed = true
      saver.shutdown()
      stops.values.foreach(_.set(true))

    /** Brought up to date when the person comes back to AI mode: tasks made elsewhere (`/task`, the Issue to Pull
      * Request window) are listed, the task on screen is read again when another view moved it, and the tabs read the
      * working copy again, which may have been edited in IDE mode.
      */
    def refresh(): Unit =
      loaded = Map.empty
      reread()

    // The tasks of the project, newest first; the first active one is shown.
    private def reread(): Unit =
      InBackground(store.runs -> store.archived) {
        case Success((runs, archived)) if !closed =>
          listing = true
          try
            active.getItems.setAll(runs.asJava)
            finished.getItems.setAll(archived.asJava)
          finally listing = false
          shown match
            case None      => runs.headOption.orElse(archived.headOption).foreach(show)
            case Some(now) =>
              val saved = (runs ++ archived).find(_.id == now.id).filter(_ =>
                !Pipeline.underWay(now) && store.moved(now)
              )
              show(saved.getOrElse(now))
        case Failure(problem) => say(InBackground.message(problem))
        case _                => ()
      }
    reread()
    gate.setVisible(false)
    gate.setManaged(false)
    fix.setVisible(false)
    fix.setManaged(false)
    publish.setVisible(false)
    publish.setManaged(false)
    checks.setVisible(false)
    checks.setManaged(false)
    stop.setDisable(true)
    go.setDisable(true)
    openInIde.setDisable(true)
    questionsBox.setVisible(false)
    questionsBox.setManaged(false)

  /** A chooser of the level of control. */
  private[forge] def levelChooser(name: String): ComboBox[Control] =
    val box = ComboBox[Control]()
    box.getItems.setAll(Control.values*)
    def cell = new ListCell[Control]:
      override def updateItem(item: Control, empty: Boolean): Unit =
        super.updateItem(item, empty)
        setText(if empty || item == null then null else item.title)
    box.setCellFactory(_ => cell)
    box.setButtonCell(cell)
    box.setAccessibleText(name)
    box.setTooltip(Tooltip(Control.values.map(one => s"${one.title}: ${one.about}").mkString("\n")))
    box

  /** The stages of a level as the person reads them before the task starts. */
  def planText(level: Control): String =
    (Vector(s"${level.title}: ${level.about}.") ++
      Pipeline.plan(level).map((stage, how) => s"${stage.title}: $how")).mkString("\n")

  /** What the Requirements tab says: the requirements document of the working copy and the decisions. */
  def requirementsText(run: Run): String =
    val file = run.folder + "/requirements.md"
    val document = run.copy match
      case None if run.archived => s"The working copy is put away; the requirements are in the branch ${run.branch}."
      case None                 => "No working copy yet: explore makes it, propose writes " + file
      case Some(copy)           =>
        val path = copy.resolve(file)
        if Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) then
          val text = Files.readString(path, UTF_8)
          val (found, problems) = Specs.parse(file, text)
          s"$file: ${found.size} requirements, ${found.map(_.criteria.size).sum} criteria" +
            (if problems.isEmpty then "" else s", ${problems.size} problems of numbering") + "\n\n" + text
        else if run.local then s"No requirements yet: propose writes $file"
        else s"This task comes from a GitHub issue: its stages write spec.md, not $file"
    val decided =
      if run.decisions.isEmpty then "No questions were asked."
      else
        run.decisions.map(one =>
          s"${one.id}. ${one.question}\n   " +
            (if one.open then "Not answered yet"
             else if one.assumed then "Assumed: " + one.answer
             else "Decided: " + one.answer)
        ).mkString("\n")
    document + "\n\nDecisions\n" + decided

  private def changed(run: Run): Either[String, Vector[TaskChanges.Change]] =
    run.copy.filter(copy => Files.isDirectory(copy)) match
      case None =>
        Left(
          if run.archived then s"The working copy is put away; the work is in the branch ${run.branch}."
          else "No working copy yet: explore makes it."
        )
      case Some(copy) => TaskChanges.list(copy, run.base, run.steps.flatMap(_.files).toSet)

  /** The state of apply's checks, in words: what ran, on which commit, and what is not known. */
  def checkSummary(run: Run): String =
    val apply = run.step(Stage.Apply)
    val tests = if run.allowTests then "Tests are allowed." else "Tests are not allowed, so no check runs."
    val last = apply.status match
      case Status.Pending if apply.attempts == 0 => "Apply has not run: no check has run yet."
      case Status.Pending | Status.Running       => "Apply works now: the result is not known yet."
      case _ if apply.words.isEmpty              => "Apply: " + word(apply.status) + "."
      case _                                     => s"Apply (${word(apply.status)}): ${apply.words}"
    val draft = if run.draft.nonEmpty then s" Checked commit: ${run.draft.take(7)}." else ""
    s"$tests $last$draft"

  /** The Feature Passport of the task: the state of each criterion of its requirements in the working copy. */
  private def criteria(run: Run): String =
    run.copy.filter(copy => Files.isDirectory(copy)) match
      case None       => "Unknown: there is no working copy to read the criteria from."
      case Some(copy) =>
        Passport.read(Project.scan(copy)).find(_.name == run.branch) match
          case None          => "Unknown: the task has no requirements.md with criteria yet."
          case Some(feature) =>
            Passport.summary(feature) + "\n\n" +
              feature.items.map(item =>
                s"${item.criterion.id} ${item.criterion.text}\n   ${item.state.title}: ${item.why}"
              )
                .mkString("\n")

  /** What the Preview tab can honestly say. */
  def previewText(run: Run): String =
    val where = run.copy.filter(copy => Files.isDirectory(copy)).fold(
      "There is no working copy to run."
    )(copy => s"The working copy is $copy (branch ${run.branch}).")
    "aivrelon has no preview of the running app for a task yet: whether the feature works in the app is unknown " +
      "until you run it. " + where + " Open working copy opens it as the project, where Run starts it."
