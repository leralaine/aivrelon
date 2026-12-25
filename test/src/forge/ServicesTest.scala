package forge

import munit.FunSuite

final class ServicesTest extends FunSuite:
  test("ChatGPT uses bundled Codex without exposing the prompt in process arguments") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    val bundled = "/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex"
    assertEquals(CliLocator.findExecutable(CliKind.ChatGPT, "/usr/bin", "/home/test", _ == bundled), Some(bundled))
    val command = CliKind.ChatGPT.promptCommand(bundled)
    assertEquals(command.take(2), Seq(bundled, "exec"))
    assert(command.contains("read-only") && command.contains("--ephemeral"))
    assertEquals(command.last, "-")
    assertEquals(TerminalParser.parse("codex --version"), TerminalCommand.CliVersion(CliKind.ChatGPT))
  }

  test("CLI receives UTF-8 multiline prompts through standard input") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    val text = "Привет, aivrelon!\n" + ("abc" * 50000)
    val run = CliRunner.start(Seq("/bin/cat"), java.nio.file.Paths.get("."), input = Some(text))
    assertEquals(run.result.get(10, java.util.concurrent.TimeUnit.SECONDS).stdout, text)
  }

  test("CliLocator finds commands in PATH and user standard directories") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    val path = "/opt/tools:/usr/bin"
    val found = CliLocator.findExecutable(CliKind.Kimi, path, "/home/test", _ == "/opt/tools/kimi")
    assertEquals(found, Some("/opt/tools/kimi"))
    val fallback = CliLocator.findExecutable(CliKind.Claude, "", "/home/test", _.endsWith(".local/bin/claude"))
    assertEquals(fallback, Some("/home/test/.local/bin/claude"))
  }

  test("Kimi and Claude use real non-interactive CLI contracts") {
    assertEquals(CliKind.Kimi.promptCommand("kimi"), Seq("kimi", "--agent-file", "aivrelon-agent.md", "--prompt", "--stdin", "--output-format", "stream-json"))
    val claude = CliKind.Claude.promptCommand("claude")
    assert(claude.contains("--print") && claude.contains("plan"))
    assertEquals(claude.takeRight(2), Seq("--tools", ""))
  }

  test("The answer of Kimi keeps its indentation") {
    val output = """{"role":"meta","type":"system.version","version":"2.11.0"}
      |{"role":"assistant","content":"if True:\n    print(1)"}
      |{"role":"meta","type":"session.resume_hint","content":"To resume"}
      |""".stripMargin
    assertEquals(CliKind.Kimi.answer(output), "if True:\n    print(1)")
    assertEquals(CliKind.Kimi.answer("plain"), "plain")
    assertEquals(CliKind.Claude.answer(output), output)
  }

  test("Kimi gets the text and an agent without tools") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    val folder = java.nio.file.Files.createTempDirectory("aivrelon-kimi-")
    val program = folder.resolve("kimi")
    java.nio.file.Files.writeString(program, "#!/bin/sh\ngrep '^tools' \"$2\"\ncat\n")
    program.toFile.setExecutable(true)
    val result = CliRunner.prompt(CliKind.Kimi, program.toString, "Привет").result.get(10, java.util.concurrent.TimeUnit.SECONDS)
    java.nio.file.Files.delete(program)
    java.nio.file.Files.delete(folder)
    assertEquals(result.stdout, "tools: []\nПривет")
  }

  test("AI prompt includes only supplied context") {
    val prompt = AiContext.buildPrompt("Inspect", AiContext.Parts(activeCode = Some("val x = 1"), terminal = None))
    assert(prompt.contains("val x = 1"))
    assert(!prompt.contains("TERMINAL OUTPUT"))
  }

  test("Debug state machine supports pause, step and stop") {
    val session = DebugSession()
    session.start()
    session.tick()
    session.pause()
    val before = session.snapshot
    session.step()
    assertEquals(session.snapshot.eventIndex, before.eventIndex + 1)
    assertEquals(session.snapshot.state, DebugState.Paused)
    session.stop()
    assertEquals(session.snapshot.state, DebugState.Stopped)
  }

  test("Breakpoint pauses execution on its line") {
    val session = DebugSession()
    session.toggleBreakpoint(9)
    session.start()
    session.tick()
    session.tick()
    session.tick()
    assertEquals(session.snapshot.state, DebugState.Paused)
    assertEquals(session.snapshot.line, 9)
  }

  test("Terminal parser routes real CLI version commands") {
    assertEquals(TerminalParser.parse("kimi --version"), TerminalCommand.CliVersion(CliKind.Kimi))
    assertEquals(TerminalParser.parse("claude --version"), TerminalCommand.CliVersion(CliKind.Claude))
    assert(TerminalParser.parse("rm -rf /").isInstanceOf[TerminalCommand.Unknown])
  }

  test("Demo SQL applies LIMIT and reports unsupported input") {
    val result = DemoSql.execute("SELECT * FROM builds LIMIT 2", DemoData.dbTables)
    assert(result.contains("2 row(s)"))
    assert(result.contains("1042"))
    assert(!result.contains("1040"))
    assert(DemoSql.execute("DROP TABLE builds", DemoData.dbTables).startsWith("ERROR"))
  }


  test("Completion and prediction are language aware") {
    assert(CompletionEngine.completions(Language.Java, "sou").exists(_.label == "sout"))
    assert(CompletionEngine.completions(Language.Go, "if e").exists(_.label == "if err"))
    assertEquals(CompletionEngine.predict(Language.Java, "System.out."), Some("println(\"\");"))
  }

  test("Import tools add known imports and remove only unused symbols") {
    val javaCode = "package demo;\nimport java.util.Optional;\nimport java.util.List;\nclass A { List<String> xs; }"
    val cleaned = Imports.removeUnused(Language.Java, javaCode)
    assert(cleaned.contains("java.util.List"))
    assert(!cleaned.contains("java.util.Optional"))
    val withImport = Imports.put(Language.Java, "class A { List<String> xs; }", "java.util.List", StarLimits())
    assert(withImport.contains("import java.util.List"))
    val go = Imports.put(Language.Go, "package main\nfunc main() { fmt.Println(\"ok\") }", "fmt", StarLimits())
    assert(go.contains("\"fmt\""))
  }

  test("Diagnostics produce a deterministic quick fix") {
    val code = "func main() {\n    println(\"hello\")\n"
    val found = DiagnosticsEngine.analyze(code)
    assert(found.nonEmpty)
    assert(found.head.fixedCode.exists(_.contains("func main() {}")))
  }
