package forge

import java.nio.file.Files
import Pipeline.{Outcome, Progress, Remark, Run, Stage, Status}

/** The rules of the issue-to-PR pipeline, without Git, GitHub or an AI. */
class PipelineTest extends munit.FunSuite:
  private val issue =
    Issue(7, "Crash on save", "It crashes when the disk is full", "ann", "https://github.com/o/r/issues/7")

  /** Does every stage at once; answers each open remark when `answering` says so. */
  private final class Done(answering: Remark => Option[(String, Boolean)] = one => Some("done" -> true))
      extends Pipeline.Work:
    var stages = Vector.empty[Stage]
    def perform(stage: Stage, progress: Progress): Outcome =
      stages :+= stage
      val open = progress.now.step(stage).open
      progress.keep(Pipeline.answered(_, stage, open.flatMap(one => answering(one).map(one.id -> _)).toMap))
      Outcome(None, stage.title + " done", Vector(s"specs/issue-7/${stage.title.toLowerCase}.md"))

  private def statuses(run: Run) = run.steps.map(_.status)

  test("explore and archive are trusted, propose and apply wait for the person") {
    val run = Pipeline.create(issue, "o/r")
    assertEquals(run.branch, "issue-7")
    assertEquals(run.folder, "specs/issue-7")
    assertEquals(run.steps.map(_.trusted), Vector(true, false, false, true))
    intercept[IllegalArgumentException](Pipeline.create(issue, "o/r", branch = "-x"))
    intercept[IllegalArgumentException](Pipeline.create(issue, "o/r", branch = "a..b"))
  }

  test("a trusted stage goes on, an untrusted one waits, and Approve goes on to the end") {
    val work = Done()
    var saved = Vector.empty[Run]
    var run = Pipeline.drive(Pipeline.create(issue, "o/r"), work, saved :+= _)
    assertEquals(work.stages, Vector(Stage.Explore, Stage.Propose))
    assertEquals(statuses(run), Vector(Status.Passed, Status.Waiting, Status.Pending, Status.Pending))
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose))
    assert(saved.exists(_.step(Stage.Explore).status == Status.Running), "every change is saved at once")
    intercept[IllegalArgumentException](Pipeline.approve(run, Stage.Apply))
    run = Pipeline.drive(Pipeline.approve(run, Stage.Propose), work, _ => ())
    assertEquals(statuses(run), Vector(Status.Passed, Status.Passed, Status.Waiting, Status.Pending))
    run = Pipeline.drive(Pipeline.approve(run, Stage.Apply), work, _ => ())
    assertEquals(statuses(run), Vector.fill(4)(Status.Passed))
    assert(run.archived)
    assertEquals(work.stages, Vector(Stage.Explore, Stage.Propose, Stage.Apply, Stage.Archive))
    intercept[IllegalArgumentException](Pipeline.redo(run, Stage.Apply))
  }

  test("every stage trusted runs to the end by itself; archive waits before it when it is not trusted") {
    val all = Stage.values.foldLeft(Pipeline.create(issue, "o/r"))((run, stage) => Pipeline.trust(run, stage, true))
    assert(Pipeline.drive(all, Done(), _ => ()).archived)
    val careful = Stage.values.foldLeft(Pipeline.create(issue, "o/r"))((run, stage) =>
      Pipeline.trust(run, stage, stage != Stage.Archive)
    )
    val work = Done()
    val waits = Pipeline.drive(careful, work, _ => ())
    assertEquals(waits.waiting.map(_.stage), Some(Stage.Archive))
    assert(!work.stages.contains(Stage.Archive), "archive waits before its work")
    intercept[IllegalArgumentException](Pipeline.redo(waits, Stage.Archive))
    intercept[IllegalArgumentException](Pipeline.remark(waits, Stage.Archive, Vector("no")))
    assert(Pipeline.drive(Pipeline.approve(waits, Stage.Archive), work, _ => ()).archived)
    // A failed archive is tried again with Redo, without asking a second time.
    val broken = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome = Outcome(Some("a file is left"), "")
    val failed = Pipeline.drive(Pipeline.approve(waits, Stage.Archive), broken, _ => ())
    assertEquals(failed.step(Stage.Archive).status, Status.Failed)
    assert(Pipeline.drive(Pipeline.redo(failed, Stage.Archive), work, _ => ()).archived)
  }

  test("Publish is only for an apply that waits with a checked draft; a stage that says it waits, waits") {
    val work = Done()
    val waiting = Pipeline.drive(
      Pipeline.approve(Pipeline.drive(Pipeline.create(issue, "o/r"), work, _ => ()), Stage.Propose),
      work,
      _ => ()
    )
    assertEquals(waiting.waiting.map(_.stage), Some(Stage.Apply))
    intercept[IllegalArgumentException](Pipeline.publish(waiting))
    intercept[IllegalArgumentException](Pipeline.publish(Pipeline.create(issue, "o/r").copy(draft = "abc1234")))
    val ready = waiting.copy(draft = "abc1234")
    intercept[IllegalArgumentException](Pipeline.publish(Pipeline.added(ready, Stage.Apply, Vector(Remark(0, "no")))))
    val published = Pipeline.publish(ready)
    assert(published.publish)
    assertEquals(published.step(Stage.Apply).status, Status.Pending)
    assert(published.journal.last.text.contains("approved publishing abc1234"))
    val back = Pipeline.Store.read(Pipeline.Store.json(published).toString)
    assertEquals((back.publish, back.draft), (true, "abc1234"))
    val old = Pipeline.Store.json(Pipeline.create(issue, "o/r"))
    old.remove("publish")
    old.remove("draft")
    assertEquals(Pipeline.Store.read(old.toString).publish, false)
    old.addProperty("pull", 3)
    assertEquals(Pipeline.Store.read(old.toString).publish, true)

    // A publish that failed (the network, say) keeps publishing allowed; remarks or Redo ask for new work, so the old
    // draft is not pushed in its place.
    val failed =
      Pipeline.finished(published.copy(draft = "abc1234"), Stage.Apply, Some("push failed"), "", Vector.empty)
    assertEquals(failed.step(Stage.Apply).status, Status.Failed)
    val remarked = Pipeline.remark(failed, Stage.Apply, Vector("Say four, not three"))
    assertEquals((remarked.publish, remarked.draft), (true, ""))
    assertEquals(Pipeline.redo(failed, Stage.Apply).draft, "")

    val trusted = Pipeline.trust(waiting, Stage.Apply, true)
    assertEquals(
      Pipeline.finished(trusted, Stage.Apply, None, "w", Vector.empty).step(Stage.Apply).status,
      Status.Passed
    )
    assertEquals(
      Pipeline.finished(trusted, Stage.Apply, None, "w", Vector.empty, waits = true).step(Stage.Apply).status,
      Status.Waiting
    )
  }

  test("Run checks is for an apply that failed with work in its copy, tests allowed and no open remark") {
    val work = Done()
    val waiting = Pipeline.drive(
      Pipeline.approve(Pipeline.drive(Pipeline.create(issue, "o/r"), work, _ => ()), Stage.Propose),
      work,
      _ => ()
    )
    val failed = Pipeline.finished(
      waiting.copy(copy = Some(Files.createTempDirectory("aivrelon-copy"))),
      Stage.Apply,
      Some("Checks were not run"),
      "",
      Vector("src/app.txt")
    )
    assertEquals(failed.step(Stage.Apply).status, Status.Failed)
    val refused = intercept[IllegalArgumentException](Pipeline.check(failed))
    assert(refused.getMessage.contains("Allow tests first"), refused.getMessage)
    val allowed = failed.copy(allowTests = true)
    intercept[IllegalArgumentException](Pipeline.check(allowed.copy(copy = None)))
    intercept[IllegalArgumentException](Pipeline.check(waiting.copy(allowTests = true)))
    intercept[IllegalArgumentException](Pipeline.check(Pipeline.added(allowed, Stage.Apply, Vector(Remark(0, "no")))))
    intercept[IllegalArgumentException](Pipeline.check(allowed.copy(archived = true)))
    val checking = Pipeline.check(allowed)
    assert(checking.recheck)
    assertEquals(checking.step(Stage.Apply).status, Status.Pending)
    assert(checking.journal.last.text.contains("run the checks without a new answer"))
    assert(Pipeline.Store.read(Pipeline.Store.json(checking).toString).recheck)
    val old = Pipeline.Store.json(checking)
    old.remove("recheck")
    assert(!Pipeline.Store.read(old.toString).recheck)
    // Redo and remarks ask for a new answer instead.
    assert(!Pipeline.redo(Pipeline.finished(checking, Stage.Apply, Some("x"), "", Vector.empty), Stage.Apply).recheck)
    assert(!Pipeline.remark(
      Pipeline.finished(checking, Stage.Apply, Some("x"), "", Vector.empty),
      Stage.Apply,
      Vector("Say four")
    ).recheck)
  }

  test("Remarks: the AI must answer and fix each one before the stage may ask again") {
    val waiting = Pipeline.drive(Pipeline.create(issue, "o/r"), Done(), _ => ())
    intercept[IllegalArgumentException](Pipeline.remark(waiting, Stage.Propose, Vector(" ", "")))
    val remarked = Pipeline.remark(waiting, Stage.Propose, Vector("Name the test", "  Keep the old file  "))
    assertEquals(remarked.step(Stage.Propose).status, Status.Pending)
    assertEquals(
      remarked.step(Stage.Propose).remarks.map(r => r.id -> r.text),
      Vector(
        1 -> "Name the test",
        2 -> "Keep the old file"
      )
    )
    val answered = Pipeline.drive(remarked, Done(), _ => ())
    assertEquals(answered.step(Stage.Propose).status, Status.Waiting)
    assert(answered.step(Stage.Propose).remarks.forall(r => r.answer == "done" && r.fixed))
    // A remark left without an answer, or answered but not fixed, fails the stage.
    val half = Done(one => Option.when(one.id == 1)("done" -> true))
    val failed = Pipeline.drive(remarked, half, _ => ())
    assertEquals(failed.step(Stage.Propose).status, Status.Failed)
    assertEquals(failed.step(Stage.Propose).words, "not answered and fixed: remark 2")
    val notFixed = Pipeline.drive(remarked, Done(_ => Some("I would rather not" -> false)), _ => ())
    assertEquals(notFixed.step(Stage.Propose).words, "not answered and fixed: remark 1, remark 2")
    // A failed stage takes remarks too, and Redo drops them all.
    val more = Pipeline.remark(failed, Stage.Propose, Vector("Answer remark 2"))
    assertEquals(more.step(Stage.Propose).remarks.map(_.id), Vector(1, 2, 3))
    val again = Pipeline.redo(failed, Stage.Propose)
    assertEquals((again.step(Stage.Propose).status, again.step(Stage.Propose).remarks), (Status.Pending, Vector.empty))
    assertEquals(again.step(Stage.Propose).attempts, 2)
  }

  test("a stage that throws or reports a problem fails, and Stop leaves the stages not begun") {
    val broken = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome = throw IllegalStateException("disk is full")
    val run = Pipeline.drive(Pipeline.create(issue, "o/r"), broken, _ => ())
    assertEquals(run.step(Stage.Explore).status -> run.step(Stage.Explore).words, Status.Failed -> "disk is full")
    val work = Done()
    val stopped = Pipeline.drive(Pipeline.create(issue, "o/r"), work, _ => (), () => true)
    assertEquals(work.stages, Vector.empty)
    assertEquals(statuses(stopped).toSet, Set(Status.Pending))
  }

  test("remarks of bots reopen apply, once each, and not before apply has worked or after archive") {
    val found = Vector("thread:1" -> Remark(0, "a.scala:3: null here", "codex[bot]", thread = "1", path = "a.scala"))
    val early = Pipeline.drive(Pipeline.create(issue, "o/r"), Done(), _ => ())
    assertEquals(Pipeline.review(early, found), early)
    val waiting =
      Pipeline.drive(Pipeline.approve(early, Stage.Propose), Done(), _ => ()).copy(pull = 9)
    assertEquals(waiting.step(Stage.Apply).status, Status.Waiting)
    val reopened = Pipeline.review(waiting, found)
    assertEquals(reopened.step(Stage.Apply).status, Status.Pending)
    assertEquals(reopened.step(Stage.Apply).open.map(r => r.id -> r.from), Vector(1 -> "codex[bot]"))
    assertEquals(reopened.seen, Set("thread:1"))
    assertEquals(Pipeline.review(reopened, found), reopened)
    // Approved apply is reopened too, while archive has not put the task away.
    val approved = Pipeline.approve(waiting, Stage.Apply)
    assertEquals(Pipeline.review(approved, found).current.map(_.stage), Some(Stage.Apply))
    val archived = Pipeline.drive(approved, Done(), _ => ())
    assert(archived.archived)
    assertEquals(Pipeline.review(archived, found), archived)
  }

  test("merging is refused without a pull request, with an open remark, before apply ends or with a failed check") {
    val pull = PullRequest(9, "Crash on save", "me", "issue-7", "main", "u", false, false, "abc1234")
    val passed = Vector(Check("1", "build", CheckState.Passed, "u"))
    val early = Pipeline.drive(Pipeline.create(issue, "o/r"), Done(), _ => ())
    assertEquals(Pipeline.mergeBlocker(early, None, passed), Some("There is no pull request yet"))
    assertEquals(Pipeline.mergeBlocker(early, Some(pull), passed), Some("Apply has not finished: it is pending"))
    val waiting = Pipeline.drive(Pipeline.approve(early, Stage.Propose), Done(), _ => ()).copy(pull = 9)
    assertEquals(Pipeline.mergeBlocker(waiting, Some(pull), passed), None)
    assertEquals(
      Pipeline.mergeBlocker(waiting, Some(pull), passed :+ Check("2", "test", CheckState.Failed, "u")),
      Some("Failed checks: test")
    )
    val remarked = Pipeline.review(waiting, Vector("thread:1" -> Remark(0, "fix", "codex[bot]")))
    assertEquals(Pipeline.mergeBlocker(remarked, Some(pull), passed), Some("Remarks are open: Apply remark 1"))
  }

  test("runs are saved, read back and moved to the archive, and the journal gets stage changes only") {
    val root = Files.createTempDirectory("aivrelon-pipeline").toRealPath()
    val store = Pipeline.Store(root)
    val secret =
      issue.copy(body = "password=hunter2 in the body", comments = Vector(ReviewComment("bob", "me too", "t")))
    var run = Pipeline.create(secret, "o/r")
    run = Pipeline.drive(run, Done(), store.save)
    val back = store.runs
    assertEquals(back, Vector(run))
    assert(Files.readString(root.resolve(".aivrelon/.gitignore")) == "*\n")
    val flight = FlightRecorder.events(root).filter(_.kind == "pipeline").map(_.text)
    assert(flight.contains("#7 explore: passed"), flight)
    assert(flight.contains("#7 propose: waiting"), flight)
    assert(!flight.exists(_.contains("hunter2")) && !flight.exists(_.contains("Crash")), flight)
    run = Pipeline.drive(Pipeline.approve(run, Stage.Propose), Done(), store.save)
    run = Pipeline.drive(Pipeline.approve(run, Stage.Apply), Done(), store.save)
    assertEquals(store.runs, Vector.empty)
    assertEquals(store.archived, Vector(run))
    assert(Files.isRegularFile(root.resolve(s".aivrelon/pipelines/archive/${run.id}.json")))
    // A stage that ran when the program ended is read back as one to do again.
    val running = run.copy(archived = false, steps = run.steps.map(_.copy(status = Status.Running)))
    assertEquals(
      Pipeline.Store.read(Pipeline.Store.json(running).toString).steps.map(_.status).toSet,
      Set(Status.Pending)
    )
  }

  test("one run is driven once at a time") {
    var inner = Option.empty[Throwable]
    var during = false
    lazy val work: Pipeline.Work = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome =
        during = Pipeline.underWay(progress.now)
        inner = scala.util.Try(Pipeline.drive(progress.now, work, _ => ())).failed.toOption
        Outcome(None, "done")
    val run = Pipeline.drive(Pipeline.create(issue, "o/r"), work, _ => ())
    assert(during)
    assertEquals(inner.map(Pipeline.said), Some("This run is already under way"))
    assert(!Pipeline.underWay(run))
  }

  test("a switch the person changes while a stage works is taken at the next step") {
    var steered = false
    val work = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome =
        // The person makes propose trusted while explore works.
        steered = true
        Outcome(None, "done")
    val run = Pipeline.drive(
      Pipeline.create(issue, "o/r"),
      work,
      _ => (),
      steer = run => if steered then Pipeline.trust(run, Stage.Propose, true) else run
    )
    assertEquals(run.waiting.map(_.stage), Some(Stage.Apply))
  }

  test("a local task is made from a message: its title, request, branch and first message of its dialog") {
    val run = Pipeline.local("Add search to the settings\nOnly the names of the settings.", now = 1_000_000_000L)
    assert(run.local)
    assertEquals(run.title, "Add search to the settings")
    assertEquals(run.issue.body, "Add search to the settings\nOnly the names of the settings.")
    assertEquals(run.repo, "")
    assertEquals(
      run.branch,
      "task-add-search-to-the-settings-" + java.lang.Long.toString(1_000_000_000L, 36).takeRight(4)
    )
    assertEquals(run.folder, "specs/" + run.branch)
    assertEquals(run.short, run.branch)
    assertEquals(run.chat, Vector(ChatTurn(ChatTurn.Role.Person, run.issue.body)))
    assertEquals(run.steps.map(_.trusted), Vector(true, false, false, true))
    // A title without Latin words still gives a branch; a wrong branch name and an empty message are refused.
    assert(Pipeline.local("Добавь поиск", now = 5L).branch.matches("task-[0-9a-z]{1,4}"))
    intercept[IllegalArgumentException](Pipeline.local("  \n "))
    intercept[IllegalArgumentException](Pipeline.local("x", branch = "a..b"))
    assertEquals(Pipeline.local("x", branch = "task-x").branch, "task-x")
  }

  /** Questions about behaviour, with their options. */
  private def behaviour(questions: Vector[(String, Vector[String])]) =
    questions.map((text, options) => Pipeline.Asked(text, "behaviour", options))

  /** Explore asks the person; the other stages just work. */
  private final class Asking(questions: Vector[(String, Vector[String])]) extends Pipeline.Work:
    def perform(stage: Stage, progress: Progress): Outcome =
      if stage == Stage.Explore then progress.keep(Pipeline.ask(_, Stage.Explore, behaviour(questions)))
      Outcome(None, stage.title + " done")

  test("a question of the AI makes even a trusted stage wait; the last answer passes it and the run goes on") {
    val asked = Vector(
      "What is shown on a match?" -> Vector("Only the matches", "The whole section", "Only the matches"),
      "What is shown on a match?" -> Vector.empty,
      "Search the disabled plugins too?" -> Vector.empty
    )
    var run = Pipeline.drive(Pipeline.local("Add search to the settings"), Asking(asked), _ => ())
    assertEquals(run.waiting.map(_.stage), Some(Stage.Explore), run.journal.mkString("\n"))
    assertEquals(
      run.questions.map(q => (q.id, q.question, q.options)),
      Vector(
        (1, "What is shown on a match?", Vector("Only the matches", "The whole section")),
        (2, "Search the disabled plugins too?", Vector.empty)
      )
    )
    assert(run.chat.exists(_.text ==
      "Question 1 (behaviour): What is shown on a match?\nOptions: Only the matches (default) · The whole section"))
    val refused = intercept[IllegalArgumentException](Pipeline.approve(run, Stage.Explore))
    assert(refused.getMessage.contains("question is still open"), refused.getMessage)
    intercept[IllegalArgumentException](Pipeline.decide(run, 1, "  "))
    intercept[IllegalArgumentException](Pipeline.decide(run, 9, "yes"))
    // The same open question is not asked twice.
    assertEquals(
      Pipeline.ask(run, Stage.Explore, behaviour(Vector("Search the disabled plugins too?" -> Vector.empty))),
      run
    )

    run = Pipeline.decide(run, 1, "Only the matches", now = 42L)
    assertEquals(run.step(Stage.Explore).status, Status.Waiting)
    run = Pipeline.decide(run, 2, "No")
    assertEquals(run.step(Stage.Explore).status, Status.Passed, run.journal.mkString("\n"))
    assertEquals(run.decisions.find(_.id == 1).map(d => (d.answer, d.time)), Some(("Only the matches", 42L)))
    assert(run.chat.exists(_.text == "Answer to question 2 (Search the disabled plugins too?): No"), run.chat)
    run = Pipeline.drive(run, Asking(Vector.empty), _ => ())
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose))
    assert(run.chat.exists(turn => turn.role == ChatTurn.Role.Agent && turn.text == "Propose: Propose done"), run.chat)

    // An answer may change later; the journal keeps the old one.
    run = Pipeline.decide(run, 2, "Yes")
    assert(run.journal.exists(_.text == "decision 2 changed, it was: No"), run.journal.mkString("\n"))
    // Propose went by the old answer: it is done again.
    assertEquals(run.step(Stage.Propose).status, Status.Pending)
    run = Pipeline.drive(run, Asking(Vector.empty), _ => ())
    assertEquals(run.step(Stage.Propose).status, Status.Waiting)

    // Remarks, messages and approvals go into the dialog too.
    run = Pipeline.message(run, "Keep it fast")
    run = Pipeline.remark(run, Stage.Propose, Vector("Say what an empty search shows"))
    assertEquals(
      run.chat.takeRight(2).map(_.text),
      Vector("Keep it fast", "Remark on propose: Say what an empty search shows")
    )
    intercept[IllegalArgumentException](Pipeline.message(run, " "))
  }

  test("an untrusted stage with a question still waits after the answer, and Redo drops its open questions") {
    val untrusted = Pipeline.trust(Pipeline.local("Add search"), Stage.Explore, false)
    var run = Pipeline.drive(
      untrusted,
      Asking(Vector("Which screen?" -> Vector.empty, "Which words?" -> Vector.empty)),
      _ => ()
    )
    run = Pipeline.decide(run, 1, "Settings")
    assertEquals(run.step(Stage.Explore).status, Status.Waiting)
    run = Pipeline.redo(run, Stage.Explore)
    assertEquals(run.decisions.map(d => (d.id, d.answer)), Vector((1, "Settings")))
    assert(run.chat.exists(_.text == "Do explore again."), run.chat)
    run = Pipeline.drive(run, Asking(Vector.empty), _ => ())
    assertEquals(run.waiting.map(_.stage), Some(Stage.Explore))
    run = Pipeline.approve(run, Stage.Explore)
    assertEquals(run.step(Stage.Explore).status, Status.Passed)
    assert(run.chat.last.text == "Approved explore.", run.chat)
  }

  test("a local task with its decisions and dialog is saved under the project and read back; old files still read") {
    val root = Files.createTempDirectory("aivrelon-pipeline").toRealPath()
    var run = Pipeline.drive(
      Pipeline.local("Add search to the settings"),
      Asking(Vector("Synonyms?" -> Vector("Yes", "No"))),
      Pipeline.Store(root).save
    )
    run = Pipeline.decide(run, 1, "Yes")
    Pipeline.Store(root).save(run)
    // Another store, as after a restart of aivrelon.
    assertEquals(Pipeline.Store(root).runs, Vector(run))
    assert(Files.isRegularFile(root.resolve(s".aivrelon/pipelines/${run.id}.json")))
    val flight = FlightRecorder.events(root).filter(_.kind == "pipeline").map(_.text)
    assert(flight.contains(s"${run.branch} explore: waiting"), flight)
    // A file written before local tasks: no local, decisions or chat.
    val old = Pipeline.Store.json(Pipeline.create(issue, "o/r"))
    Vector("local", "decisions", "chat").foreach(old.remove)
    val back = Pipeline.Store.read(old.toString)
    assert(!back.local && back.decisions.isEmpty && back.chat.isEmpty)
  }

  test("a run moved on in another view is told from one whose own save has not landed yet") {
    val root = Files.createTempDirectory("aivrelon-pipeline").toRealPath()
    val store = Pipeline.Store(root)
    val run = Pipeline.local("Add search")
    store.save(run)
    assert(!store.moved(run))
    // This view went on, its save not written yet: the file is behind, not past it.
    assert(!store.moved(Pipeline.message(run, "more")))
    // Another view went on and saved: a decision on the old one would put an older state back.
    store.save(Pipeline.message(run, "elsewhere"))
    assert(store.moved(run))
    assertEquals(store.find(run.id).map(_.chat.last.text), Some("elsewhere"))
    assertEquals(store.find("nothing"), None)
  }

  test("a change made while a stage works is taken by every view of the project, and by no other project") {
    val (one, two) = (Files.createTempDirectory("aivrelon-pipeline"), Files.createTempDirectory("aivrelon-pipeline"))
    val run = Pipeline.local("Add search")
    Pipeline.wish(one, run, "allow tests", _.copy(allowTests = true))
    Pipeline.wish(one, run, "branch", _.copy(branch = "task-search"))
    assert(Pipeline.wished(one)(run).allowTests)
    assertEquals(Pipeline.wished(one.resolve("."))(run).branch, "task-search")
    assertEquals(Pipeline.wished(two)(run), run)
    Pipeline.wish(one, run, "allow tests", _.copy(allowTests = false))
    assert(!Pipeline.wished(one)(run).allowTests, "the newer change of a name replaces the older")
  }

  test("a level changed back and forth is not replayed: step by step still waits before explore") {
    val root = Files.createTempDirectory("aivrelon-pipeline")
    val start = Pipeline.local("Add search", level = Pipeline.Control.StepByStep)
    Pipeline.wish(root, start, "level", Pipeline.control(_, Pipeline.Control.Approved))
    Pipeline.wish(root, start, "level", Pipeline.control(_, Pipeline.Control.StepByStep))
    val work = Leveled()
    val run = Pipeline.drive(start, work, _ => (), steer = Pipeline.wished(root))
    assertEquals(work.done, Vector.empty)
    assertEquals(run.waitsToStart.map(_.stage), Some(Stage.Explore))
    assertEquals(Pipeline.wished(root)(run).waitsToStart.map(_.stage), Some(Stage.Explore))
  }

  /** Explore asks a question that matters and one that does not; every stage writes a file; apply waits for Publish, as
    * a checked draft does.
    */
  private final class Leveled extends Pipeline.Work:
    @volatile var done = Vector.empty[Stage]
    def perform(stage: Stage, progress: Progress): Outcome =
      done :+= stage
      if stage == Stage.Explore && progress.now.decisions.isEmpty then
        progress.keep(Pipeline.ask(
          _,
          stage,
          Vector(
            Pipeline.Asked(
              "Search the disabled plugins too?",
              "behaviour",
              Vector("No", "Yes"),
              Vector("only what is on", "every plugin"),
              "No"
            ),
            Pipeline.Asked("Call the button Find?", "naming", Vector("Find", "Search"))
          )
        ))
      Outcome(
        None,
        stage.title + " done",
        Vector(s"specs/x/${stage.title.toLowerCase}.md"),
        waits = stage == Stage.Apply
      )

  test("Fast skips the approval of requirements and records its assumptions, which the person may change") {
    val work = Leveled()
    val run = Pipeline.drive(Pipeline.local("Add search", level = Pipeline.Control.Fast), work, _ => ())
    assertEquals(run.control, Pipeline.Control.Fast)
    assertEquals(work.done, Vector(Stage.Explore, Stage.Propose, Stage.Apply))
    assertEquals(run.step(Stage.Propose).status, Status.Passed)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Apply))
    assertEquals(run.questions, Vector.empty)
    assertEquals(run.assumptions.map(one => (one.id, one.kind, one.answer)), Vector((1, "behaviour", "No")))
    assert(
      run.chat.exists(_.text == "Assumed for question 1 (behaviour): Search the disabled plugins too?\nAssumed: No"),
      run.chat
    )
    assert(run.journal.exists(_.text == "1 assumptions"), run.journal.mkString("\n"))
    assert(run.journal.exists(_.text.startsWith("question not asked, it is not about behaviour")))
    // A checked draft made by the old assumption: changing it makes propose and apply go again, and drops the draft.
    val changed = Pipeline.decide(run.copy(draft = "abc1234"), 1, "Yes")
    assertEquals(changed.decisions.map(one => (one.answer, one.assumed)), Vector(("Yes", false)))
    assert(changed.journal.exists(_.text == "assumption 1 changed, it was: No"))
    assertEquals(changed.draft, "")
    assertEquals(changed.current.map(_.stage), Some(Stage.Propose))
    assertEquals(changed.step(Stage.Apply).status, Status.Pending)
    assert(changed.journal.exists(_.text == "decision 1 changed: propose and apply to be done again"))
    val redone = Pipeline.drive(changed, work, _ => ())
    assertEquals(work.done, Vector(Stage.Explore, Stage.Propose, Stage.Apply, Stage.Propose, Stage.Apply))
    assertEquals(redone.waiting.map(_.stage), Some(Stage.Apply))
  }

  test("Approved waits for the answer to a question and for the acceptance of the requirements") {
    val work = Leveled()
    var run = Pipeline.drive(Pipeline.local("Add search"), work, _ => ())
    assertEquals(run.control, Pipeline.Control.Approved)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Explore))
    assertEquals(run.question.map(_.id), Some(1))
    run = Pipeline.drive(Pipeline.decide(run, 1, "Yes"), work, _ => ())
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose))
    assertEquals(run.waitsToStart, None)
    assertEquals(work.done, Vector(Stage.Explore, Stage.Propose))
  }

  test("Step by step waits before each write and after it; archive waits to start too") {
    val work = Leveled()
    var run = Pipeline.drive(Pipeline.local("Add search", level = Pipeline.Control.StepByStep), work, _ => ())
    assertEquals(work.done, Vector.empty)
    assertEquals(run.waitsToStart.map(_.stage), Some(Stage.Explore))
    assertEquals(run.step(Stage.Explore).words, "waits for your approval to start")
    intercept[IllegalArgumentException](Pipeline.redo(run, Stage.Explore))
    intercept[IllegalArgumentException](Pipeline.remark(run, Stage.Explore, Vector("Look at the plugins")))
    for stage <- Vector(Stage.Explore, Stage.Propose, Stage.Apply) do
      run = Pipeline.approve(run, stage)
      assertEquals(run.chat.last.text, s"Start ${stage.title.toLowerCase}.")
      run = Pipeline.drive(run, work, _ => ())
      assertEquals(work.done.last, stage)
      if stage == Stage.Explore then run = Pipeline.decide(run, 1, "No")
      assertEquals(run.waiting.map(_.stage), Some(stage), run.journal.mkString("\n"))
      assertEquals(run.waitsToStart, None)
      run = Pipeline.drive(Pipeline.approve(run, stage), work, _ => ())
    assertEquals(run.waitsToStart.map(_.stage), Some(Stage.Archive))
    assertEquals(work.done, Vector(Stage.Explore, Stage.Propose, Stage.Apply))
    // Asking for a stage again is the approval to start it: it works at once and waits after.
    val twice = Leveled()
    var again = Pipeline.local("Add search", level = Pipeline.Control.StepByStep)
    again = Pipeline.drive(Pipeline.approve(Pipeline.drive(again, twice, _ => ()), Stage.Explore), twice, _ => ())
    again = Pipeline.drive(Pipeline.redo(Pipeline.decide(again, 1, "No"), Stage.Explore), twice, _ => ())
    assertEquals(twice.done, Vector(Stage.Explore, Stage.Explore))
    assertEquals(again.waiting.map(_.stage), Some(Stage.Explore))
    assertEquals(again.waitsToStart, None)
  }

  test("one open question at a time, of the kinds that change the result, each with a default") {
    val run = Pipeline.ask(
      Pipeline.local("Add search"),
      Stage.Explore,
      Vector(
        Pipeline.Asked(
          "Which screen?",
          "behaviour",
          Vector("Settings", "Everywhere"),
          Vector("one screen"),
          "Everywhere"
        ),
        Pipeline.Asked("Keep the old shortcut?", "Compatibility", Vector("Yes", "No"), default = "Maybe"),
        Pipeline.Asked("Read the plugins' files?", "data access"),
        Pipeline.Asked("Which colour?", "looks"),
        Pipeline.Asked("Cache the index?", "cost")
      )
    )
    assertEquals(
      run.questions.map(one => (one.id, one.kind, one.default)),
      Vector((1, "behaviour", "Everywhere"), (2, "compatibility", "Yes"), (3, "data access", ""))
    )
    assertEquals(run.questions.head.effect("Settings"), "one screen")
    assertEquals(run.questions.head.effect("Everywhere"), "")
    assert(run.journal.exists(_.text.endsWith(": Which colour?")), run.journal.mkString("\n"))
    assertEquals(run.question.map(_.id), Some(1))
    val refused = intercept[IllegalArgumentException](Pipeline.decide(run, 2, "Yes"))
    assert(refused.getMessage.startsWith("Answer question 1 first"), refused.getMessage)
    val next = Pipeline.decide(run, 1, "Settings")
    assertEquals(next.question.map(_.id), Some(2))
    // A decision may change while the other questions wait.
    assertEquals(Pipeline.decide(next, 1, "Everywhere").decisions.head.answer, "Everywhere")
    val fast = Pipeline.ask(
      Pipeline.local("Add search", level = Pipeline.Control.Fast),
      Stage.Explore,
      Vector(Pipeline.Asked("Read the plugins' files?", "data access"))
    )
    assertEquals(fast.assumptions.map(_.answer), Vector("No default given: the AI decides"))
  }

  test("the level of a project, the level of a run, a change of level and old files") {
    val root = Files.createTempDirectory("aivrelon-pipeline").toRealPath()
    val store = Pipeline.Store(root)
    // The level of a project is a setting, one per folder.
    val prefs = java.util.prefs.Preferences.userRoot().node("aivrelon-test-" + java.util.UUID.randomUUID())
    try
      val other = Files.createTempDirectory("aivrelon-pipeline")
      assertEquals(Pipeline.Levels.of(prefs, root).level, Pipeline.Control.Approved)
      Pipeline.Levels.of(prefs, root).keep(Pipeline.Control.StepByStep)
      assertEquals(Pipeline.Levels.of(prefs, root).level, Pipeline.Control.StepByStep)
      assertEquals(Settings.level(root)(prefs), "StepByStep")
      assertEquals(Pipeline.Levels.of(prefs, other).level, Pipeline.Control.Approved)
    finally prefs.removeNode()
    val held = Pipeline.Levels.held()
    held.keep(Pipeline.Control.Fast)
    assertEquals(held.level, Pipeline.Control.Fast)
    val run = Pipeline.ask(
      Pipeline.local("Add search", level = Pipeline.Control.Fast),
      Stage.Explore,
      Vector(Pipeline.Asked("Index?", "cost", Vector("A", "B"), Vector("a", "b"), "B"))
    )
    store.save(run)
    assertEquals(Pipeline.Store(root).runs, Vector(run))
    val old = Pipeline.Store.json(run)
    old.remove("control")
    assertEquals(Pipeline.Store.read(old.toString).control, Pipeline.Control.Approved)
    assertEquals(
      Pipeline.create(issue, "o/r", level = Pipeline.Control.Fast).steps.map(_.trusted),
      Vector.fill(4)(true)
    )

    // Step by step to Approved: the stage that waited to start may start, the trust follows the level.
    var changed = Pipeline.drive(Pipeline.local("x", level = Pipeline.Control.StepByStep), Leveled(), _ => ())
    changed = Pipeline.control(changed, Pipeline.Control.Approved)
    assertEquals(changed.step(Stage.Explore).status, Status.Pending)
    assertEquals(changed.steps.map(_.trusted), Vector(true, false, false, true))
    assertEquals(changed.journal.last.text, "level of control: approved")
    assertEquals(Pipeline.control(changed, Pipeline.Control.Approved), changed)
    // A stage that already worked keeps its wait after the work when the level becomes step by step.
    val leveled = Leveled()
    val worked =
      Pipeline.drive(Pipeline.decide(Pipeline.drive(Pipeline.local("y"), leveled, _ => ()), 1, "No"), leveled, _ => ())
    val stricter = Pipeline.control(worked, Pipeline.Control.StepByStep)
    assertEquals(stricter.waiting.map(_.stage), Some(Stage.Propose))
    assertEquals(stricter.waitsToStart, None)
    assertEquals(Pipeline.approve(stricter, Stage.Propose).step(Stage.Propose).status, Status.Passed)
    assertEquals(
      Pipeline.plan(Pipeline.Control.StepByStep).map(_._2).distinct,
      Vector("waits for you before it starts and after its work")
    )
    assertEquals(Pipeline.plan(Pipeline.Control.Approved).map(_._1), Stage.values.toVector)
  }
