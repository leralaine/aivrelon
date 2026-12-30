package forge

import java.nio.file.Files

class AiSetupTest extends munit.FunSuite:
  import AiSetup.System.*
  test("every AI is installed with the command of its maker and signs in by its own words") {
    for kind <- CliKind.values; system <- AiSetup.System.values do
      assert(AiSetup.install(kind, system).nonEmpty)
    assert(AiSetup.install(CliKind.Claude, Windows).contains("install.ps1"))
    assertEquals(AiSetup.signIn(CliKind.Claude, "/a b/claude", Mac), "'/a b/claude' auth login")
    assertEquals(AiSetup.signInByUse("/a b/claude", Mac), "'/a b/claude' auth login --console")
    assertEquals(AiSetup.signIn(CliKind.ChatGPT, "C:\\n\\codex.cmd", Windows), "call \"C:\\n\\codex.cmd\" login")
    assert(AiSetup.asksToSignIn("Error: Not logged in. Please run /login") && !AiSetup.asksToSignIn("Disk is full"))
  }
  test("the command is shown in a terminal of the system") {
    val folder = Files.createTempDirectory("aivrelon-ai-")
    val (script, start) = AiSetup.terminal(
      "echo hello",
      Linux,
      name => Option.when(name == "konsole")("/usr/bin/konsole"),
      folder
    ).toOption.get
    assertEquals(start, Vector("/usr/bin/konsole", "-e", script.toString))
    assert(Files.readString(script).contains("\necho hello\n"))
    assert(AiSetup.terminal("x", Linux, _ => None, folder).isLeft)
    assert(AiSetup.terminal("x", Windows, _ => None, folder).toOption.get._2.startsWith(Vector("cmd", "/c", "start")))
  }
  test("a chosen file comes before what is found") {
    val program = Files.createTempFile("claude-", ".sh")
    program.toFile.setExecutable(true)
    val before = CliLocator.chosen
    try
      CliLocator.chosen = kind => Option.when(kind == CliKind.Claude)(program.toString)
      assertEquals(CliLocator.locate(CliKind.Claude), Some(program.toString))
    finally CliLocator.chosen = before
  }
