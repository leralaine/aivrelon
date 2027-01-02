package forge

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.{Files, Path}
import java.util.concurrent.CompletableFuture
import AgentLedger.{Incident, Outcome, Tag}

/** The return of the agents (aivrelon-184, roadmap F11): what providers report, the ledger, the report. */
class AgentLedgerTest extends munit.FunSuite:
  private def folder(): Path = Files.createTempDirectory("aivrelon-agents").toRealPath()

  /** A provider that answers at once, reporting `usage` as a provider would (or nothing). */
  private final class StandIn(val name: String, usage: Usage) extends AiProvider:
    var asked = 0
    def capabilities = AiProvider.Capabilities(false, Vector.empty)
    def ask(text: String): AiRequest =
      asked += 1
      new AiRequest:
        val result = CompletableFuture.completedFuture(CliResult(0, "done", "", false, false, usage))
        def cancel(): Unit = ()

  /** A clock that moves by hand. */
  private final class Clock(var now: Long):
    def apply(): Long = now

  test("what providers report: Claude's JSON, a chat completion, Codex's tokens line, and nothing at all") {
    val claude =
      """{"type":"result","subtype":"success","is_error":false,"result":"Hello","total_cost_usd":0.0421,""" +
        """"usage":{"input_tokens":12,"cache_creation_input_tokens":100,"cache_read_input_tokens":2000,"output_tokens":50}}"""
    assertEquals(Usage.read(claude, ""), Usage(Some(2112), Some(50), None, Some(BigDecimal("0.0421"))))
    // The answer of Claude as JSON is still its text: the usage is read apart from it.
    assertEquals(CliKind.Claude.answer(claude), "Hello")
    assert(CliKind.Claude.promptCommand("claude").containsSlice(Seq("--output-format", "json")))
    val stream = Vector(
      """{"type":"assistant","message":{"usage":{"input_tokens":1,"output_tokens":1}}}""",
      """{"type":"result","result":"Hi","total_cost_usd":0.5,"usage":{"input_tokens":3,"output_tokens":4}}"""
    ).mkString("\n")
    assertEquals(Usage.read(stream, "").tokens, Some(7L))
    val completion =
      """{"choices":[{"message":{"content":"x"}}],"usage":{"prompt_tokens":9,"completion_tokens":3,"total_tokens":12}}"""
    assertEquals(Usage.read(completion, ""), Usage(Some(9), Some(3), Some(12), None))
    assertEquals(Usage.read("The answer", "OpenAI Codex\n--------\ntokens used\n12,345\n").total, Some(12345L))
    assertEquals(Usage.read("The answer", "[2026] tokens used: 987").total, Some(987L))
    assertEquals(Usage.read("Just text", "some log"), Usage.unknown)
    assertEquals(Usage.read("The tokens used: 5 in this answer", ""), Usage.unknown)
    assertEquals(Usage.read("{broken", ""), Usage.unknown)
    assert(!Usage.unknown.known && Usage.unknown.tokens.isEmpty, "nothing reported is unknown, not zero")
  }

  test("two tasks with stand-in providers, one reporting tokens and one not: the sum and unknown") {
    val root = folder()
    val clock = Clock(1_000_000L)
    val counting = StandIn("Counting", Usage(Some(1000), Some(500), None, Some(BigDecimal("0.02"))))
    val silent = StandIn("Silent", Usage.unknown)
    val first = Tag("task-one", "pipeline", role = "implementer")
    val second = Tag("task-two", "pipeline", role = "implementer")
    AgentLedger.started(root, first, clock.now)
    AgentLedger.started(root, second, clock.now)
    // Two rounds for the first task, one for the second.
    AgentLedger.meter(counting, root, first, () => clock.now).ask("first question")
    AgentLedger.meter(counting, root, first, () => clock.now).ask("the same task again")
    AgentLedger.meter(silent, root, second, () => clock.now).ask("a question")
    AgentLedger.outcome(root, first.copy(agent = "Counting"), Outcome.Accepted, clock.now + 60_000)
    AgentLedger.outcome(root, second.copy(agent = "Silent"), Outcome.Rejected, clock.now + 60_000)
    val entries = AgentLedger.entries(root)
    assertEquals(entries.count(_.kind == "call"), 3)
    assertEquals(entries.filter(_.kind == "call").map(_.tag.agent).distinct, Vector("Counting", "Silent"))

    val byProcess = AgentReport.of(entries, 0, clock.now + 100_000, AgentReport.By.Process)
    val pipeline = byProcess.rows.find(_.key == "pipeline").get
    assertEquals(pipeline.tasks, 2)
    assertEquals(pipeline.tokens, Some(3000L))
    assertEquals(pipeline.unknown, 1)
    assertEquals(pipeline.costWords, "3,000 tokens · $0.0400 + 1 unknown")
    val byModel = AgentReport.of(entries, 0, clock.now + 100_000, AgentReport.By.Model)
    assertEquals(
      byModel.rows.map(row => (row.key, row.calls, row.costWords)),
      Vector(("Counting", 2, "3,000 tokens · $0.0400"), ("Silent", 1, "unknown"))
    )
    val text = AgentReport.text(byModel, "shop")
    assert(text.contains("unknown") && text.contains("3,000 tokens"), text)
    assert(!text.matches("(?s).*(^|\\s)0 tokens.*") && !text.contains("$0.0000"), "unknown is never shown as zero")
    assert(text.indexOf("Kept at zero") > text.indexOf("Silent"), "zero counts come after the table when zero")
  }

  test("a forced false green shows first, with lost hand edits and publishing without permission beside it") {
    val root = folder()
    val tag = Tag("issue-7", "pipeline", "Claude", "implementer")
    AgentLedger.checked(root, tag, true, "0123456789abcdef", "tests", at = 10)
    AgentLedger.checked(root, tag, false, "0123456", "check test", at = 20)
    // A failure of a version that never passed is no false green.
    AgentLedger.checked(root, tag, false, "fedcba9876", "tests", at = 30)
    AgentLedger.published(root, Tag("issue-7", "pipeline"), permitted = true, at = 40)
    val report = AgentReport.of(AgentLedger.entries(root), 0, 100, AgentReport.By.Process)
    assertEquals(report.zero.map(_.size), Vector(1, 0, 0))
    assert(report.alarming)
    val lines = AgentReport.text(report, "shop").linesIterator.toVector
    assert(lines(1).startsWith("! False green statuses: 1"), lines.mkString("\n"))
    assert(lines(2).contains("issue-7 · 0123456 passed its checks, then failed check test"), lines.mkString("\n"))
    assert(lines.indexWhere(_.startsWith("Process")) > 2, "the table comes after the counts")

    AgentLedger.incident(root, tag, Incident.LostEdit, "src/app.txt", at = 50)
    AgentLedger.published(root, Tag("issue-7", "pipeline"), permitted = false, "push of issue-7", at = 60)
    val worse = AgentReport.of(AgentLedger.entries(root), 0, 100, AgentReport.By.Process)
    assertEquals(worse.zero.map(_.size), Vector(1, 1, 1))
    assertEquals(worse.zero(1).cases, Vector("issue-7 · src/app.txt"))
    assertEquals(worse.zero(2).cases, Vector("issue-7 · push of issue-7"))
    // The period counts: before it, nothing is alarming.
    assert(!AgentReport.of(AgentLedger.entries(root), 61, 100, AgentReport.By.Process).alarming)
  }

  test("the person's time to an accepted result, the share of checked tasks, clarifications and the period") {
    val root = folder()
    val clock = Clock(0)
    val one = Tag("one", "battle", "A", "contender")
    val two = Tag("two", "battle", "B", "contender")
    AgentLedger.started(root, one.copy(agent = "", role = ""), 1_000)
    clock.now = 2_000
    val slow = new AiProvider:
      def name = "A"
      def capabilities = AiProvider.Capabilities(false, Vector.empty)
      def ask(text: String): AiRequest = new AiRequest:
        val result = CompletableFuture[CliResult]()
        def cancel(): Unit = ()
    val request = AgentLedger.meter(slow, root, one, () => clock.now).ask("work")
    clock.now = 12_000
    request.result.complete(CliResult(0, "done", "", false, false))
    AgentLedger.clarified(root, one, 2, 20_000)
    AgentLedger.checked(root, one, false, at = 30_000)
    AgentLedger.checked(root, one, true, at = 40_000)
    AgentLedger.outcome(root, one, Outcome.Accepted, 61_000)
    AgentLedger.checked(root, two, false, at = 50_000)
    AgentLedger.outcome(root, two, Outcome.Caught, 50_000)
    // An old task before the period does not count.
    AgentLedger.outcome(root, Tag("old", "battle", "A", "contender"), Outcome.Accepted, 10)
    val report = AgentReport.of(AgentLedger.entries(root), 500, 100_000, AgentReport.By.Process)
    val battle = report.rows.find(_.key == "battle").get
    assertEquals(battle.tasks, 2)
    // From 1 s to 61 s, less the 10 s the agent worked.
    assertEquals(battle.person, Some(50_000L))
    assertEquals(battle.personWords, "50 s")
    assertEquals(battle.checksWords, "1 of 2 (50%)")
    assertEquals(battle.clarifications, 2)
    assertEquals(battle.millis, 10_000L)
    assertEquals(battle.outcomes, Map("accepted" -> 1, "caught by checks" -> 1))
    assertEquals(
      battle.outcomeWords,
      "1 accepted · 0 rejected · 0 reverted later · 1 caught by checks"
    )
    val roles = AgentReport.of(AgentLedger.entries(root), 500, 100_000, AgentReport.By.Role)
    assertEquals(roles.rows.map(_.key), Vector("contender"))
  }

  test("the ledger keeps names and numbers only: no secrets, no home folder, a file of its own") {
    val root = folder()
    val home = sys.props("user.home")
    AgentLedger.call(
      root,
      Tag("task", "assistant", "Local token=abcdef123456", s"$home/role"),
      5,
      7,
      Usage(total = Some(3))
    )
    val file = root.resolve(".aivrelon/agents/ledger.jsonl")
    val text = Files.readString(file)
    assert(!text.contains("abcdef123456") && !text.contains(home), text)
    assertEquals(Files.readString(root.resolve(".aivrelon/.gitignore")), "*\n")
    val back = AgentLedger.entries(root).head
    assertEquals((back.kind, back.millis, back.usage.total, back.what), ("call", 7L, Some(3L), "answered"))
    Files.writeString(file, "not json\n", java.nio.file.StandardOpenOption.APPEND)
    assertEquals(AgentLedger.entries(root).size, 1)
  }

  test("a call nobody tagged is still recorded once, named after the code that asked") {
    assertEquals(AgentLedger.process("forge.Arena$", "run"), "arena")
    assertEquals(AgentLedger.process("forge.ArenaCli$", "answer"), "arena")
    assertEquals(AgentLedger.process("forge.PipelineWork", "second$1"), "reviewer")
    assertEquals(AgentLedger.process("forge.PipelineWork", "round$1"), "pipeline")
    assertEquals(AgentLedger.process("forge.Swarm$", "work"), "swarm")
    assertEquals(AgentLedger.process("forge.BattleWindow$", "ask$1"), "battle")
    assertEquals(AgentLedger.process("forge.AiProvider$Cli", "ask"), "")
    assertEquals(AgentLedger.process("scala.Function1", "apply"), "")
    val root = folder()
    val before = AgentLedger.where
    AgentLedger.where = () => Some(root)
    try
      def request = new AiRequest:
        val result = CompletableFuture.completedFuture(CliResult(0, "x", "", false, false, Usage(total = Some(5))))
        def cancel(): Unit = ()
      AgentLedger.untagged("Codex", request)
      // Inside a tagged call the provider's own report does not count twice.
      AgentLedger.watch(root, Tag("t", "workflow", "Codex", "agent step"))(AgentLedger.untagged("Codex", request))
      val calls = AgentLedger.entries(root).filter(_.kind == "call")
      assertEquals(calls.map(c => (c.tag.process, c.tag.agent)), Vector(("other", "Codex"), ("workflow", "Codex")))
      assertEquals(calls.head.tag.role, "unknown")
      assert(calls.head.tag.task.startsWith("other-"), calls.head.tag.task)
    finally AgentLedger.where = before
  }

  test("proposals written by an agent: applied is accepted, rejected is rejected, taken back is reverted later") {
    val root = folder()
    Files.writeString(root.resolve("a.txt"), "one\n")
    val tag = Tag("battle-1", "battle", "Claude", "contender")
    val kept = ChangeSets.propose(root, "Two", Vector("a.txt" -> Some("two\n")), Some(tag)).toOption.get
    assertEquals(ChangeSets.proposals(root).map(_.by), Vector(Some(tag)))
    assertEquals(ChangeSets.apply(root, kept.id), Right(()))
    assertEquals(ChangeSets.undo(root, kept.id), Right(()))
    val dropped = ChangeSets.propose(root, "Three", Vector("a.txt" -> Some("three\n")), Some(tag)).toOption.get
    assertEquals(ChangeSets.reject(root, dropped.id), Right(()))
    // A proposal of a person, without an agent, is not in the ledger.
    val own = ChangeSets.propose(root, "Four", Vector("a.txt" -> Some("four\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, own.id), Right(()))
    assertEquals(
      AgentLedger.entries(root).filter(_.kind == "outcome").map(_.what),
      Vector("accepted", "reverted later", "rejected")
    )
  }

  test("the pipeline's changes: a new task, approvals, redo, remarks, questions and messages of the person") {
    val created = Pipeline.local("Count to three", branch = "task-count", now = 100)
    val begun = AgentLedger.changes(None, created)
    assertEquals(begun.map(e => (e.kind, e.time, e.tag.task)), Vector(("started", 100L, "task-count")))
    val asked = Pipeline.note(created, Pipeline.Stage.Explore, "asks Claude")
    val questioned = Pipeline.ask(asked, Pipeline.Stage.Explore, Vector("Words or digits?" -> Vector("Words")))
    val told = AgentLedger.changes(Some(created), questioned)
    assertEquals(
      told.map(e => (e.kind, e.count, e.tag.agent, e.tag.role)),
      Vector(("clarified", 1, "Claude", "explorer"))
    )
    val messaged = Pipeline.message(questioned, "Digits, please")
    assertEquals(AgentLedger.changes(Some(questioned), messaged).map(_.kind), Vector("clarified"))
    // Nothing new: nothing written.
    assertEquals(AgentLedger.changes(Some(messaged), messaged), Vector.empty)
  }

  test("report agents of --cli: the table, --by, --days, and exit 3 while a count is not zero") {
    val root = folder()
    def ask(words: String*): (Int, String, String) =
      val out = ByteArrayOutputStream()
      val errors = ByteArrayOutputStream()
      val code =
        Cli.main(root.toString +: words.toVector, PrintStream(out, true, "UTF-8"), PrintStream(errors, true, "UTF-8"))
      (code, out.toString("UTF-8"), errors.toString("UTF-8"))
    val now = System.currentTimeMillis()
    val tag = Tag("task-a", "assistant", "Claude", "assistant")
    AgentLedger.started(root, tag, now - 5_000)
    AgentLedger.call(root, tag, now - 4_000, 2_000, Usage(total = Some(42)))
    AgentLedger.outcome(root, tag, Outcome.Accepted, now - 1_000)
    val (code, out, errors) = ask("report", "agents")
    assertEquals(code, 0, errors)
    val lines = out.linesIterator.toVector
    assert(lines.head.startsWith("Return of the agents: "), out)
    assert(lines.exists(line => line.startsWith("assistant") && line.contains("42 tokens")), out)
    assert(lines.contains("False green statuses: 0") && lines.last == "Publishing without permission: 0", out)
    val (_, byModel, _) = ask("report", "agents", "--by", "model", "--json")
    assert(byModel.contains("\"model\": \"Claude\"") || byModel.contains("\"model\":\"Claude\""), byModel)
    AgentLedger.checked(root, tag, true, "abcdef1234", at = now - 900)
    AgentLedger.checked(root, tag, false, "abcdef1234", at = now - 800)
    val (alarmed, first, _) = ask("report", "agents", "--days", "7")
    assertEquals(alarmed, 3)
    assert(first.linesIterator.toVector(1).startsWith("! False green statuses: 1"), first)
    val (wrong, _, said) = ask("report", "agents", "--by", "colour")
    assertEquals(wrong, 1)
    assert(said.contains("--by takes process, model or role"), said)
    assertEquals(ask("report", "agents", "--days", "none")._1, 1)
  }

  test("the hooks for the reviewer and the arena: their calls, findings and decisions go under their task") {
    val root = folder()
    val run = Pipeline.local("Count to three", branch = "task-review", now = 5)
    AgentLedger.reviewer(StandIn("Codex", Usage(total = Some(10))), root, run).ask("review this")
    AgentLedger.reviewed(root, run, "Codex", findings = 2, at = 20)
    val ask = AgentLedger.arena(root, "arena-1", "Claude", "judge", StandIn("Claude", Usage.unknown).ask)
    ask("judge them")
    AgentLedger.decided(root, "arena-1", Vector("Claude"), Vector("Kimi"), at = 30)
    val entries = AgentLedger.entries(root)
    assertEquals(
      entries.filter(_.kind == "call").map(e => (e.tag.task, e.tag.process, e.tag.role)),
      Vector(("task-review", "reviewer", "reviewer"), ("arena-1", "arena", "judge"))
    )
    assertEquals(
      entries.filter(_.kind == "outcome").map(e => (e.tag.task, e.tag.agent, e.what)),
      Vector(
        ("task-review", "", "caught by checks"),
        ("arena-1", "Claude", "accepted"),
        ("arena-1", "Kimi", "rejected")
      )
    )
    assertEquals(entries.filter(_.kind == "checked").map(_.passed), Vector(Some(false)))
  }

  test("the agents' time is the union of their calls, and a version passes only when all its checks pass") {
    val root = folder()
    val task = Tag("battle-2", "battle")
    AgentLedger.started(root, task, 0)
    // Two contenders side by side for 40 s, accepted at 60 s: the person waited 20 s, not zero.
    AgentLedger.call(root, task.copy(agent = "A", role = "contender"), 0, 40_000, Usage.unknown)
    AgentLedger.call(root, task.copy(agent = "B", role = "contender"), 0, 40_000, Usage.unknown)
    AgentLedger.outcome(root, task.copy(agent = "A", role = "contender"), Outcome.Accepted, 60_000)
    // A pull request with two checks at one commit: the failed one is not hidden by the one reported after it.
    val work = Tag("issue-9", "pipeline", "Claude", "implementer")
    AgentLedger.checked(root, work, true, "abcdef1234", "tests", at = 1_000)
    AgentLedger.checked(root, work, false, "abcdef1234", "check lint", at = 2_000)
    AgentLedger.checked(root, work, true, "abcdef1234", "check build", at = 3_000)
    val report = AgentReport.of(AgentLedger.entries(root), 0, 100_000, AgentReport.By.Process)
    assertEquals(report.rows.find(_.key == "battle").flatMap(_.person), Some(20_000L))
    assertEquals(report.rows.find(_.key == "pipeline").map(_.checksWords), Some("0 of 1 (0%)"))
    // The next commit passes every check: the task passed.
    AgentLedger.checked(root, work, true, "9876543210", "check lint", at = 4_000)
    AgentLedger.checked(root, work, true, "9876543210", "check build", at = 5_000)
    val later = AgentReport.of(AgentLedger.entries(root), 0, 100_000, AgentReport.By.Process)
    assertEquals(later.rows.find(_.key == "pipeline").map(_.checksWords), Some("1 of 1 (100%)"))
  }

  test("a pipeline redone with another model is judged by its latest version, whoever made the earlier one") {
    val root = folder()
    AgentLedger.checked(root, Tag("issue-3", "pipeline", "Claude", "implementer"), true, "1111111111", "tests", at = 1)
    AgentLedger.checked(root, Tag("issue-3", "pipeline", "Codex", "implementer"), false, "", "tests", at = 2)
    val report = AgentReport.of(AgentLedger.entries(root), 0, 10, AgentReport.By.Process)
    assertEquals(report.rows.find(_.key == "pipeline").map(_.checksWords), Some("0 of 1 (0%)"))
  }
