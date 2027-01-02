package forge

import munit.FunSuite
import java.nio.file.{Files, Path}

final class AgentChatTest extends FunSuite:
  private def project(test: Path => Unit): Unit =
    val root = Files.createTempDirectory("aivrelon-agent").toRealPath()
    try test(root)
    finally
      Files.walk(root).sorted(java.util.Comparator.reverseOrder()).forEach(path =>
        Problems.ignore("A temporary file of a test")(Files.deleteIfExists(path))
      )

  test("R1: the dialog is sent oldest first and the oldest messages go when it is too long") {
    val history = ChatHistory(limit = 60, perTurn = 40)
    history.add(ChatTurn.Role.Person, "first question")
    history.add(ChatTurn.Role.Agent, "first answer")
    history.add(ChatTurn.Role.Person, "second question")
    val text = history.transcript
    assert(text.indexOf("second question") > text.indexOf("first answer"), text)
    assert(!text.contains("first question"), text)
    assert(text.startsWith("[1 earlier messages are left out]"), text)
    assert(text.contains("ASSISTANT:\nfirst answer"), text)
  }

  test("R1: a long message keeps its beginning and its end; another project starts over") {
    val history = ChatHistory(limit = 1000, perTurn = 100)
    history.add(ChatTurn.Role.Aivrelon, "BEGIN" + "x" * 500 + "END")
    val text = history.transcript
    assert(text.contains("BEGIN") && text.contains("END") && text.contains("characters left out"), text)
    assert(text.length < 250, text)
    history.forProject(Some(Path.of("/a")))
    assertEquals(history.turns, Vector.empty)
    history.add(ChatTurn.Role.Person, "hello")
    history.forProject(Some(Path.of("/a")))
    assertEquals(history.turns.size, 1)
    history.forProject(Some(Path.of("/b")))
    assertEquals(history.turns, Vector.empty)
  }

  test("R1: the prompt holds the instructions, the dialog and the context") {
    val history = ChatHistory()
    history.add(ChatTurn.Role.Person, "what is in a.txt?")
    val text = AgentChat.prompt("INSTRUCTIONS", history, "ACTIVE FILE CODE:\nx")
    assert(text.startsWith("INSTRUCTIONS"), text)
    assert(text.contains("CONVERSATION (oldest first):\n\nPERSON:\nwhat is in a.txt?"), text)
    assert(text.endsWith("CONTEXT OF THE LAST PERSON MESSAGE:\n\nACTIVE FILE CODE:\nx"), text)
    assert(!AgentChat.prompt("I", history, " ").contains("CONTEXT"))
  }

  test("R2: a path is inside the project unless it or a link leads out of it") {
    project { root =>
      Files.createDirectories(root.resolve("src"))
      Files.writeString(root.resolve("src/a.txt"), "alpha\nbeta\n")
      val outside = Files.createTempFile("aivrelon-outside", ".txt").toRealPath()
      try
        assertEquals(AgentChat.locate(Some(root), "src/a.txt"), Right(AgentChat.Place(root.resolve("src/a.txt"), true)))
        assertEquals(AgentChat.locate(Some(root), root.resolve("src/a.txt").toString).map(_.inside), Right(true))
        assertEquals(AgentChat.locate(Some(root), outside.toString).map(_.inside), Right(false))
        assertEquals(
          AgentChat.locate(Some(root), "src/../../" + outside.getFileName).map(_.inside).getOrElse(false),
          false
        )
        assert(AgentChat.locate(Some(root), "missing.txt").isLeft)
        assert(AgentChat.locate(None, "src/a.txt").isLeft)
        if !PlatformTools.windows then
          Files.createSymbolicLink(root.resolve("link.txt"), outside)
          assertEquals(AgentChat.locate(Some(root), "link.txt").map(_.inside), Right(false))
      finally Files.deleteIfExists(outside)
    }
  }

  test("R2: read, list and search answer with text the agent can use") {
    project { root =>
      Files.createDirectories(root.resolve("src"))
      Files.createDirectories(root.resolve("node_modules"))
      Files.writeString(root.resolve("src/a.txt"), "alpha\nNeedle here\n")
      Files.writeString(root.resolve("node_modules/b.txt"), "needle in a package\n")
      Files.write(root.resolve("picture.bin"), Array[Byte](1, 0, 2))
      val a = AgentChat.locate(Some(root), "src/a.txt").toOption.get
      val read = AgentChat.read(a, Some(root))
      assert(read.startsWith("Read src/a.txt (2 lines):\nalpha\nNeedle here"), read)
      val binary = AgentChat.read(AgentChat.locate(Some(root), "picture.bin").toOption.get, Some(root))
      assert(binary.contains("binary file of 3 bytes"), binary)
      val listed = AgentChat.list(AgentChat.locate(Some(root), ".").toOption.get, Some(root))
      assert(listed.contains("node_modules/\nsrc/\npicture.bin"), listed)
      val found = AgentChat.search(root, "needle")
      assert(found.contains("src/a.txt:2: Needle here"), found)
      assert(!found.contains("node_modules"), found)
      assert(AgentChat.search(root, "nothing like this").contains("nothing found"))
    }
  }

  test("R2: a long file is cut") {
    project { root =>
      Files.writeString(root.resolve("big.txt"), "y" * (AgentChat.fileMost + 10))
      val text = AgentChat.read(AgentChat.locate(Some(root), "big.txt").toOption.get, Some(root))
      assert(text.endsWith(s"[Only the first ${AgentChat.fileMost} of ${AgentChat.fileMost + 10} bytes are shown]"))
    }
  }

  test("R2, R3: Plan only may read but not act; the other modes are told to propose actions") {
    val task = AiTask(Vector("git", "status", "--short"), "/usr/bin/git")
    val plan = AgentChat.instructions(AccessMode.Plan, Vector.empty, canEdit = false)
    assert(plan.contains("\"aivrelon\":\"read\"") && plan.contains("\"aivrelon\":\"search\""), plan)
    assert(plan.contains("cannot run commands"), plan)
    assert(!plan.contains("\"aivrelon\":\"run\""), plan)
    val partial = AgentChat.instructions(AccessMode.Partial, Vector(task), canEdit = true)
    assert(partial.contains("asks for permission"), partial)
    assert(partial.contains("git status --short"), partial)
    assert(partial.contains("\"aivrelon\":\"edit\"") && partial.contains("\"aivrelon\":\"read\""), partial)
    assert(!AgentChat.instructions(AccessMode.Ask, Vector.empty, canEdit = false).contains("\"aivrelon\":\"edit\""))
  }

  test("R2, R3, R4: requests to look, other commands and fenced JSON are understood") {
    val task = AiTask(Vector("git", "status", "--short"), "/usr/bin/git")
    def parse(text: String, others: Boolean = false) = Proposals.parse(text, Vector(task), false, others)
    assertEquals(parse("""{"aivrelon":"read","path":"src/a.txt"}"""), Some(Proposal.Read("src/a.txt")))
    assertEquals(parse("""{"aivrelon":"list","path":"."}"""), Some(Proposal.Folder(".")))
    assertEquals(parse("""{"aivrelon":"search","text":"def main"}"""), Some(Proposal.Search("def main")))
    assertEquals(parse("""{"aivrelon":"read","path":" "}"""), None)
    assertEquals(parse("""{"aivrelon":"read","path":"a","more":"b"}"""), None)
    assertEquals(parse("""{"aivrelon":"read"}"""), None)
    assertEquals(
      parse("```json\n{\"aivrelon\":\"read\",\"path\":\"a\"}\n```"),
      Some(Proposal.Read("a"))
    )
    val other = """{"aivrelon":"run","argv":["npm","run","lint"]}"""
    assertEquals(parse(other), None)
    assertEquals(parse(other, others = true), Some(Proposal.Other(Vector("npm", "run", "lint"))))
    assertEquals(
      parse("""{"aivrelon":"run","argv":["git","status","--short"]}""", others = true),
      Some(Proposal.Run(task))
    )
    assertEquals(parse("""{"aivrelon":"run","argv":[]}""", others = true), None)
  }

  test("R3: a proposed program is found inside the project or by its whole path") {
    assume(!PlatformTools.windows, "An executable bit is what makes a program here")
    project { root =>
      val script = root.resolve("run.sh")
      Files.writeString(script, "#!/bin/sh\n")
      assertEquals(AgentChat.program(Some(root), "./run.sh"), None)
      script.toFile.setExecutable(true)
      assertEquals(AgentChat.program(Some(root), "./run.sh"), Some(script.toString))
      assertEquals(AgentChat.program(None, script.toString), Some(script.toString))
      assertEquals(AgentChat.program(Some(root), "no-such-program-here"), None)
    }
  }

  test("R5: the dialog is kept in .aivrelon and comes back, the newest part of it when it is long") {
    project { root =>
      val turns = Vector(ChatTurn(ChatTurn.Role.Person, "hello"), ChatTurn(ChatTurn.Role.Agent, "hi \"there\"\nline"))
      ChatStore.save(root, turns)
      assertEquals(ChatStore.load(root), turns)
      assertEquals(Files.readString(root.resolve(".aivrelon/.gitignore")), "*\n")
      val old = ChatStore.ticket()
      ChatStore.save(root, Vector(ChatTurn(ChatTurn.Role.Person, "newer")))
      ChatStore.save(root, turns, old)
      assertEquals(ChatStore.load(root).map(_.text), Vector("newer"), "a late older save writes nothing")
      val long = Vector.tabulate(10)(at => ChatTurn(ChatTurn.Role.Aivrelon, at.toString + "x" * 30000))
      ChatStore.save(root, long)
      val back = ChatStore.load(root)
      assert(back.nonEmpty && back.size < 10 && back.last.text.startsWith("9"), back.map(_.text.take(2)).toString)
      // A reading of a file near the limit of the reader is shortened before it is counted: the question before it and
      // the answer after it stay.
      val reading = Vector(
        ChatTurn(ChatTurn.Role.Person, "What does Big.txt say?"),
        ChatTurn(ChatTurn.Role.Aivrelon, "Read Big.txt (1 lines):\n" + "y" * 200000),
        ChatTurn(ChatTurn.Role.Agent, "It says y.")
      )
      ChatStore.save(root, reading)
      val kept = ChatStore.load(root)
      assertEquals(kept.map(_.role), reading.map(_.role))
      assertEquals(kept.head.text, "What does Big.txt say?")
      assert(kept(1).text.length < 41000 && kept(1).text.contains("characters left out"), kept(1).text.length.toString)
      Files.writeString(root.resolve(ChatStore.name), "not json")
      assertEquals(ChatStore.load(root), Vector.empty)
    }
  }

  test("R5: another project brings its own dialog") {
    val history = ChatHistory()
    val stored = Map(Path.of("/a") -> Vector(ChatTurn(ChatTurn.Role.Person, "from a")))
    assert(history.forProject(Some(Path.of("/a")), root => stored.getOrElse(root, Vector.empty)))
    assertEquals(history.turns.map(_.text), Vector("from a"))
    assert(!history.forProject(Some(Path.of("/a")), _ => fail("read again")))
    assert(history.forProject(Some(Path.of("/b")), root => stored.getOrElse(root, Vector.empty)))
    assertEquals(history.turns, Vector.empty)
  }

  test("aivrelon-176: the request carries the rules, the decisions, the files read and the parts, and lists the same") {
    project { root =>
      Files.writeString(root.resolve("AGENTS.md"), "Use Threads only.\n")
      Files.writeString(root.resolve("notes.txt"), "token = \"abcd1234efgh\"\nblue\n")
      val history = ChatHistory(limit = 2_000, perTurn = 1_000)
      history.add(ChatTurn.Role.Aivrelon, ChatTurn.approved + "Started git status.")
      // Many messages: the approved action falls out of the transcript but stays in its own part.
      (1 to 40).foreach(at => history.add(ChatTurn.Role.Person, s"question $at " + "q" * 50))
      val place = AgentChat.locate(Some(root), "notes.txt").toOption.get
      history.add(AgentChat.reading(place, Some(root)))
      val (text, context) = AgentChat.request(
        "INSTRUCTIONS",
        history,
        Vector(AgentChat.Given(
          SentContext.Part.File,
          "Main.scala",
          "object Main",
          "v1",
          "ACTIVE FILE CODE (Main.scala)"
        )),
        ProjectRules.find(root),
        "Claude"
      )
      assert(text.contains("PROJECT RULES") && text.contains("--- AGENTS.md\nUse Threads only."), text)
      assert(text.contains("ACTIONS THE PERSON APPROVED") && text.contains("Approved: Started git status."), text)
      assert(text.contains("earlier messages are left out"), text)
      assert(text.contains("ACTIVE FILE CODE (Main.scala):\nobject Main"), text)
      assert(!text.contains("abcd1234efgh") && text.contains("[secret removed]"), text)
      val lines = ContextView.lines(context)
      assert(lines.exists(_.startsWith("  AGENTS.md @" + ContextPack.version("Use Threads only.\n"))), lines)
      assert(lines.contains("  Actions the person approved · 29 characters"), lines)
      val notes = context.items.find(_.name == "notes.txt").get
      assertEquals(notes.version, ContextPack.version(Files.readAllBytes(root.resolve("notes.txt"))))
      assertEquals(notes.removed, Vector("a quoted password or key, line 2"))
      val dialog = context.of(SentContext.Part.Dialog).head
      assertEquals(dialog.fit, SentContext.Fit.Shortened)
      assert(dialog.why.contains("earlier messages left out"), dialog.why)
      assertEquals(context.items.find(_.name == "Main.scala").map(_.version), Some("v1"))
      assertEquals(context.model, "Claude")
    }
  }

  test("aivrelon-176: approved actions outlive the messages kept; the dialog file keeps the context of an answer") {
    val history = ChatHistory()
    history.add(ChatTurn.Role.Aivrelon, ChatTurn.approved + "Edited a.txt in memory.")
    (1 to ChatHistory.most + 10).foreach(at => history.add(ChatTurn.Role.Person, s"message $at"))
    assertEquals(history.turns.size, ChatHistory.most + 1)
    assertEquals(history.decisions, Vector(ChatTurn.approved + "Edited a.txt in memory."))
    project { root =>
      val context = SentContext(Vector(SentContext.Item(SentContext.Part.Rules, "AGENTS.md", "abc", 3, 3)), "Claude", 7)
      val turns = history.turns :+
        ChatTurn(ChatTurn.Role.Aivrelon, "Read a.txt (1 lines):\nx", "a.txt", "v9") :+
        ChatTurn(ChatTurn.Role.Agent, "It says x.", context = Some(context))
      ChatStore.save(root, turns)
      val back = ChatStore.load(root)
      assertEquals(back.head.text, ChatTurn.approved + "Edited a.txt in memory.")
      assertEquals(back.last.context, Some(context))
      assertEquals(back(back.size - 2).file, "a.txt")
      assertEquals(back(back.size - 2).version, "v9")
    }
  }

  test("aivrelon-176: the instructions ask for facts with their place apart from assumptions") {
    assert(AgentChat.instructions(AccessMode.Plan, Vector.empty, false).contains("Assumption:"))
  }
