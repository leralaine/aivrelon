package forge

import java.nio.file.{Files, Path}
import RunScope.{Ask, Sandbox, Scope}

/** What a run may do (aivrelon-178, F2): the scope, the sandbox of the system and the words before a run. */
class RunScopeTest extends munit.FunSuite:
  /** The folders stand outside the temporary folders of the system, which every run may write in: the copies of the
    * pipeline stand in the home folder. `.scala-build` of the project is ignored by Git.
    */
  private def folders(): (Path, Path) =
    val base = Files.createDirectories(Path.of(".scala-build", "aivrelon-scope-tests").toAbsolutePath)
    val top = Files.createTempDirectory(base, "scope").toRealPath()
    val copy = Files.createDirectories(top.resolve("copy"))
    top -> copy

  private val writeBeside = Vector("/bin/sh", "-c", "echo leaked > ../beside.txt")

  // spec: aivrelon-178/AC-2.1
  test("with the sandbox a check that writes beside the copy does not write, and the run names the reason") {
    assume(!PlatformTools.windows, "the check is a shell script")
    assume(RunScope.current.available, "no sandbox here: " + RunScope.current)
    val (top, copy) = folders()
    val scope = Scope(copy)
    val process = RunScope.builder(scope, RunScope.current, writeBeside).redirectErrorStream(true).start()
    val output = String(process.getInputStream.readAllBytes())
    val exit = process.waitFor()
    assert(exit != 0, output)
    assert(!Files.exists(top.resolve("beside.txt")))
    val reason = RunScope.blocked(scope, RunScope.current, exit, output)
    assert(reason.exists(_.contains(s"writing outside $copy is not allowed")), s"$reason / $output")
    // Inside its folder it writes as before.
    val inside = RunScope.builder(scope, RunScope.current, Vector("/bin/sh", "-c", "echo ok > mine.txt")).start()
    assertEquals(inside.waitFor(), 0)
    assertEquals(Files.readString(copy.resolve("mine.txt")).trim, "ok")
    // A declared folder that is not there yet is made first, so the run may write in it.
    val cache = top.resolve("cache/deep")
    val declared = Scope(copy, writable = Vector(cache))
    val caching = RunScope.builder(declared, RunScope.current, Vector("/bin/sh", "-c", s"echo ok > '$cache/x'")).start()
    assertEquals(caching.waitFor(), 0)
    assert(Files.exists(cache.resolve("x")))
    // The found tests of the pipeline go through the same sandbox.
    val found = ToolRun(writeBeside, copy, scope = Some(scope -> RunScope.current)).result()
    assert(found.exit != 0 && !Files.exists(top.resolve("beside.txt")), found.all)
  }

  // spec: aivrelon-178/AC-2.2
  test("without a sandbox the words say so before the run, and the person may still run it") {
    assume(!PlatformTools.windows, "the check is a shell script")
    val (top, copy) = folders()
    val none = Sandbox.Missing("bubblewrap (bwrap) is not installed")
    val words = RunScope.describe(Scope(copy), none, Map("PATH" -> "/bin", "GITHUB_TOKEN" -> "x"))
    assert(words.exists(_.startsWith("Sandbox: none (bubblewrap (bwrap) is not installed)")), words.mkString("\n"))
    assert(words.exists(_.contains("NOT held")), words.mkString("\n"))
    assert(words.exists(_.contains("left out: GITHUB_TOKEN")), words.mkString("\n"))
    assertEquals(RunScope.wrap(Scope(copy), none, writeBeside), writeBeside)
    assertEquals(RunScope.builder(Scope(copy), none, writeBeside).start().waitFor(), 0)
    assert(Files.exists(top.resolve("beside.txt")))
    assertEquals(RunScope.blocked(Scope(copy), none, 1, "Operation not permitted"), None)
  }

  test("the sandbox of each system is found, and one that cannot start is said") {
    val program = Path.of("/usr/bin/sandbox-exec")
    assertEquals(RunScope.sandbox("Mac OS X", _ => Some(program), _ => true), Sandbox.Mac(program))
    assert(RunScope.sandbox("Mac OS X", _ => Some(program), _ => false).toString.contains("cannot start here"))
    assertEquals(RunScope.sandbox("Windows 11", _ => None, _ => true).available, false)
    assertEquals(
      RunScope.sandbox("Linux", _ => None, _ => true),
      Sandbox.Missing("bubblewrap (bwrap) is not installed")
    )
    val bwrap = Path.of("/usr/bin/bwrap")
    assertEquals(RunScope.sandbox("Linux", _ => Some(bwrap), _ => true), Sandbox.Bubblewrap(bwrap))
    assert(RunScope.sandbox("Linux", _ => Some(bwrap), _ => false).toString.contains("may not make namespaces"))
  }

  // spec: aivrelon-178/AC-2.1
  test("the profile and the namespace command write only in the scope and close the network unless allowed") {
    val (_, copy) = folders()
    val closed = RunScope.profile(Scope(copy))
    assert(closed.contains("(deny file-write*)") && closed.contains(s"(subpath \"$copy\")"), closed)
    assert(closed.contains("(deny network*)"), closed)
    assert(!RunScope.profile(Scope(copy, network = true)).contains("(deny network*)"))
    val bwrap = Sandbox.Bubblewrap(Path.of("/usr/bin/bwrap"))
    val words = RunScope.wrap(Scope(copy), bwrap, Vector("make", "check"))
    assert(words.containsSlice(Vector("--bind", copy.toString, copy.toString)), words.toString)
    assert(words.contains("--unshare-net") && words.takeRight(3) == Vector("--", "make", "check"), words.toString)
    assert(!RunScope.wrap(Scope(copy, network = true), bwrap, Vector("make")).contains("--unshare-net"))
  }

  test("a run gets only the declared variables: tokens stay out") {
    val (_, copy) = folders()
    val from = Map("PATH" -> "/bin", "LC_ALL" -> "C", "GITHUB_TOKEN" -> "secret", "ANTHROPIC_API_KEY" -> "k")
    assertEquals(RunScope.environment(Scope(copy), from), Map("PATH" -> "/bin", "LC_ALL" -> "C"))
    assertEquals(
      RunScope.environment(Scope(copy, environment = Vector("PATH", "GITHUB_TOKEN")), from).keySet,
      Set("PATH", "GITHUB_TOKEN")
    )
    val made = RunScope.builder(Scope(copy), Sandbox.Missing("test"), Vector("env"))
    assert(!made.environment().containsKey("GITHUB_TOKEN") || !sys.env.contains("GITHUB_TOKEN"))
    assertEquals(made.directory().toPath, copy)
    // The program is found in the tool folders aivrelon knows, as ToolRun finds it, not only in the PATH it got.
    assume(!PlatformTools.windows, "sh is a program of Unix")
    assert(Path.of(RunScope.builder(Scope(copy), Sandbox.Missing("test"), Vector("sh")).command().get(0)).isAbsolute)
  }

  // spec: aivrelon-178/AC-1.2
  test("installing, outside services and publishing are told apart from the words of a command") {
    assertEquals(RunScope.asks(Vector("npm", "install")), Set(Ask.Install))
    assertEquals(RunScope.asks(Vector("/usr/bin/python3", "-m", "pip", "install", "x")), Set(Ask.Install))
    assertEquals(RunScope.asks(Vector("git", "push", "origin")), Set(Ask.Publish))
    assertEquals(RunScope.asks(Vector("curl", "https://example.invalid")), Set(Ask.Outside))
    assertEquals(RunScope.asks(Vector("gh", "release", "create")), Set(Ask.Publish))
    assertEquals(RunScope.asks(Vector("scripts/check.sh", "--all")), Set.empty[Ask])
    assertEquals(RunScope.asks(Vector.empty), Set.empty[Ask])
  }

  // spec: aivrelon-178/AC-1.1
  test("a scope is kept with the task: it goes through JSON and back whole") {
    val scope = Scope(
      Path.of("/work/copy"),
      Vector(Vector("scripts/check.sh", "{tests}")),
      network = true,
      environment = Vector("PATH", "JAVA_HOME"),
      writable = Vector(Path.of("/cache"))
    )
    assertEquals(RunScope.read(RunScope.json(scope).toString), scope)
    assertEquals(RunScope.read("""{"folder": "/w"}"""), Scope(Path.of("/w")))
    assertEquals(scope.in(Path.of("/other")).folder, Path.of("/other"))
  }
