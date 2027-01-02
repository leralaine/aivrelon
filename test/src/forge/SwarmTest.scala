package forge

import forge.Swarm.{Brief, Fact, Report, Role, State, Supply}
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, CyclicBarrier, TimeUnit}
import scala.jdk.CollectionConverters.*

/** The swarm (roadmap F10) with stand-in workers on a real Git repository. */
class SwarmTest extends munit.FunSuite:
  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  private val requirements =
    """# Feature
      |
      |## R-1 Three parts
      |
      |- AC-1.1 a says done
      |- AC-1.2 b says done
      |- AC-1.3 c says done
      |""".stripMargin

  /** A project with three files and a feature of three criteria, committed on main; a remote when asked. */
  private def project(remote: Boolean = false): Path =
    assume(PlatformTools.program("git").nonEmpty)
    val root = Files.createTempDirectory("aivrelon-swarm-project").toRealPath()
    git(root, "init", "-b", "main")
    git(root, "config", "user.name", "Test")
    git(root, "config", "user.email", "test@example.invalid")
    git(root, "config", "commit.gpgsign", "false")
    git(root, "config", "core.autocrlf", "false")
    Files.createDirectories(root.resolve("src"))
    Files.createDirectories(root.resolve("specs/feat"))
    Vector("a", "b", "c", "d").foreach(name => Files.writeString(root.resolve(s"src/$name.txt"), s"$name\n"))
    Files.writeString(root.resolve("specs/feat/requirements.md"), requirements)
    Files.writeString(root.resolve("specs/feat/tasks.md"), "- a\n- b\n- c\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "start")
    if remote then
      val server = Files.createTempDirectory("aivrelon-swarm-server").toRealPath()
      git(server, "init", "--bare", "-b", "main")
      git(root, "remote", "add", "origin", server.toString)
    root

  private def quoted(text: String) = com.google.gson.JsonPrimitive(text).toString

  /** A coordinator's answer: (id, role, criteria, files, needs). */
  private def split(parts: (String, String, Vector[String], Vector[String], Vector[String])*): String =
    def list(items: Vector[String]) = items.map(quoted).mkString("[", ", ", "]")
    parts.map((id, role, criteria, files, needs) =>
      s"""{"id": "$id", "title": "Part $id", "role": "$role", "criteria": ${list(criteria)}, "files": ${list(
          files
        )}, "needs": ${list(needs)}}"""
    ).mkString("""{"subtasks": [""", ", ", "]}")

  private val three = split(
    ("a", "implementer", Vector("AC-1.1"), Vector("src/a.txt"), Vector.empty),
    ("b", "implementer", Vector("AC-1.2"), Vector("src/b.txt"), Vector.empty),
    ("c", "implementer", Vector("AC-1.3"), Vector("src/c.txt"), Vector.empty)
  )

  /** Workers that write "<id> done" into the files of their subtask, count how many work at once, and keep briefs. */
  private final class Crew(pause: Long = 150, tokens: Long = 100, meet: Option[CyclicBarrier] = None):
    val now = AtomicInteger()
    val most = AtomicInteger()
    val briefs = ConcurrentLinkedQueue[Brief]()
    val spans = ConcurrentLinkedQueue[(String, Long, Long)]()
    var extra: Brief => Unit = _ => ()
    def worker: Swarm.Worker = (brief, _) =>
      val at = now.incrementAndGet()
      most.accumulateAndGet(at, math.max)
      val started = System.nanoTime()
      try
        briefs.add(brief)
        meet.foreach(_.await(5, TimeUnit.SECONDS))
        Thread.sleep(pause)
        extra(brief)
        brief.subtask.files.foreach { file =>
          Files.createDirectories(brief.copy.resolve(file).getParent)
          Files.writeString(brief.copy.resolve(file), s"${brief.subtask.id} done\n")
        }
        Right(Report(s"${brief.subtask.id} wrote its files", tokens = tokens))
      finally
        spans.add((brief.subtask.id, started, System.nanoTime()))
        now.decrementAndGet()

  private def engine(
    root: Path,
    answer: String,
    workers: Role => Option[Swarm.Worker],
    checked: ConcurrentLinkedQueue[Path] = ConcurrentLinkedQueue(),
    passed: Boolean = true
  ) =
    SwarmEngine(
      root,
      workers,
      _ => Right(answer -> 1000L),
      tasks = Files.createTempDirectory("aivrelon-swarm-tasks").toRealPath(),
      check = (copy, scope) =>
        checked.add(copy)
        assert(scope.folder.startsWith(copy), s"the checks run in the scope of the integration copy: $scope")
        (if passed then "3 of 3 passed" else "1 of 3 passed") -> Some(passed)
      ,
      passport = (_, feature) => Right(s"$feature: 3 of 3 verified" -> true)
    )

  private def show(copy: Path, file: String) = Files.readString(copy.resolve(file))

  // spec: aivrelon-183/AC-1.1
  // spec: aivrelon-183/AC-4.1
  // spec: aivrelon-183/AC-5.1
  test("three independent subtasks run at once, two at most with a supply of two, then merge and are checked as one") {
    val root = project()
    val together = Crew(meet = Some(CyclicBarrier(3)))
    val all = engine(root, three, role => Option.when(role == Role.Implementer)(together.worker))
    val wide = all.plan("feat", Supply(workers = 3)).toOption.get
    assert(wide.swarmed)
    val ran = all.run(wide.id)
    assertEquals(ran.parts.map(_.state), Vector.fill(3)(State.Done), ran.journal.mkString("\n"))
    assertEquals(together.most.get, 3, "all three worked at once")

    val crew = Crew()
    val checked = ConcurrentLinkedQueue[Path]()
    val two = engine(root, three, role => Option.when(role == Role.Implementer)(crew.worker), checked)
    val planned = two.plan("feat", Supply(workers = 2)).toOption.get
    val done = two.run(planned.id)
    assertEquals(crew.most.get, 2, "never more than the supply")
    assertEquals(done.parts.map(_.state), Vector.fill(3)(State.Done), done.journal.mkString("\n"))
    val copy = done.copy.get
    assertEquals(git(copy, "symbolic-ref", "--short", "HEAD").trim, done.branch)
    Vector("a", "b", "c").foreach(name => assertEquals(show(copy, s"src/$name.txt"), s"$name done\n"))
    assertEquals(git(root, "show", s"${done.branch}:src/b.txt"), "b done\n")
    assertEquals(show(root, "src/a.txt"), "a\n", "the project itself is not touched")
    // The checks and the Passport ran on the integration copy, at its last commit.
    assertEquals(checked.asScala.toVector, Vector(copy))
    assertEquals(
      done.check.map(c => (c.revision, c.passed, c.proved)),
      Some((git(copy, "rev-parse", "HEAD").trim, Some(true), true))
    )
    assertEquals(done.parts.map(_.tokens), Vector.fill(3)(100L))
    assertEquals(done.spent, 1300L, "the coordinator's tokens and the workers'")
    // Each worker had its own copy, none of them the project or the integration copy.
    val copies = crew.briefs.asScala.toVector.map(_.copy)
    assertEquals(copies.distinct.size, 3)
    assert(copies.forall(one => one != root && one != copy))
    assert(copies.forall(one => !Files.exists(one)), "the copies of finished parts are removed")
    // The board is in the task store, and comes back after a restart.
    assert(Files.isRegularFile(root.resolve(s".aivrelon/pipelines/swarm/${done.id}.json")))
    assertEquals(Swarm.Store(root).read(done.id), Some(done))
  }

  // spec: aivrelon-183/AC-1.1
  test("a subtask that may change a file of another waits until that one is merged, and starts from it") {
    val root = project()
    val crew = Crew()
    val answer = split(
      ("a", "implementer", Vector("AC-1.1"), Vector("src/a.txt"), Vector.empty),
      ("b", "implementer", Vector("AC-1.2"), Vector("src/b.txt"), Vector.empty),
      ("d", "implementer", Vector("AC-1.3"), Vector("src/a.txt", "src/d.txt"), Vector.empty)
    )
    var seen = Map.empty[String, String]
    crew.extra = brief => synchronized { seen += brief.subtask.id -> show(brief.copy, "src/a.txt") }
    val swarm = engine(root, answer, role => Option.when(role == Role.Implementer)(crew.worker))
    val planned = swarm.plan("feat", Supply(workers = 3)).toOption.get
    val done = swarm.run(planned.id)
    assertEquals(done.parts.map(_.state), Vector.fill(3)(State.Done), done.journal.mkString("\n"))
    val spans = crew.spans.asScala.toVector.map(one => one._1 -> (one._2, one._3)).toMap
    assert(spans("d")._1 >= spans("a")._2, "d started after a ended")
    assert(spans("b")._1 < spans("a")._2, "b, apart from both, ran beside a")
    assertEquals(seen("d"), "a done\n", "d starts from the integration branch with a merged")
    assertEquals(show(done.copy.get, "src/a.txt"), "d done\n")
  }

  // spec: aivrelon-183/AC-1.2
  test("with fewer than two independent subtasks there is no swarm: one agent does the whole task") {
    val root = project()
    val crew = Crew()
    val chained = split(
      ("a", "implementer", Vector("AC-1.1", "AC-1.2"), Vector("src/a.txt"), Vector.empty),
      ("c", "test writer", Vector("AC-1.3"), Vector("test/CTest.txt"), Vector("a"))
    )
    val swarm = engine(root, chained, role => Option.when(role == Role.Implementer)(crew.worker))
    val planned = swarm.plan("feat", Supply(workers = 3)).toOption.get
    assert(!planned.swarmed)
    assertEquals(
      planned.parts.map(p => (p.id, p.subtask.role, p.subtask.criteria, p.subtask.files)),
      Vector(
        ("whole", Role.Implementer, Vector("AC-1.1", "AC-1.2", "AC-1.3"), Vector("src/a.txt", "test/CTest.txt"))
      )
    )
    assert(planned.journal.exists(_.startsWith("one agent does the task")), planned.journal)
    val done = swarm.run(planned.id)
    assertEquals(crew.briefs.size, 1)
    assertEquals(done.parts.map(_.state), Vector(State.Done))
    assertEquals(show(done.copy.get, "test/CTest.txt"), "whole done\n")
    assert(done.check.exists(_.passed.contains(true)))
  }

  /** The stand-in fixer: keeps both sides of every conflict, one after the other. */
  private val fixer: Swarm.Worker = (brief, _) =>
    brief.conflict.foreach { file =>
      val text = show(brief.copy, file)
      val kept = text.linesIterator.filterNot(line =>
        line.startsWith("<<<<<<<") || line.startsWith("=======") || line.startsWith(">>>>>>>")
      )
      Files.writeString(brief.copy.resolve(file), kept.mkString("", "\n", "\n"))
    }
    Right(Report("kept both sides", tokens = 10))

  /** A worker of `a` that, while it works, sees the person commit another text of src/a.txt to the integration branch.
    */
  private def racing(crew: Crew, swarm: => SwarmEngine, id: => String): Unit =
    crew.extra = brief =>
      if brief.subtask.id == "a" then
        val copy = swarm.board(id).get.copy.get
        Files.writeString(copy.resolve("src/a.txt"), "the person's a\n")
        git(copy, "commit", "-am", "The person's change")

  // spec: aivrelon-183/AC-5.1
  test("a conflict stops that merge and goes to a fixer, whose merge brings the part in") {
    val root = project()
    val crew = Crew()
    var swarm: SwarmEngine = null
    var id = ""
    racing(crew, swarm, id)
    swarm = engine(
      root,
      three,
      {
        case Role.Implementer => Some(crew.worker)
        case Role.Fixer       => Some(fixer)
        case _                => None
      }
    )
    // One worker at a time: the person's commit never meets a merge of another part.
    id = swarm.plan("feat", Supply(workers = 1)).toOption.get.id
    val done = swarm.run(id)
    assertEquals(
      done.parts.map(p => p.id -> p.state),
      Vector("a", "b", "c", "fix-a").map(_ -> State.Done),
      done.journal.mkString("\n")
    )
    assertEquals(done.part("a").get.words, "merged by the fixer fix-a")
    val fix = done.part("fix-a").get
    assertEquals((fix.subtask.role, fix.subtask.files, fix.fixes), (Role.Fixer, Vector("src/a.txt"), "a"))
    assert(
      done.journal.exists(_.contains("a met a conflict in src/a.txt; the merge was stopped and goes to fix-a")),
      done.journal
    )
    assertEquals(show(done.copy.get, "src/a.txt"), "the person's a\na done\n")
    assertEquals(git(done.copy.get, "status", "--porcelain").trim, "", "no merge is left half done")
    assert(done.check.nonEmpty, "checked once every part was in")
  }

  // spec: aivrelon-183/AC-5.1
  test("without a fixer the conflict waits for the person, who merges it by hand; then the whole is checked") {
    val root = project()
    val crew = Crew()
    var swarm: SwarmEngine = null
    var id = ""
    racing(crew, swarm, id)
    swarm = engine(root, three, role => Option.when(role == Role.Implementer)(crew.worker))
    // One worker at a time: the person's commit never meets a merge of another part.
    id = swarm.plan("feat", Supply(workers = 1)).toOption.get.id
    val stopped = swarm.run(id)
    val a = stopped.part("a").get
    assertEquals(a.state, State.Conflict)
    assert(a.words.startsWith("conflict in src/a.txt: waits for you"), a.words)
    assert(stopped.check.isEmpty, "not checked while a part is out")
    assert(swarm.unapprovable(stopped).exists(_.startsWith("Parts are not in: a")))
    assert(swarm.resolved(id, "a").isLeft, "not merged yet")
    val copy = stopped.copy.get
    intercept[IllegalStateException](git(copy, "merge", a.branch))
    Files.writeString(copy.resolve("src/a.txt"), "both\n")
    git(copy, "commit", "-am", "Merged by hand")
    val merged = swarm.resolved(id, "a").toOption.get
    assertEquals(merged.part("a").map(_.state), Some(State.Done))
    assert(merged.decisions.exists(_.question == "Conflict of a"), merged.decisions)
    val checked = swarm.run(id)
    assert(checked.check.exists(_.passed.contains(true)), checked.journal.mkString("\n"))
  }

  // spec: aivrelon-183/AC-2.1
  test("a role limits what a worker may change: explorer and reviewer nothing, a test writer only tests") {
    val root = project()
    val answer = split(
      ("look", "explorer", Vector.empty, Vector.empty, Vector.empty),
      ("a", "implementer", Vector("AC-1.1", "AC-1.2", "AC-1.3"), Vector("src/a.txt"), Vector.empty),
      ("t", "test writer", Vector("AC-1.1"), Vector("src/b.txt", "test/ATest.txt"), Vector.empty),
      ("check", "reviewer", Vector("AC-1.1"), Vector.empty, Vector("a"))
    )
    val writing: Swarm.Worker = (brief, _) =>
      Files.writeString(brief.copy.resolve("src/b.txt"), "written\n")
      Right(Report("wrote src/b.txt", tokens = 5))
    val crew = Crew()
    val swarm = engine(
      root,
      answer,
      {
        case Role.Implementer => Some(crew.worker)
        case _                => Some(writing)
      }
    )
    val planned = swarm.plan("feat", Supply()).toOption.get
    assertEquals(planned.part("look").get.subtask.files, Vector.empty, "a subtask that writes nothing has no files")
    val done = swarm.run(planned.id)
    def words(id: String) = done.part(id).get.words
    assertEquals(done.part("look").get.state, State.Failed)
    assert(words("look").contains("an explorer never changes files (src/b.txt)"), words("look"))
    assert(words("check").contains("a reviewer never changes files"), words("check"))
    assert(words("t").contains("a test writer changes test files only (src/b.txt)"), words("t"))
    assertEquals(done.part("a").get.state, State.Done)
    assertEquals(show(done.copy.get, "src/b.txt"), "b\n", "nothing of a refused part is merged")
    assert(Swarm.refused(Role.Implementer, planned.part("a").get.subtask, "src/c.txt").nonEmpty, "outside its files")
    assert(Swarm.refused(Role.Fixer, planned.part("a").get.subtask, ".aivrelon/x").nonEmpty)
    assertEquals(Swarm.refused(Role.TestWriter, planned.part("t").get.subtask, "test/ATest.txt"), None)
    assertEquals(
      Role.values.toVector.map(_.title),
      Vector("explorer", "implementer", "test writer", "reviewer", "fixer")
    )
  }

  // spec: aivrelon-183/AC-3.1
  test("workers share the board: facts with their source and the person's decisions, not each other's dialogs") {
    val root = project()
    val answer = split(
      ("look", "explorer", Vector.empty, Vector.empty, Vector.empty),
      ("a", "implementer", Vector("AC-1.1", "AC-1.2", "AC-1.3"), Vector("src/a.txt"), Vector("look")),
      ("b", "implementer", Vector("AC-1.2"), Vector("src/b.txt"), Vector.empty)
    )
    val explorer: Swarm.Worker = (_, _) =>
      Right(Report(
        "my own dialog: I looked around for a while",
        Vector(Fact("a.txt holds one line", "", "src/a.txt:1", 0)),
        tokens = 7
      ))
    val crew = Crew()
    val store = Pipeline.Store(root)
    val task = Pipeline.decide(
      Pipeline.ask(
        Pipeline.local("Make the three parts", branch = "task-three"),
        Pipeline.Stage.Explore,
        Vector("Words or digits?" -> Vector("Words", "Digits"))
      ),
      1,
      "Words"
    )
    store.save(task)
    val swarm = engine(
      root,
      answer,
      {
        case Role.Explorer    => Some(explorer)
        case Role.Implementer => Some(crew.worker)
        case _                => None
      }
    )
    val planned = swarm.plan("feat", Supply(), task = Some(task)).toOption.get
    assertEquals(planned.task, task.id)
    val done = swarm.run(planned.id)
    assertEquals(
      done.facts.map(f => (f.text, f.by, f.source)),
      Vector(("a.txt holds one line", "look (explorer)", "src/a.txt:1"))
    )
    val brief = crew.briefs.asScala.find(_.subtask.id == "a").get
    assert(brief.text.contains("a.txt holds one line (look (explorer), src/a.txt:1)"), brief.text)
    assert(brief.text.contains("Words or digits?: Words"), brief.text)
    assert(brief.text.contains("look (explorer): Done"), brief.text)
    assert(brief.text.contains("AC-1.1 a says done"), brief.text)
    assert(!brief.text.contains("my own dialog"), "a worker never reads another's dialog")
    assert(!crew.briefs.asScala.find(_.subtask.id == "b").get.text.contains("b wrote its files"))
  }

  // spec: aivrelon-183/AC-4.1
  test("a spent supply stops new workers, lets the running ones finish and shows the subtasks left") {
    val root = project()
    val slow = Crew(pause = 400, tokens = 60_000)
    val quick = Crew(pause = 10, tokens = 100_000)
    val worker: Swarm.Worker = (brief, stopped) =>
      if brief.subtask.id == "a" then quick.worker.work(brief, stopped) else slow.worker.work(brief, stopped)
    val swarm = engine(root, three, role => Option.when(role == Role.Implementer)(worker))
    val planned = swarm.plan("feat", Supply(workers = 2, tokens = 100)).toOption.get
    val done = swarm.run(planned.id)
    assertEquals(
      done.parts.map(p => p.id -> p.state),
      Vector("a" -> State.Done, "b" -> State.Done, "c" -> State.Left),
      done.journal.mkString("\n")
    )
    assert(done.reached.startsWith("the supply of 100k tokens is spent"), done.reached)
    assertEquals(done.left.map(_.id), Vector("c"))
    assert(done.part("c").get.words.startsWith("not started: the supply of 100k tokens"), done.part("c").get.words)
    assert(done.check.isEmpty, "the whole is not checked while a part is left")
    // A bigger supply goes on with what was left.
    swarm.supply(planned.id, Supply(workers = 2, tokens = 1000))
    val more = swarm.run(planned.id)
    assertEquals(more.parts.map(_.state), Vector.fill(3)(State.Done), more.journal.mkString("\n"))
    assert(more.check.nonEmpty)
  }

  // spec: aivrelon-183/AC-2.2
  test("workers show in the Tasks panel and stop from there; a stopped swarm starts no one else") {
    val root = project()
    val queue = TaskQueue()
    val begun = CountDownLatch(1)
    val worker: Swarm.Worker = (_, stopped) =>
      begun.countDown()
      val until = System.nanoTime() + 10_000_000_000L
      while !stopped() && System.nanoTime() < until do Thread.sleep(20)
      Left("stopped" -> 3L)
    val swarm = SwarmEngine(
      root,
      role => Option.when(role == Role.Implementer)(worker),
      _ => Right(three -> 0L),
      tasks = Files.createTempDirectory("aivrelon-swarm-tasks").toRealPath(),
      check = (_, _) => "" -> None,
      passport = (_, _) => Left("none"),
      queue = Some(queue)
    )
    val planned = swarm.plan("feat", Supply(workers = 1)).toOption.get
    swarm.start(planned.id)
    assert(begun.await(10, TimeUnit.SECONDS))
    assertEquals(swarm.recheck(planned.id).left.toOption, Some("The swarm still runs"))
    val entry = queue.now.find(_.kind == "swarm").get
    assertEquals(entry.title, "Swarm feat: a (implementer)")
    swarm.stop(planned.id)
    val until = System.nanoTime() + 10_000_000_000L
    while swarm.running(planned.id) && System.nanoTime() < until do Thread.sleep(20)
    val done = swarm.board(planned.id).get
    assertEquals(
      done.parts.map(_.state),
      Vector(State.Stopped, State.Stopped, State.Stopped),
      done.journal.mkString("\n")
    )
    assertEquals(done.part("b").get.words, "not started: stopped")
    assertEquals(queue.now.find(_.kind == "swarm").map(_.state), Some(TaskQueue.State.Stopped))
  }

  // spec: aivrelon-183/AC-5.2
  test("the person approves once with every part listed; publishing is a step of its own") {
    val root = project(remote = true)
    val crew = Crew(pause = 10)
    val failing = engine(root, three, role => Option.when(role == Role.Implementer)(crew.worker), passed = false)
    val red = failing.run(failing.plan("feat", Supply()).toOption.get.id)
    assert(failing.approve(red.id).left.toOption.exists(_.startsWith("The checks did not pass")))

    val swarm = engine(root, three, role => Option.when(role == Role.Implementer)(crew.worker))
    val planned = swarm.plan("feat", Supply()).toOption.get
    assertEquals(swarm.publish(planned.id).left.toOption, Some("Approve the whole first"))
    val done = swarm.run(planned.id)
    val words = Swarm.approval(done)
    Vector("a", "b", "c").foreach(id =>
      assert(words.contains(s"$id (implementer): Part $id — Done, serves AC-1."), words)
    )
    assert(words.contains("checks: 3 of 3 passed; Passport: feat: 3 of 3 verified"), words)
    assert(words.contains("Publishing stays a step of its own."), words)
    val approved = swarm.approve(done.id).toOption.get
    assert(approved.approved > 0 && !approved.published)
    assert(swarm.approve(done.id).isLeft, "approved once")
    val server = Path.of(git(root, "remote", "get-url", "origin").trim)
    assert(scala.util.Try(git(server, "rev-parse", done.branch)).isFailure, "nothing is pushed by the approval")
    val published = swarm.publish(done.id).toOption.get
    assert(published.published)
    assertEquals(git(server, "rev-parse", done.branch).trim, done.revision)
  }

  // spec: aivrelon-183/AC-1.1
  test("the coordinator's plan is checked against the feature: criteria, files, needs and their circles") {
    val feature = Specs.Feature(
      "feat",
      Path.of("specs/feat/requirements.md"),
      Specs.parse("specs/feat/requirements.md", requirements)._1,
      Vector.empty
    )
    def plan(parts: (String, String, Vector[String], Vector[String], Vector[String])*) =
      Swarm.plan(feature, split(parts*))
    val good = plan(
      ("a", "implementer", Vector("feat/AC-1.1", "AC-1.2"), Vector("src/a/"), Vector.empty),
      ("b", "Test Writer", Vector("AC-1.3"), Vector("test/b/BTest.txt"), Vector("a"))
    ).toOption.get
    assertEquals(good.subtasks.map(_.criteria), Vector(Vector("AC-1.1", "AC-1.2"), Vector("AC-1.3")))
    assertEquals(good.subtasks.map(_.role), Vector(Role.Implementer, Role.TestWriter))
    assert(good.subtasks.head.may("src/a/deep/x.txt") && !good.subtasks.head.may("src/ab.txt"))
    assertEquals(good.independent.map(_.id), Vector("a"))
    def refused(parts: (String, String, Vector[String], Vector[String], Vector[String])*) =
      plan(parts*).left.toOption.get
    val all = Vector("AC-1.1", "AC-1.2", "AC-1.3")
    assert(refused(("a", "implementer", Vector("AC-9.9"), Vector("x"), Vector.empty)).contains("lacks"))
    assert(refused(("a", "implementer", Vector("AC-1.1"), Vector("x"), Vector.empty)).contains("serves AC-1.2, AC-1.3"))
    assert(refused(("a", "implementer", all, Vector.empty, Vector.empty)).contains("names no file"))
    assert(refused(("a", "implementer", all, Vector("../x"), Vector.empty)).contains("outside the project"))
    assert(refused(("a", "implementer", all, Vector(".git/config"), Vector.empty)).contains("outside the project"))
    assert(refused(("a", "boss", all, Vector("x"), Vector.empty)).contains("no role"))
    assert(refused(("a", "implementer", all, Vector("x"), Vector("z"))).contains("lacks: a → z"))
    assert(refused(
      ("a", "implementer", all, Vector("x"), Vector("b")),
      ("b", "implementer", all, Vector("y"), Vector("a"))
    ).contains("circle"))
    assert(Swarm.plan(feature, "no plan").isLeft)
    // A reader of the project serves no criterion by itself.
    assert(refused(("look", "explorer", all, Vector.empty, Vector.empty)).contains("No subtask that writes"))
  }
