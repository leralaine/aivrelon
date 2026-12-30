package forge

import java.nio.file.{Files, Path}

class BattleTest extends munit.FunSuite:
  private def project(): Path =
    val root = Files.createTempDirectory("aivrelon-battle").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\ntwo\n")
    root

  test("answers are tried in copies and only the chosen one is proposed") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies")
    val said = """Here it is:
      |```json
      |{"title": "Change", "changes": [{"file": "a.txt", "content": "one\nthree\nfour\n"}]}
      |```""".stripMargin
    val result = Battle.attempt(root, "A", Right(said), runTests = false, 3, into)
    assertEquals(result.problem, "")
    assertEquals((result.added, result.removed), (2, 1))
    assertEquals(Files.readString(result.copy.get.resolve("a.txt")), "one\nthree\nfour\n")
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
    assert(Battle.choose(root, result).isRight)
    assertEquals(ChangeSets.proposals(root).size, 1)
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
  }

  test("an answer is not proposed over files that changed since it was made") {
    val root = project()
    val result = Battle.attempt(
      root,
      "A",
      Right("""{"changes": [{"file": "a.txt", "content": "x\n"}]}"""),
      false,
      0,
      Files.createTempDirectory("aivrelon-copies")
    )
    Files.writeString(root.resolve("a.txt"), "edited meanwhile\n")
    assert(Battle.choose(root, result).left.exists(_.contains("a.txt")))
    assertEquals(ChangeSets.proposals(root), Vector.empty)
  }

  test("skipped tests are not passed tests") {
    def one(state: TestState) = TestResult(None, "t", state, 0, "", None)
    assertEquals(Battle.verdict(Vector(one(TestState.Skipped)), false)._2, Some(false))
    assertEquals(
      Battle.verdict(Vector(one(TestState.Passed), one(TestState.Skipped)), false),
      "1 of 2 passed, 1 skipped" -> Some(true)
    )
  }

  test("edits saved while the assistants were answering are not overwritten") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies")
    val base = Copies.make(root, "battle-base", into).toOption.get
    Files.writeString(root.resolve("a.txt"), "edited while asking\n")
    val result =
      Battle.attempt(base, "A", Right("""{"changes": [{"file": "a.txt", "content": "x\n"}]}"""), false, 0, into)
    assert(Battle.choose(root, result).left.exists(_.contains("a.txt")))
  }

  test("a wrong answer and a file outside the project are refused") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies")
    assert(Battle.attempt(root, "A", Right("I cannot"), false, 0, into).answer.isEmpty)
    val outside =
      Battle.attempt(root, "B", Right("""{"changes": [{"file": "../x", "content": "1"}]}"""), false, 0, into)
    assert(outside.problem.nonEmpty)
    assertEquals(Copies.list(into), Vector.empty)
    assert(Battle.choose(root, outside).isLeft)
  }

  test("the question holds the task and the chosen files only") {
    val root = project()
    Files.writeString(root.resolve("secret.txt"), "hidden-words")
    val asked = Battle.prompt(root, "Do it", Vector("a.txt"), Vector("a.txt", "secret.txt"))
    assert(asked.contains("Task: Do it") && asked.contains("--- a.txt") && !asked.contains("hidden-words"))
  }

  test("an assistant may ask for files of the project, and only for those") {
    val known = Vector("a.txt", "src/b.txt")
    assertEquals(
      Battle.reply("""Let me look: {"read": ["src/b.txt", "../etc/passwd", "src/b.txt"]}""", known),
      Battle.Reply.Read(Vector("src/b.txt"))
    )
    assert(Battle.reply("""{"read": ["/etc/passwd"]}""", known).isInstanceOf[Battle.Reply.Broken])
    assert(Battle.reply(
      """{"title": "T", "changes": [{"file": "a.txt", "content": "x"}]}""",
      known
    ).isInstanceOf[Battle.Reply.Changes])
    assert(Battle.reply("I am not sure", known).isInstanceOf[Battle.Reply.Broken])
  }

  test("the question after a read shows the asked files, and a repair says what was wrong") {
    val root = project()
    Files.writeString(root.resolve("b.txt"), "bee")
    val first = Battle.prompt(root, "Do it", Vector("a.txt"), Vector("a.txt", "b.txt"))
    assert(first.contains("\"read\"") && !first.contains("--- b.txt"))
    val second = Battle.prompt(root, "Do it", Vector("a.txt", "b.txt"), Vector("a.txt", "b.txt"), more = false)
    assert(second.contains("--- b.txt\nbee") && !second.contains("\"read\""))
    val repair =
      Battle.prompt(root, "Do it", Vector("a.txt"), Vector("a.txt"), repair = Some("the file ../x is outside"))
    assert(repair.contains("Your last answer could not be used: the file ../x is outside"))
  }

  test("a result tells that the assistant read more and repaired its answer") {
    val result = Battle.Result(
      "A",
      Some(Battle.Answer("T", Vector("a.txt" -> Some("x")))),
      None,
      1,
      0,
      "not run",
      None,
      2,
      "",
      read = 2,
      repaired = 1
    )
    assertEquals(result.summary, "A: 1 files, +1 −0, tests: not run, 2s, read 2 more files, repaired its answer")
  }
