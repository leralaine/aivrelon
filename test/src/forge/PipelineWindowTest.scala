package forge

import java.nio.file.Files
import javafx.scene.control.{Button, CheckBox, ComboBox, Label, TextArea}
import javafx.scene.layout.VBox
import Pipeline.{Outcome, Progress, Run, Stage}

/** The window of the issue-to-PR pipeline with stand-ins for GitHub and the AI. */
class PipelineWindowTest extends UiSuite:
  private val seven = Issue(7, "Count to three", "app.txt must say three", "ann", "https://github.com/o/r/issues/7")

  private final class Played extends PipelineWindow.Hands:
    @volatile var done = Vector.empty[(Stage, Int)]
    @volatile var merged = 0
    def repo = "o/r"
    def issues() = Vector(seven)
    def issue(number: Int) = seven.copy(comments = Vector(ReviewComment("bob", "me too", "t")))
    def work(stopped: () => Boolean) = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome =
        val open = progress.now.step(stage).open
        done :+= stage -> open.size
        progress.keep(run => Pipeline.answered(run, stage, open.map(_.id -> ("done", true)).toMap))
        // Apply first commits locally and waits for Publish; after Publish it opens the pull request.
        val publishing = stage == Stage.Apply && progress.now.publish
        if publishing then progress.keep(_.copy(pull = 9, pullUrl = "https://github.com/o/r/pull/9", draft = ""))
        else if stage == Stage.Apply then progress.keep(_.copy(draft = "abc1234"))
        Outcome(
          None,
          stage.title + " done",
          Vector(s"specs/issue-7/${stage.title.toLowerCase}.md"),
          waits = stage == Stage.Apply && !publishing
        )
    def refresh(run: Run) = Right(run)
    def merge(run: Run) =
      merged += 1
      Right(run)

  private def card(view: VBox, stage: Stage) =
    nodes(view).collectFirst { case box: VBox if box.getUserData == stage => box }.get
  private def classes(view: VBox, stage: Stage) = on(card(view, stage).getStyleClass.toArray.toVector)

  /** What the stage that waits asks; read on the thread of the window, as in `waitFor`. */
  private def gate(view: VBox) = nodes(view).collectFirst {
    case label: Label
        if label.getStyleClass.contains("window-title") && label.getText.contains("wait") &&
          label.getParent.isVisible => label.getText
  }.getOrElse("")
  private def disabled(view: VBox, title: String) =
    on(nodes(view).collectFirst { case found: Button if found.getText == Ui.shown(title) => found.isDisabled }.get)

  test("an issue runs stage by stage: remarks are answered, switches hold, merging asks and archive puts it away") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val hands = Played()
    var questions = Vector.empty[PipelineWindow.Question]
    val view = on(PipelineWindow.content(root, hands, question => { questions :+= question; true }))
    shown(view)
    press(view, "Load issues")
    waitFor("the issues are read")(nodes(view).collectFirst {
      case box: ComboBox[?] if box.getAccessibleText == "Issue" =>
        box.getValue != null
    }.contains(true))
    assertEquals(
      on(nodes(view).collectFirst {
        case f: javafx.scene.control.TextField
            if f.getAccessibleText == "Branch" => f.getText
      }),
      Some("issue-7")
    )
    press(view, "Start")
    waitFor("propose waits")(gate(view).startsWith("Propose waits for you"))
    assert(classes(view, Stage.Explore).contains("workflow-passed"))
    assert(classes(view, Stage.Propose).contains("workflow-waiting"))
    assertEquals(hands.done, Vector(Stage.Explore -> 0, Stage.Propose -> 0))

    press(view, "Remarks…")
    on(nodes(view).collectFirst { case area: TextArea if area.getAccessibleText == "Remarks" => area }.get
      .setText("Name the test\n\nKeep the old file\n"))
    press(view, "Send remarks")
    waitFor("propose answered the remarks")(hands.done.size == 3 && gate(view).startsWith("Propose waits"))
    assertEquals(hands.done.last, Stage.Propose -> 2)
    val detail = on(nodes(view).collectFirst {
      case area: TextArea if area.getAccessibleText == "What the stage did" =>
        area.getText
    }.get)
    assert(detail.contains("1. (person) Name the test\n   fixed: done"), detail)

    // Archive is made to wait: the switch holds through the stages.
    on(nodes(view).collectFirst {
      case box: CheckBox if box.getAccessibleText.startsWith("Archive:") => box
    }.get.fire())
    press(view, "Approve")
    waitFor("apply waits for Publish")(gate(view).contains("Publish pushes it"))
    assert(disabled(view, "Merge…"), "nothing is pushed yet")
    assert(on(nodes(view).collectFirst { case b: Button if b.getText == "Publish" => b.isVisible }.contains(true)))
    press(view, "Publish")
    waitFor("apply waits with the pull request")(
      gate(view).startsWith("Apply waits for you") && !gate(view).contains("Publish")
    )
    assert(!disabled(view, "Merge…"))
    press(view, "Merge…")
    waitFor("merged")(hands.merged == 1)
    assert(questions.head.words.contains("Merge pull request #9"), questions.head.words)
    assertEquals((questions.head.headline, questions.head.action), ("Merge the pull request?", "Merge"))
    press(view, "Approve")
    waitFor("archive waits before it starts")(gate(view).startsWith("Archive waits for your approval"))
    assert(disabled(view, "Redo"))
    assert(!hands.done.exists(_._1 == Stage.Archive))
    press(view, "Approve")
    waitFor("archived")(Pipeline.Store(root).archived.nonEmpty)
    assertEquals(Pipeline.Store(root).runs, Vector.empty)
    assert(Pipeline.Store(root).archived.head.archived)
    assertEquals(
      hands.done.map(_._1),
      Vector(Stage.Explore, Stage.Propose, Stage.Propose, Stage.Apply, Stage.Apply, Stage.Archive)
    )
  }

  test("with a checked draft waiting, approving is finishing without publishing and asks first") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val hands = Played()
    val proposed = Pipeline.drive(Pipeline.create(seven, "o/r"), hands.work(() => false), _ => ())
    val waiting = Pipeline.drive(Pipeline.approve(proposed, Stage.Propose), hands.work(() => false), _ => ())
    assert(Pipeline.unpublished(waiting))
    Pipeline.Store(root).save(waiting)
    var questions = Vector.empty[PipelineWindow.Question]
    var answer = false
    val view = on(PipelineWindow.content(root, hands, question => { questions :+= question; answer }))
    shown(view)
    waitFor("apply waits for Publish")(gate(view).contains("finish without publishing"))
    val primary = on(nodes(view).collectFirst {
      case b: Button if b.getText == "Finish without publishing…" => b.getStyleClass.contains("primary-button")
    })
    assertEquals(primary, Some(false), "the label says what approving does, and Publish is the one primary button")
    press(view, "Finish without publishing…")
    waitFor("asked")(questions.nonEmpty)
    assert(questions.head.words.contains("Commit abc1234 is not pushed"), questions.head.words)
    assert(questions.head.words.contains("local branch issue-7"), questions.head.words)
    assertEquals(
      (questions.head.headline, questions.head.action, questions.head.danger),
      ("Finish without publishing?", "Finish", false),
      "the dialog names finishing, not merging"
    )
    assert(gate(view).contains("finish without publishing"), "a no leaves it waiting")
    assertEquals(Pipeline.Store(root).runs.head.step(Stage.Apply).status, Pipeline.Status.Waiting)
    answer = true
    press(view, "Finish without publishing…")
    waitFor("archived")(Pipeline.Store(root).archived.nonEmpty)
    assert(Pipeline.Store(root).archived.head.journal.exists(_.text == "approved without publishing abc1234"))
  }

  test("Run checks shows for an apply that failed with work in its copy and waits for Allow tests") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val hands = Played()
    val proposed = Pipeline.drive(Pipeline.create(seven, "o/r"), hands.work(() => false), _ => ())
    val applied = Pipeline.drive(Pipeline.approve(proposed, Stage.Propose), hands.work(() => false), _ => ())
    val failed = Pipeline.finished(
      applied.copy(copy = Some(root), draft = ""),
      Stage.Apply,
      Some("Checks were not run"),
      "",
      Vector("src/app.txt")
    )
    Pipeline.Store(root).save(failed)
    val view = on(PipelineWindow.content(root, hands, _ => true))
    shown(view)
    // Read on the thread of the window, as `waitFor` does.
    def button = nodes(view).collectFirst { case b: Button if b.getText == "Run checks" => (b.isVisible, b.isDisabled) }
    waitFor("apply failed")(nodes(view).exists {
      case label: Label => label.getText.startsWith("Apply failed: Checks were not run") && label.getParent.isVisible
      case _            => false
    })
    assertEquals(on(button), Some(true -> true), "shown, but tests are not allowed yet")
    on(nodes(view).collectFirst { case box: CheckBox if box.getText.startsWith("Allow tests") => box }.get.fire())
    waitFor("enabled")(button.contains(true -> false))
    press(view, "Run checks")
    waitFor("apply checked again")(hands.done.count(_._1 == Stage.Apply) == 2)
    assert(Pipeline.Store(root).runs.head.journal.exists(_.text.contains("run the checks without a new answer")))
  }

  // spec: aivrelon-180/AC-2.1
  // spec: aivrelon-180/AC-3.1
  test("a weaker check shows its diff beside the criterion, test files apart from code, and Allow weaker checks asks") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val hands = Played()
    val proposed = Pipeline.drive(Pipeline.create(seven, "o/r"), hands.work(() => false), _ => ())
    val applied = Pipeline.drive(Pipeline.approve(proposed, Stage.Propose), hands.work(() => false), _ => ())
    val weak = Guards.Weakening(
      "pay/AC-1.1",
      "It counts to three",
      "test/PayTest.scala",
      Guards.Weaker.Assertion,
      "assertEquals(got, 3)",
      "     val got = App.count()\n-    assertEquals(got, 3)"
    )
    val deciding = Pipeline.wrote(
      applied.copy(draft = "", guards = applied.guards.copy(decision = Vector(weak))),
      Stage.Apply,
      Vector("src/App.scala", "test/PayTest.scala")
    )
    Pipeline.Store(root).save(deciding)
    var questions = Vector.empty[PipelineWindow.Question]
    val view = on(PipelineWindow.content(root, hands, question => { questions :+= question; true }))
    shown(view)
    waitFor("apply needs a decision")(nodes(view).exists {
      case label: Label => label.getText.startsWith("Apply needs your decision") && label.getParent.isVisible
      case _            => false
    })
    val detail = on(nodes(view).collectFirst {
      case area: TextArea if area.getAccessibleText == "What the stage did" => area.getText
    }.get)
    assert(detail.contains("Code: src/App.scala\nTests: test/PayTest.scala"), detail)
    assert(
      detail.contains("pay/AC-1.1: It counts to three\n  test/PayTest.scala: assertion removed: assertEquals(got, 3)"),
      detail
    )
    assert(detail.contains("-    assertEquals(got, 3)"), detail)
    assert(disabled(view, "Approve"), "approving is not the way past a weaker check")
    press(view, "Allow weaker checks")
    waitFor("apply goes on")(hands.done.count(_._1 == Stage.Apply) == 2)
    assertEquals((questions.head.headline, questions.head.danger), ("Allow the weaker checks?", true))
    assert(questions.head.words.contains("assertion removed"), questions.head.words)
    assert(Pipeline.Store(root).runs.head.journal.exists(_.text.startsWith("a person allowed weaker checks")))
  }

  test("runs saved before are shown again when the window opens") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val store = Pipeline.Store(root)
    store.save(Pipeline.drive(Pipeline.create(seven, "o/r"), Played().work(() => false), _ => ()))
    val view = on(PipelineWindow.content(root, Played(), _ => false))
    shown(view)
    waitFor("the run is shown")(gate(view).startsWith("Propose waits for you"))
    assert(disabled(view, "Merge…"), "no pull request yet")
  }

  /** Explore of a local task asks one question; every stage just works. No GitHub is ever asked. */
  private final class Local extends PipelineWindow.Hands:
    @volatile var done = Vector.empty[Stage]
    def repo = throw IllegalStateException("a local task never asks for GitHub")
    def issues() = throw IllegalStateException("a local task never asks for GitHub")
    def issue(number: Int) = throw IllegalStateException("a local task never asks for GitHub")
    def work(stopped: () => Boolean) = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome =
        done :+= stage
        if stage == Stage.Explore && progress.now.decisions.isEmpty then
          progress.keep(Pipeline.ask(_, stage, Vector("Words or digits?" -> Vector("Words", "Digits"))))
        Outcome(None, stage.title + " done")
    def refresh(run: Run) = Right(run)
    def merge(run: Run) = Right(run)

  private def field(view: VBox, name: String) =
    nodes(view).collectFirst { case f: javafx.scene.control.TextField if f.getAccessibleText == name => f }.get
  private def dialog(view: VBox) =
    nodes(view).collectFirst { case area: TextArea if area.getAccessibleText == "Dialog" => area.getText }.get

  test("a task from a message: its question waits for an answer, the dialog shows it all, a message joins it") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val hands = Local()
    val view = on(PipelineWindow.content(root, hands, _ => true))
    shown(view)
    press(view, "Start task")
    waitFor("an empty task is refused")(nodes(view).exists {
      case label: Label => label.getText == "Write what the task should do first"
      case _            => false
    })
    on(field(view, "Task").setText("Count to three"))
    press(view, "Start task")
    waitFor("explore asks")(gate(view).startsWith("Explore waits for your answers: the AI asked 1 question"))
    assert(disabled(view, "Approve"), "a stage with an open question cannot be approved")
    assert(
      on(dialog(view)).contains("You: Count to three\n\nAI: Question 1: Words or digits?\nOptions: Words · Digits")
    )
    press(view, "Words")
    waitFor("propose waits")(gate(view).startsWith("Propose waits for you"))
    assertEquals(hands.done, Vector(Stage.Explore, Stage.Propose))
    assert(on(dialog(view)).contains("You: Answer to question 1 (Words or digits?): Words"), on(dialog(view)))
    on(field(view, "Message").setText("Keep it short"))
    press(view, "Send")
    waitFor("the message is kept")(Pipeline.Store(root).runs.headOption.exists(_.chat.lastOption.exists(_.text ==
      "Keep it short")))
    val kept = Pipeline.Store(root).runs.head
    assert(kept.local && kept.decisions.map(_.answer) == Vector("Words"))
    assert(on(dialog(view)).endsWith("You: Keep it short"))
  }

  test("a task handed to an open window, or to a new one, starts there") {
    val root = Files.createTempDirectory("aivrelon-pipeline-window").toRealPath()
    val first = Local()
    val view = on(PipelineWindow.content(root, first, _ => true, start = Some("Count to three")))
    shown(view)
    waitFor("the task of the opening starts")(gate(view).startsWith("Explore waits for your answers"))
    assert(on(PipelineWindow.startTask(view, "Count to four")))
    waitFor("the second task starts in the same window")(Pipeline.Store(root).runs.size == 2 &&
      gate(view).startsWith("Explore waits"))
    assertEquals(Pipeline.Store(root).runs.map(_.title).toSet, Set("Count to three", "Count to four"))
    assert(!on(PipelineWindow.startTask(VBox(), "x")), "not a pipeline window")
  }

  /** The stand-in with a scope to show before the first run. */
  private final class Scoped(inner: Played) extends PipelineWindow.Hands:
    @volatile var yes = 0
    def repo = inner.repo
    def issues() = inner.issues()
    def issue(number: Int) = inner.issue(number)
    def work(stopped: () => Boolean) = inner.work(stopped)
    def refresh(run: Run) = inner.refresh(run)
    def merge(run: Run) = inner.merge(run)
    override def scope() = Some(PipelineWindow.ScopeQuestion(
      RunScope.Scope(java.nio.file.Path.of("/work")),
      Vector("Folder: the working copy", "Sandbox: none (test)"),
      sandboxed = false
    ))
    override def accepted(): Unit = yes += 1

  // spec: aivrelon-178/AC-1.1
  test(
    "allowing tests shows what the checks may do first; yes keeps the scope in the run, no keeps tests off, off forgets it"
  ) {
    val root = Files.createTempDirectory("aivrelon-pipeline-scope").toRealPath()
    val hands = Scoped(Played())
    var answer = false
    var questions = Vector.empty[PipelineWindow.Question]
    val view = on(PipelineWindow.content(root, hands, question => { questions :+= question; answer }))
    shown(view)
    press(view, "Load issues")
    waitFor("the issues are read")(nodes(view).collectFirst {
      case box: ComboBox[?] if box.getAccessibleText == "Issue" => box.getValue != null
    }.contains(true))
    press(view, "Start")
    waitFor("propose waits")(gate(view).startsWith("Propose waits for you"))
    def allow = nodes(view).collectFirst { case box: CheckBox if box.getText.startsWith("Allow tests") => box }.get
    on(allow.fire())
    assertEquals(questions.map(_.headline), Vector("What the checks of this task may do"))
    assert(questions.head.danger && questions.head.action == "Allow without a sandbox", questions.head.toString)
    assert(questions.head.words.contains("Sandbox: none (test)"), questions.head.words)
    assert(!on(allow.isSelected))
    assert(!Pipeline.Store(root).runs.head.allowTests)
    answer = true
    on(allow.fire())
    waitFor("the scope is kept")(Pipeline.Store(root).runs.head.scope.nonEmpty)
    val kept = Pipeline.Store(root).runs.head
    assert(kept.allowTests && on(allow.isSelected))
    assertEquals(kept.scope.map(_.folder), Some(java.nio.file.Path.of("/work")))
    assertEquals(hands.yes, 1)
    // Off forgets it: on again shows the scope as it is now (a check recipe may have changed meanwhile).
    on(allow.fire())
    waitFor("the scope is forgotten")(Pipeline.Store(root).runs.head.scope.isEmpty)
    on(allow.fire())
    assertEquals(questions.size, 3)
    waitFor("the scope is kept again")(Pipeline.Store(root).runs.head.scope.nonEmpty)
    assertEquals(hands.yes, 2)
  }
