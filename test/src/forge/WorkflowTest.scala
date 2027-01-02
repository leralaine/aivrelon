package forge

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.Files

class WorkflowTest extends munit.FunSuite:
  test("a file is read, and mistakes are named") {
    val steps = Workflow.parse(Workflow.example).fold(fail(_), identity)
    assertEquals(
      Workflow.levels(steps).map(_.map(_.name)),
      Vector(Vector("check", "arch"), Vector("test"), Vector("ok"), Vector("report"))
    )
    assert(Workflow.parse("a: shell").left.exists(_.startsWith("Line 1")))
    assert(Workflow.parse("a: report after b\nb: report after a").left.exists(_.contains("circle")))
    assert(Workflow.parse("a: report after c").left.exists(_.contains("No step c")))
  }

  test("a failed step stops those after it, others go on, and a retry is counted") {
    val steps = Workflow.parse("a: problems retry 2\nb: spec\nc: report after a\nd: report after b").toOption.get
    var tried = 0
    val outcomes = Workflow.run(
      steps,
      (step, _) =>
        step.name match
          case "a" => tried += 1; Some(false) -> "no"
          case _   => Some(true) -> "yes"
    )
    assertEquals(tried, 3)
    assertEquals(
      outcomes.map(one => one.step.name -> one.state).toMap,
      Map(
        "a" -> Workflow.State.Failed,
        "b" -> Workflow.State.Passed,
        "c" -> Workflow.State.Skipped,
        "d" -> Workflow.State.Passed
      )
    )
  }

  test("the command line runs a workflow and waits for an approval") {
    val root = Files.createTempDirectory("aivrelon-flow").toRealPath()
    Files.createDirectories(root.resolve("workflows"))
    Files.writeString(
      root.resolve("workflows/a.workflow"),
      "check: problems\nok: approval after check\nreport: report after ok\n"
    )
    def run(more: String*): (Int, String) =
      val out = ByteArrayOutputStream()
      val code =
        Cli.main(Vector(root.toString, "workflow", "workflows/a.workflow") ++ more, PrintStream(out), PrintStream(out))
      code -> out.toString
    val (stopped, told) = run()
    assertEquals(stopped, 3, told)
    assert(told.contains("waiting  ok") && told.contains("skipped  report"), told)
    assertEquals(run("--approve", "ok")._1, 0)
    assertEquals(run("--wrong")._1, 1)
    assert(FlightRecorder.events(root).exists(_.kind == "workflow"))
  }

  test("steps drawn with the mouse change only their own lines, and a circle is not made") {
    val text = "# checks before a release\ncheck: problems\ntest: tests after check  # slow\n"
    val added = Workflow.Edit.add(text, "report")
    assertEquals(added, text + "report: report\n")
    assertEquals(Workflow.Edit.add(added, "report"), added + "report2: report\n")
    val linked = Workflow.Edit.link(added, "test", "report")
    assertEquals(linked, text + "report: report after test\n")
    assertEquals(Workflow.Edit.link(linked, "report", "check"), linked, "check would wait for itself in a circle")
    assertEquals(
      Workflow.Edit.unlink(linked, "check", "test"),
      "# checks before a release\ncheck: problems\ntest: tests  # slow\nreport: report after test\n"
    )
    assertEquals(Workflow.Edit.remove(linked, "test"), "# checks before a release\ncheck: problems\nreport: report\n")
  }

  test("an agent step has its task in quotes, and without an assistant it cannot pass") {
    val steps = Workflow.parse("check: problems\nfix: agent \"make the tests pass\" after check retry 1\n").fold(
      fail(_),
      identity
    )
    assertEquals(steps.last, Workflow.Step("fix", "agent", Vector("check"), 1, "make the tests pass"))
    assertEquals(Workflow.written(steps.last), "fix: agent \"make the tests pass\" after check retry 1")
    assert(Workflow.parse("fix: agent after check\n").left.exists(_.contains("needs its task in quotes")))
    assertEquals(Workflow.Edit.add("", "agent"), "agent: agent \"describe the task\"\n")
    val root = Files.createTempDirectory("aivrelon-workflow-agent").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    val (passed, words) = Workflow.perform(() => Project.scan(root), false, (_, _) => None)(steps.last, Vector.empty)
    assertEquals(passed, Some(false))
    assert(words.contains("no assistant"), words)
  }

  test("an agent step reads what it asks for and leaves its answer as a proposal") {
    val root = Files.createTempDirectory("aivrelon-workflow-agent").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    Files.writeString(root.resolve("b.txt"), "bee\n")
    var asked = Vector.empty[String]
    val answers = Iterator(
      """{"read": ["b.txt"]}""",
      """{"title": "Bee in a", "changes": [{"file": "a.txt", "content": "one\nbee\n"}]}"""
    )
    val played = new AiProvider:
      def name = "Played"
      def capabilities = AiProvider.Capabilities(false, Vector.empty)
      def ask(text: String): AiRequest =
        asked :+= text
        val answer = answers.next()
        new AiRequest:
          val result = java.util.concurrent.CompletableFuture.completedFuture(CliResult(0, answer, "", false, false))
          def cancel(): Unit = ()
    val step = Workflow.Step("fix", "agent", Vector.empty, task = "Put b into a")
    val (passed, words) =
      Workflow.perform(() => Project.scan(root), false, (_, _) => None, agent = Some(played))(step, Vector.empty)
    assertEquals(passed, Some(true), words)
    assert(words.contains("accept it in Proposals"), words)
    assert(asked(1).contains("--- b.txt\nbee"))
    assertEquals(ChangeSets.proposals(root).map(_.title), Vector("Bee in a (workflow step fix, Played)"))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\n")
  }

  test("an answer about files saved while the assistant thought is not proposed, and Stop ends the question") {
    val root = Files.createTempDirectory("aivrelon-workflow-agent").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    def provider(work: java.util.concurrent.CompletableFuture[CliResult] => Unit) = new AiProvider:
      def name = "Played"
      def capabilities = AiProvider.Capabilities(false, Vector.empty)
      def ask(text: String): AiRequest = new AiRequest:
        val result = java.util.concurrent.CompletableFuture[CliResult]()
        def cancel(): Unit = result.complete(CliResult(-1, "", "", true, false))
        work(result)
    val answer = """{"title": "Two", "changes": [{"file": "a.txt", "content": "two\n"}]}"""
    val step = Workflow.Step("fix", "agent", Vector.empty, task = "Make it two")
    // The person saves a.txt while the question is out.
    val saved = provider { result =>
      Files.writeString(root.resolve("a.txt"), "mine\n")
      Files.setLastModifiedTime(
        root.resolve("a.txt"),
        java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000)
      )
      result.complete(CliResult(0, answer, "", false, false))
    }
    val (passed, words) =
      Workflow.perform(() => Project.scan(root), false, (_, _) => None, agent = Some(saved))(step, Vector.empty)
    assertEquals(passed, Some(false), words)
    assert(words.startsWith("changed while the assistant was answering") && words.endsWith(": a.txt"), words)
    assert(ChangeSets.proposals(root).isEmpty)
    // Stop while the question is out: the question itself is cancelled, and nothing is proposed.
    val job = Jobs.Job("w", "workflow")
    val waiting = provider(_ => Thread.ofVirtual().start(() => { Thread.sleep(100); job.cancel() }))
    val (stoppedPassed, stoppedWords) =
      Workflow.perform(() => Project.scan(root), false, (_, _) => None, job = Some(job), agent = Some(waiting))(
        step,
        Vector.empty
      )
    assertEquals(stoppedPassed -> stoppedWords, Some(false) -> "stopped")
    assert(ChangeSets.proposals(root).isEmpty)
  }

  // spec: aivrelon-179/AC-7.2.1
  test("a file the assistant read and the person edited meanwhile keeps the edit, and the touching part is redone") {
    val root = Files.createTempDirectory("aivrelon-workflow-hand").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\ntwo\nthree\n")
    var asked = Vector.empty[String]
    val answers = Iterator(
      """{"read": ["a.txt"]}""",
      """{"title": "Bigger", "changes": [{"file": "a.txt", "content": "one\nTWO\nthree\n"}]}""",
      """{"title": "Bigger again", "changes": [{"file": "a.txt", "content": "one\n2 (TWO)\nthree\n"}]}"""
    )
    val played = new AiProvider:
      def name = "Played"
      def capabilities = AiProvider.Capabilities(false, Vector.empty)
      def ask(text: String): AiRequest =
        asked :+= text
        // The person changes the same line while the second question is out.
        if asked.size == 2 then Files.writeString(root.resolve("a.txt"), "one\n2\nthree\n")
        val answer = answers.next()
        new AiRequest:
          val result = java.util.concurrent.CompletableFuture.completedFuture(CliResult(0, answer, "", false, false))
          def cancel(): Unit = ()
    val step = Workflow.Step("fix", "agent", Vector.empty, task = "Make two bigger")
    val (passed, words) =
      Workflow.perform(() => Project.scan(root), false, (_, _) => None, agent = Some(played))(step, Vector.empty)
    assertEquals(passed, Some(true), words)
    assert(words.contains("a part touched your edit, so it was prepared again"), words)
    assert(asked(1).contains("\"groups\""), asked(1))
    assert(asked(2).contains("one\n2\nthree"), asked(2))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\n2\nthree\n")
    val proposal = ChangeSets.proposals(root).head
    val split = ChangeGroups.refresh(root, proposal.id).toOption.get
    assert(split.groups.forall(_.conflict.isEmpty), split)
    assert(ChangeGroups.decide(root, split.id, split.groups.map(_.id).toSet, Set.empty).isRight)
    assertEquals(Files.readString(root.resolve("a.txt")), "one\n2 (TWO)\nthree\n")
  }
