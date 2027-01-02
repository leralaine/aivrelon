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

  // spec: aivrelon-180/AC-2.1
  // spec: aivrelon-180/AC-2.2
  test("a weaker check waits for the person: approve and publish are refused, allowing, redo and remarks decide") {
    val weak = Guards.Weakening("pay/AC-1.1", "Counts", "test/PayTest.scala", Guards.Weaker.Removed, "counts", "-x")
    val proposed = Pipeline.drive(Pipeline.create(issue, "o/r"), Done(), _ => ())
    val applied = Pipeline.drive(Pipeline.approve(proposed, Stage.Propose), Done(), _ => ())
    val deciding = applied.copy(draft = "abc", guards = applied.guards.copy(decision = Vector(weak)))
    assertEquals(deciding.step(Stage.Apply).status, Status.Waiting)
    intercept[IllegalArgumentException](Pipeline.approve(deciding, Stage.Apply))
    intercept[IllegalArgumentException](Pipeline.publish(deciding))
    intercept[IllegalArgumentException](Pipeline.allowWeaker(applied))
    val allowed = Pipeline.allowWeaker(deciding)
    assertEquals((allowed.step(Stage.Apply).status, allowed.guards.allowed), (Status.Pending, true))
    assert(allowed.journal.last.text.startsWith("a person allowed weaker checks: pay/AC-1.1 (test removed)"))
    Vector(
      Pipeline.redo(deciding, Stage.Apply),
      Pipeline.remark(deciding, Stage.Apply, Vector("Fix the code"))
    ).foreach(next => assertEquals((next.guards.decision, next.guards.allowed), (Vector.empty, false)))
  }

  // spec: aivrelon-180/AC-4.1
  test("the limits and the second model are set per task and kept with the run") {
    val root = Files.createTempDirectory("aivrelon-pipeline").toRealPath()
    val store = Pipeline.Store(root)
    assertEquals(Pipeline.create(issue, "o/r", level = "Step by step").guards.limits, Guards.Limits.of("Step by step"))
    assertEquals(Pipeline.create(issue, "o/r").guards.limits, Guards.Limits.usual)
    val run = Pipeline.reviewer(Pipeline.limit(Pipeline.create(issue, "o/r"), Guards.Limits.of("Fast")), " Codex ")
    intercept[IllegalArgumentException](Pipeline.limit(run, Guards.Limits(0, 1, 1)))
    store.save(run)
    assertEquals(store.runs.head.guards.limits, Guards.Limits.of("Fast"))
    assertEquals(store.runs.head.guards.reviewer, "Codex")
    // A run saved before the guards reads back with the usual ones.
    val json = Pipeline.Store.json(run)
    json.remove("guards")
    assertEquals(Pipeline.Store.read(json.toString).guards, Guards.Record())
  }
