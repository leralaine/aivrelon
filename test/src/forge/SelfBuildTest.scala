package forge

import java.nio.file.{Files, Path}
import Recipes.{Recipe, Step}

/** Build and restart (aivrelon-178, R-0.4): only for a checkout of aivrelon, the running app stays until the new one
  * says its window is shown, and stays for good when the build or the start fails.
  */
class SelfBuildTest extends munit.FunSuite:
  private val none = RunScope.Sandbox.Missing("the tests run without one")
  private def checkout(): Path =
    val root = Files.createTempDirectory("aivrelon-self").toRealPath()
    Files.createDirectories(root.resolve("src/forge"))
    Files.writeString(root.resolve("project.scala"), "//> using scala 3\n")
    Files.writeString(root.resolve("src/forge/ForgeIde.scala"), "final class ForgeIde extends Application\n")
    Files.writeString(root.resolve("build.sh"), "#!/bin/sh\n")
    root
  private def script(path: Path, text: String): Path =
    Files.createDirectories(path.getParent)
    Files.writeString(path, "#!/bin/sh\n" + text)
    path.toFile.setExecutable(true)
    path
  private def build(root: Path, text: String, seconds: Int = 20) =
    script(root.resolve("build.sh"), text)
    val logs = root.resolveSibling(root.getFileName.toString + "-logs")
    SelfBuild.run(
      root,
      Recipe(Step.Build, Vector("./build.sh"), full = true),
      none,
      logs = logs,
      locks = logs.resolveSibling(root.getFileName.toString + "-locks"),
      seconds = seconds
    )

  // spec: aivrelon-178/AC-7.2
  test("it is offered only for a checkout of aivrelon itself") {
    assert(SelfBuild.isAivrelon(checkout()))
    val other = checkout()
    Files.writeString(other.resolve("src/forge/ForgeIde.scala"), "class Other\n")
    assert(!SelfBuild.isAivrelon(other))
    assert(!SelfBuild.isAivrelon(Files.createTempDirectory("aivrelon-self-other")))
    val own = Path.of(".").toAbsolutePath.normalize
    assume(Files.isRegularFile(own.resolve("project.scala")), "not run from the checkout")
    assert(SelfBuild.isAivrelon(own))
  }

  test("the program of the new build comes from the build's own words, or from where the build of the system puts it") {
    val root = checkout()
    val mac = script(root.resolve("release/apps.noindex/aivrelon.app/Contents/MacOS/aivrelon"), "")
    assertEquals(
      SelfBuild.program(root, s"x\nBuilt: ${root.resolve("release/apps.noindex/aivrelon.app")}\n", "Mac OS X"),
      Some(mac)
    )
    assertEquals(SelfBuild.program(root, "no words", "Mac OS X"), Some(mac))
    val linux = script(root.resolve("release/aivrelon/bin/aivrelon"), "")
    assertEquals(SelfBuild.program(root, "Built: release/aivrelon-1.0-linux-x86_64.tar.gz", "Linux"), Some(linux))
    val exe = script(root.resolve("release/aivrelon/aivrelon.exe"), "")
    assertEquals(
      SelfBuild.program(root, s"Built: $exe\nBuilt: ${root.resolve("release/aivrelon-setup.exe")}", "Windows 11"),
      Some(exe)
    )
    assertEquals(SelfBuild.program(checkout(), "Built: nowhere.app", "Linux"), None)
  }

  // spec: aivrelon-178/AC-7.1
  test("a build that fails starts nothing, and the running app stays") {
    assume(!PlatformTools.windows, "the build is a shell script")
    val root = checkout()
    val program =
      script(root.resolve("release/aivrelon/bin/aivrelon"), "touch \"$AIVRELON_STARTED\"; touch started-here")
    val result = build(root, "echo compiling; exit 2")
    assert(result.left.toOption.exists(_.contains("failed (exit 2)")), result.toString)
    assert(result.left.toOption.exists(_.contains("compiling")), result.toString)
    assert(!Files.exists(program.resolveSibling("started-here")))
  }

  // spec: aivrelon-178/AC-7.1
  test("the new build is started after the build, and the running app ends only once it says its window is shown") {
    assume(!PlatformTools.windows, "the build is a shell script")
    val root = checkout()
    script(root.resolve("release/aivrelon/bin/aivrelon"), "sleep 0.3; echo $$ > \"$AIVRELON_STARTED\"")
    val result = build(root, s"echo Built: ${root.resolve("release/aivrelon-1.0-linux-x86_64.tar.gz")}")
    assertEquals(result, Right(root.resolve("release/aivrelon/bin/aivrelon")))
    // A new build that ends before its window is shown leaves the person in the running one.
    script(root.resolve("release/aivrelon/bin/aivrelon"), "echo cannot start >&2; exit 4")
    val ended = build(root, s"echo Built: ${root.resolve("release/aivrelon-1.0-linux-x86_64.tar.gz")}")
    assert(ended.left.toOption.exists(_.contains("ended at its start (exit 4)")), ended.toString)
    assert(ended.left.toOption.exists(_.contains("cannot start")), ended.toString)
    // One that never says so is ended after its time.
    script(root.resolve("release/aivrelon/bin/aivrelon"), "sleep 60")
    val silent = build(root, s"echo Built: ${root.resolve("release/aivrelon-1.0-linux-x86_64.tar.gz")}", seconds = 1)
    assert(silent.left.toOption.exists(_.contains("did not show its window within 1 s")), silent.toString)
  }

  test("a new build says that its window is shown through the file its starter named") {
    val file = Files.createTempDirectory("aivrelon-self-started").resolve("started")
    SelfBuild.announce(Map.empty)
    assert(!Files.exists(file))
    SelfBuild.announce(Map(SelfBuild.startedKey -> file.toString))
    assertEquals(Files.readString(file), ProcessHandle.current.pid.toString)
  }

  // spec: aivrelon-178/AC-7.2
  test("the question before it says that the app is replaced and that this window stays until the new one starts") {
    val words = SelfBuild.question(Path.of("/src/aivrelon"), Recipe(Step.Build, Vector("./build.sh")))
    assert(words.contains("./build.sh") && words.contains("replaces the app"), words)
    assert(words.contains("until the new build has shown its window"), words)
  }
