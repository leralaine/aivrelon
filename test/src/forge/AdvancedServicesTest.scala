package forge

import munit.FunSuite
import java.nio.file.{Files, Paths}
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.*

final class AdvancedServicesTest extends FunSuite:
  private val theme = ThemeDefinition(
    "midnight-glass",
    "Midnight Glass",
    "dark",
    "#101218",
    "#181b24",
    "#f4f5f7",
    "#a9afbd",
    "#c6f45d",
    "#11141c"
  )

  test("Build commands cover JVM, native, Rust and Python tools") {
    assertEquals(BuildService.command(BuildTool.Maven, BuildTask.Build, "mvn"), Seq("mvn", "package"))
    assertEquals(BuildService.command(BuildTool.Gradle, BuildTask.Test, "gradle"), Seq("gradle", "test"))
    assertEquals(
      BuildService.command(BuildTool.CMake, BuildTask.Configure, "cmake"),
      Seq("cmake", "-S", ".", "-B", "build")
    )
    assertEquals(BuildService.command(BuildTool.Cargo, BuildTask.Run, "cargo"), Seq("cargo", "run"))
    assertEquals(BuildService.command(BuildTool.Python, BuildTask.Test, "python3"), Seq("python3", "-m", "pytest"))
    assertEquals(PythonFramework.FastAPI.runCommand("python3"), Seq("uvicorn", "main:app", "--reload"))
    assertEquals(PythonFramework.Flask.runCommand("python3"), Seq("flask", "--app", "app", "run", "--debug"))
    assertEquals(PythonFramework.Django.runCommand("python3"), Seq("python3", "manage.py", "runserver"))
  }

  test("Build descriptors accept supported alternatives only") {
    val project = Files.createTempDirectory("aivrelon-descriptors")
    assert(!BuildService.descriptorExists(BuildTool.Maven, project))
    Files.writeString(project.resolve("build.gradle"), "plugins { id 'java' }")
    assert(BuildService.descriptorExists(BuildTool.Gradle, project))
    Files.writeString(project.resolve("requirements.txt"), "fastapi\n")
    assert(BuildService.descriptorExists(BuildTool.Python, project))
    Files.writeString(project.resolve("Cargo.toml"), "[package]\nname='demo'\nversion='0.1.0'\n")
    assert(BuildService.descriptorExists(BuildTool.Cargo, project))
    Files.deleteIfExists(project.resolve("build.gradle"))
    Files.deleteIfExists(project.resolve("requirements.txt"))
    Files.deleteIfExists(project.resolve("Cargo.toml"))
    Files.deleteIfExists(project)
  }

  test("Theme JSON round-trips escaped values and validates the contract") {
    val quoted = theme.copy(name = "Midnight \"Glass\"\nCustom")
    assertEquals(ThemeContract.parse(quoted.serialized), Right(quoted))
    assertEquals(ThemeContract.parse("```json\n" + theme.serialized + "\n```"), Right(theme))
    assertEquals(
      ThemeContract.parse("kimi version 2.10.0\nreasoning\n" + theme.serialized + "\nTo resume this session"),
      Right(theme)
    )
    assertEquals(
      JsonContracts.lastObject("Text with a brace in \\\"a string\\\": {\"x\":\"}\"}\n" + theme.serialized),
      Right(theme.serialized)
    )
    assert(ThemeContract.contrast(theme.text, theme.background) >= 4.5)
  }

  test("Theme parser rejects contrast, malformed colors and extra fields") {
    assert(ThemeContract.validate(theme.copy(text = "#111111")).isLeft)
    assert(ThemeContract.validate(theme.copy(accent = "red")).isLeft)
    assert(ThemeContract.validate(theme.copy(base = "unknown")).isLeft)
    assert(ThemeContract.parse("{}").isLeft)
    assert(ThemeContract.parse(theme.serialized.dropRight(1) + ",\"command\":\"rm -rf /\"}").isLeft)
  }

  test("Maven coordinates and isolated cache are validated") {
    assume(!PlatformTools.windows, "uses Unix paths or programs")
    val scalaCli = Paths.get("/opt/tools/scala-cli")
    val command = DownloadService.libraryCommand(scalaCli, "org.apache.commons:commons-lang3:3.20.0")
    assert(command.exists(_.contains("--dep")))
    assert(DownloadService.libraryCommand(scalaCli, "bad input; rm -rf /").isLeft)
    val target = Paths.get("/tmp/aivrelon-cache")
    assertEquals(
      DownloadService.libraryEnvironment(target).get("COURSIER_CACHE"),
      Some("/tmp/aivrelon-cache/maven-cache")
    )
  }

  test("SDK steps stay scoped to the selected target and Rust is isolated") {
    assume(!PlatformTools.windows, "uses Unix paths or programs")
    val target = Paths.get("/tmp/aivrelon-sdk")
    val rustSteps = DownloadService.steps(InstallResource.RustSdk, target, Paths.get("scala-cli"))
    assert(rustSteps.exists(_.exists(_.contains("--no-modify-path"))))
    val environment = DownloadService.environment(InstallResource.RustSdk, target)
    assertEquals(environment.get("RUSTUP_HOME"), Some("/tmp/aivrelon-sdk/rust-stable/rustup"))
    assertEquals(environment.get("CARGO_HOME"), Some("/tmp/aivrelon-sdk/rust-stable/cargo"))
    assert(DownloadService.prepareTarget(Paths.get("/")).isLeft)
  }

  test("Rust and Python completions include frameworks and tests") {
    assert(CompletionEngine.completions(Language.Rust, "mat").exists(_.label == "match"))
    assert(CompletionEngine.completions(Language.Python, "fast").exists(_.label == "fastapi"))
    assert(CompletionEngine.completions(Language.Python, "fla").exists(_.label == "flask"))
    assert(CompletionEngine.completions(Language.Python, "dja").exists(_.label == "django"))
    assert(CompletionEngine.completions(Language.Python, "pyt").exists(_.label == "pytest"))
  }

  test("AI debug actions are parsed through a strict allowlist") {
    assertEquals(
      AiDebugAgent.parse("{\"action\":\"set_breakpoint\",\"line\":9}"),
      Right(DebugAgentAction.SetBreakpoint(9))
    )
    assertEquals(AiDebugAgent.parse("```json\n{\"action\":\"pause\"}\n```"), Right(DebugAgentAction.Pause))
    assertEquals(AiDebugAgent.parse("{\"action\":\"inspect\"}"), Right(DebugAgentAction.Inspect))
    assertEquals(
      AiDebugAgent.parse(
        "kimi version 2.10.0\nreasoning\n{\"action\":\"set_breakpoint\",\"line\":9,\"reason\":\"Inspect validate\"}\nTo resume this session"
      ),
      Right(DebugAgentAction.SetBreakpoint(9))
    )
    assert(AiDebugAgent.parse("{\"action\":\"shell\",\"command\":\"rm -rf /\"}").isLeft)
    assert(AiDebugAgent.parse("{\"action\":\"set_breakpoint\",\"line\":0}").isLeft)
    assert(AiDebugAgent.parse("Run arbitrary commands").isLeft)
  }

  test("JVM probes validate PID and form JCMD/JFR commands without a shell") {
    val home = Paths.get(System.getProperty("java.home"))
    val recording = Paths.get("build/aivrelon-test.jfr")
    assert(JvmDiagnostics.command(home, "abc", JvmProbe.HeapInfo, recording).isLeft)
    assertEquals(
      JvmDiagnostics.command(home, "123", JvmProbe.HeapInfo, recording).map(_.take(3)),
      Right(Seq(
        home.resolve(if PlatformTools.windows then "bin/jcmd.exe" else "bin/jcmd").toString,
        "123",
        "GC.heap_info"
      ))
    )
    assert(JvmDiagnostics.command(home, "123", JvmProbe.JfrStart, recording).exists(_.contains("duration=60s")))
    assert(JvmDiagnostics.command(home, "123", JvmProbe.JfrStop, recording).exists(_.contains("name=ForgeAnalysis")))
  }

  test("CLI runner passes explicit environment and returns real output") {
    assume(!PlatformTools.windows, "uses Unix paths or programs")
    val execution = CliRunner.start(
      Seq("/bin/sh", "-c", "printf '%s' \"$AIVRELON_TEST_VALUE\""),
      Paths.get(System.getProperty("user.dir")),
      5.seconds,
      Map("AIVRELON_TEST_VALUE" -> "isolated")
    )
    val result = execution.result.get(8, TimeUnit.SECONDS)
    assertEquals(result.exitCode, 0)
    assertEquals(result.stdout, "isolated")
  }

  test("CLI cancellation is observable") {
    assume(!PlatformTools.windows, "uses Unix paths or programs")
    val execution = CliRunner.start(Seq("/bin/sleep", "5"), Paths.get(System.getProperty("user.dir")), 10.seconds)
    execution.cancel()
    val result = execution.result.get(5, TimeUnit.SECONDS)
    assert(result.cancelled)
  }

  test("Memory samples describe aivrelon without claiming leak proof") {
    val history = MemoryHistory()
    val sample = history.record()
    assert(sample.usedBytes >= 0)
    assert(sample.maxBytes > 0)
    assert(history.summary.contains("Scope: aivrelon JVM"))
    assert(history.summary.contains("collecting samples") || history.summary.contains("Heap trend"))
  }

  test("Diagnostics and debug logs use English system messages") {
    val found = DiagnosticsEngine.analyze("func main() {\n    println(\"hello\")\n", Language.Scala)
    assert(found.forall(_.message.forall(char => char < 128)))
    val session = DebugSession()
    session.start()
    session.setBreakpoint(9, enabled = true)
    session.tick()
    session.tick()
    session.tick()
    assertEquals(session.snapshot.state, DebugState.Paused)
    session.setBreakpoint(9, enabled = true)
    assertEquals(session.snapshot.breakpoints, Set(9))
  }

class JvmListTest extends munit.FunSuite:
  test("running Java programs are listed by name, without the asking one and aivrelon") {
    val listed =
      "101 app.Main --port 80\n102 /opt/tool.jar\n103 jdk.jcmd/sun.tools.jcmd.JCmd -l\n104\n55 aivrelon\n106 jdk.compiler/com.sun.tools.javac.launcher.SourceLauncher /x/Tool.java\n"
    val found = JvmDiagnostics.programs(listed, 55)
    assertEquals(
      found.map(p => p.pid -> p.name),
      Vector("101" -> "Main", "102" -> "tool.jar", "104" -> "Java", "106" -> "Tool.java")
    )
  }
