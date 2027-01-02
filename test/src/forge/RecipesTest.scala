package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import Recipes.{Recipe, Step}
import RunScope.{Ask, Sandbox}

/** The project's own commands (aivrelon-178, F3): the file, proposals, approval and runs of shell-script recipes. */
class RecipesTest extends munit.FunSuite:
  private val none = Sandbox.Missing("the tests run without one")
  private def project(): Path = Files.createTempDirectory("aivrelon-recipes").toRealPath()
  private def logs(root: Path) = root.resolveSibling(root.getFileName.toString + "-logs")
  private def locks(root: Path) = root.resolveSibling(root.getFileName.toString + "-locks")
  private def script(root: Path, name: String, text: String): String =
    val file = root.resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, "#!/bin/sh\n" + text)
    file.toFile.setExecutable(true)
    name
  private def approvals() =
    Recipes.Approvals(Preferences.userRoot().node("aivrelon-test-recipes-" + java.util.UUID.randomUUID()))
  private def run(
    root: Path,
    recipe: Recipe,
    queue: Option[TaskQueue] = None,
    stopper: Recipes.Stopper =
      Recipes.Stopper()
  ) =
    Recipes.run(recipe, root, sandbox = none, queue = queue, stopper = stopper, into = logs(root), locks = locks(root))

  private val whole =
    """# The commands of the project.
      |[start]
      |command = ["scripts/new-task.sh", "{title}"]
      |
      |[check]
      |command = ["scripts/check.sh", "{tests}"]  # what changed
      |network = true
      |writable = ["~/.cache", ".scala-build"]
      |log = 'log=(\S+)$'
      |tests = '^(?<result>==> X|\+) (?<suite>[\w.]+)\.(?<name>.+?) +[0-9.]+s'
      |
      |[check-all]
      |command = [
      |  "scripts/check.sh",
      |  "--all",
      |]
      |minutes = 45
      |
      |[format]
      |command = "scripts/format.sh --fix"
      |
      |[build]
      |command = ["./build.sh"]
      |windows = ["build.cmd"]
      |full = true
      |asks = ["install"]
      |""".stripMargin

  // spec: aivrelon-178/AC-4.1
  test("a recipes file names the commands of the five steps, and a wrong one is refused with its place") {
    val book = Recipes.parse(whole).toOption.get
    assertEquals(book.recipes.map(_.step), Step.values.toVector)
    val check = book.get(Step.Check).get
    assertEquals(check.command, Vector("scripts/check.sh", "{tests}"))
    assert(check.network && check.writable == Vector("~/.cache", ".scala-build") && check.tests.nonEmpty)
    assertEquals(book.get(Step.CheckAll).get.command, Vector("scripts/check.sh", "--all"))
    assert(book.get(Step.CheckAll).get.isFull && book.get(Step.CheckAll).get.minutes == 45)
    assertEquals(book.get(Step.Format).get.command, Vector("scripts/format.sh", "--fix"))
    assertEquals(book.get(Step.Build).get.words(onWindows = true), Vector("build.cmd"))
    assertEquals(book.get(Step.Build).get.asks, Set(Ask.Install))
    def refused(text: String) = Recipes.parse(text).left.toOption.getOrElse(fail("taken: " + text))
    assert(refused("[deploy]\ncommand = [\"x\"]").contains("Unknown steps"))
    assert(refused("[check]\nminutes = 3").contains("has no command"))
    assert(refused("[check]\ncommand = [\"x\"]\nminutes = 0").contains("whole number"))
    assert(refused("[check]\ncommand = [\"x\"]\nshell = true").contains("Unknown keys"))
    assert(refused("[check]\ncommand = [\"x\"]\nasks = [\"money\"]").contains("asks of"))
    assert(refused("[check]\ncommand = [\"x\"]\ntests = '(\\w+)'").contains("(?<name>"))
    assert(refused("[check]\ncommand = [\"x\"\n").contains("not closed"))
    assert(refused("[check]\ncommand = [\"x\"]\n[check]\ncommand = [\"y\"]").startsWith("line 3"))
    assert(refused("command = [\"x\"]").contains("before the first"))
    // What was written comes back the same.
    assertEquals(
      Recipes.parse(Recipes.render(book.recipes)).map(_.recipes.map(_.copy(log = None, tests = None))),
      Right(book.recipes.map(_.copy(log = None, tests = None)))
    )
  }

  test("the recipes file of aivrelon itself reads, with the five steps and its build as a full check") {
    val own = Path.of(".").toAbsolutePath.normalize
    assume(Files.isRegularFile(own.resolve(Recipes.file)), "not run from the checkout")
    val book = Recipes.read(own).toOption.flatten.get
    assertEquals(book.recipes.map(_.step), Step.values.toVector)
    assert(book.get(Step.Build).get.isFull)
    assertEquals(book.get(Step.Start).get.command, Vector("scripts/new-task.sh", "{title}"))
    // The check names every test of munit (-v), each with the file of its suite, and the whole log from its last line.
    val found = Recipes.results(
      book.get(Step.Check).get.tests.get,
      "forge.RecipesTest:\nforge.RecipesTest.a run passes started\n  + a run passes 0.02s\n" +
        "==> X forge.RecipesTest.a run fails  0.01s munit.FailException\nforge.SpeedTest:\n" +
        "==> s forge.SpeedTest.fast skipped 0.041s\n",
      own
    )
    assertEquals(
      found.map(one => one.name -> one.state),
      Vector(
        "a run passes" -> TestState.Passed,
        "a run fails" -> TestState.Failed,
        "fast" -> TestState.Skipped
      )
    )
    assert(found.take(2).forall(_.file.exists(_.endsWith("test/src/forge/RecipesTest.scala"))), found.toString)
    assert(found.last.file.exists(_.endsWith("test/src/forge/SpeedTest.scala")), found.toString)
    assertEquals(
      book.get(Step.Check).get.log.get.findFirstMatchIn("exit=0 suites_run=1 skipped=0 time=3s log=/tmp/a.log")
        .map(_.group(1)),
      Some("/tmp/a.log")
    )
  }

  // spec: aivrelon-178/AC-4.1
  test("without a file the commands of AGENTS.md and README are proposed, one per step, and nothing runs") {
    val root = project()
    Vector(
      "scripts/new-task.sh",
      "scripts/check.sh",
      "scripts/format.sh",
      "build.sh"
    ).foreach(script(root, _, "exit 0"))
    Files.writeString(
      root.resolve("AGENTS.md"),
      """Start with `scripts/new-task.sh "Short title"`, check with `scripts/check.sh`,
        |`scripts/check.sh Keymap Theme` runs suites and `scripts/check.sh --all` runs everything.
        |`scripts/format.sh --test` is what CI runs; `scripts/format.sh` formats. `scripts/missing.sh` is gone.
        |""".stripMargin
    )
    Files.writeString(root.resolve("README.md"), "```sh\n$ ./build.sh\nrm -rf /\n```\n")
    val found = Recipes.propose(root)
    assertEquals(
      found.map(one => one.step -> one.command),
      Vector(
        Step.Start -> Vector("scripts/new-task.sh", "{title}"),
        Step.Check -> Vector("scripts/check.sh"),
        Step.CheckAll -> Vector("scripts/check.sh", "--all"),
        Step.Format -> Vector("scripts/format.sh"),
        Step.Build -> Vector("./build.sh")
      )
    )
    assert(found.find(_.step == Step.Build).get.isFull)
    assert(!Files.exists(root.resolve(Recipes.file)))
    // The person confirms: the file is written, and Git keeps it even where .aivrelon/ was ignored whole.
    Files.createDirectories(root.resolve(".aivrelon"))
    Files.writeString(root.resolve(".aivrelon/.gitignore"), "*\n")
    val saved = Recipes.save(root, found).toOption.get
    assertEquals(Recipes.read(root).map(_.map(_.text)), Right(Some(saved.text)))
    assertEquals(Files.readString(root.resolve(".aivrelon/.gitignore")), "*\n!recipes.toml\n")
    assertEquals(Recipes.propose(project()), Vector.empty)
  }

  // spec: aivrelon-178/AC-3.1
  test(
    "a recipe found in a file runs in the pipeline only after the person approved its text, and again after a change"
  ) {
    val root = project()
    script(root, "check.sh", "exit 0")
    Files.createDirectories(root.resolve(".aivrelon"))
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"./check.sh\"]\n")
    val asked = approvals()
    assert(Recipes.check(root, root, asked, none, into = logs(root)).get.left.toOption.get.contains("not approved"))
    assert(!Files.exists(logs(root)))
    asked.approve(root, Recipes.read(root).toOption.flatten.get)
    assert(Recipes.check(root, root, asked, none, into = logs(root)).get.toOption.get.passed)
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"./check.sh\", \"--more\"]\n")
    assert(Recipes.blocker(root, root, asked).nonEmpty)
    // A recipe that publishes is asked for apart, even approved.
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"git\", \"push\"]\n")
    asked.approve(root, Recipes.read(root).toOption.flatten.get)
    assert(Recipes.blocker(root, root, asked).exists(_.contains("publishing")))
    assertEquals(Recipes.check(project(), project(), asked, none), None)
  }

  // spec: aivrelon-178/AC-3.1
  test("approving one recipe approves none of the others, and a change of one leaves the others approved") {
    val book = Recipes.parse(whole).toOption.get
    val root = project()
    val asked = approvals()
    asked.approve(root, book.get(Step.Check).get)
    assert(asked.approved(root, book.get(Step.Check).get))
    assert(!asked.approved(root, book.get(Step.Build).get) && !asked.approved(root, book))
    asked.approve(root, book)
    val changed = Recipes.parse(whole.replace("minutes = 45", "minutes = 46")).toOption.get
    assert(!asked.approved(root, changed.get(Step.CheckAll).get))
    assert(asked.approved(root, changed.get(Step.Check).get) && asked.approved(root, changed.get(Step.Build).get))
    assert(!asked.approved(project(), book.get(Step.Check).get))
  }

  // spec: aivrelon-178/AC-1.1
  test("a task's check runs in the scope it accepted, and a recipe that asks for more stops until it is shown again") {
    assume(!PlatformTools.windows, "the recipe is a shell script")
    val root = project()
    script(root, "check.sh", "echo \"extra=$AIVRELON_EXTRA\"")
    Files.createDirectories(root.resolve(".aivrelon"))
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"./check.sh\"]\nwritable = [\"out\"]\n")
    val asked = approvals()
    asked.approve(root, Recipes.read(root).toOption.flatten.get)
    val accepted = Recipes.pipelineScope(root)
    val copy = Files.createDirectories(root.resolve("copy"))
    Files.copy(root.resolve("check.sh"), copy.resolve("check.sh"))
    assertEquals(accepted.in(copy).writable, Vector(copy.resolve("out")))
    assertEquals(Recipes.blocker(root, copy, asked, Some(accepted)), None)
    assert(Recipes.check(root, copy, asked, none, into = logs(root), held = Some(accepted)).get.toOption.get.passed)
    // The recipe now wants the network and a variable: approved in the recipes window, but not by this task.
    Files.writeString(
      root.resolve(Recipes.file),
      "[check]\ncommand = [\"./check.sh\"]\nwritable = [\"out\"]\nnetwork = true\nenvironment = [\"AIVRELON_EXTRA\"]\n"
    )
    asked.approve(root, Recipes.read(root).toOption.flatten.get)
    val stopped = Recipes.check(root, copy, asked, none, into = logs(root), held = Some(accepted)).get
    assert(stopped.left.toOption.exists(_.contains("other rights than the scope this task accepted")), stopped.toString)
    assertEquals(Recipes.blocker(root, copy, asked, Some(Recipes.pipelineScope(root))), None)
  }

  // spec: aivrelon-178/AC-5.1
  test("a recipe passes or fails by its exit code; the end of its output is shown and the whole log kept") {
    assume(!PlatformTools.windows, "the recipes are shell scripts")
    val root = project()
    script(
      root,
      "pass.sh",
      "i=1; while [ $i -le 100 ]; do echo line $i; i=$((i+1)); done; echo log=own.log; echo x > own.log"
    )
    script(root, "fail.sh", "echo broken >&2; exit 3")
    val queue = TaskQueue()
    val passed = run(root, Recipe(Step.Check, Vector("./pass.sh"), log = Some("log=(\\S+)$".r)), Some(queue))
    assert(passed.passed, passed.words)
    assertEquals(passed.tail.linesIterator.toVector.size, 40)
    assert(passed.tail.endsWith("line 100\nlog=own.log"), passed.tail)
    assertEquals(Files.readString(passed.log).linesIterator.count(_.startsWith("line ")), 100)
    assertEquals(passed.named, Some(root.resolve("own.log")))
    assert(passed.words.contains("passed") && passed.words.endsWith(root.resolve("own.log").toString), passed.words)
    val failed = run(root, Recipe(Step.Check, Vector("./fail.sh")), Some(queue))
    assert(!failed.passed && failed.exit == 3 && failed.tail == "broken", failed.toString)
    assert(failed.words.contains("failed (exit 3)") && failed.words.contains(failed.log.toString), failed.words)
    assertEquals(queue.now.map(_.state), Vector(TaskQueue.State.Failed, TaskQueue.State.Done))
    assertEquals(queue.now.head.kind, "recipe")
  }

  // spec: aivrelon-178/AC-4.2
  test("a recipe runs in the working copy through Processes, with only the declared variables") {
    assume(!PlatformTools.windows, "the recipes are shell scripts")
    val root = project()
    script(root, "where.sh", "pwd; echo \"token=$GITHUB_TOKEN home=${HOME:+set} extra=$AIVRELON_EXTRA\"")
    val result = Recipes.run(
      Recipe(Step.Check, Vector("./where.sh")),
      root,
      sandbox = none,
      into = logs(root),
      locks = locks(root)
    )
    assert(result.tail.linesIterator.next().endsWith(root.getFileName.toString), result.tail)
    assert(result.tail.contains("token= home=set extra="), result.tail)
    assertEquals(
      Recipes.scope(Recipe(Step.Check, Vector("x"), environment = Vector("AIVRELON_EXTRA")), root, Vector("x"))
        .environment.last,
      "AIVRELON_EXTRA"
    )
    assertEquals(
      Recipes.command(Recipe(Step.Start, Vector("new.sh", "{title}", "{tests}")), Map("title" -> Vector("A b"))),
      Vector("new.sh", "A b")
    )
  }

  // spec: aivrelon-178/AC-6.1
  test("a recipe that hangs shows in the task queue and is stopped from there") {
    assume(!PlatformTools.windows, "the recipes are shell scripts")
    val root = project()
    script(root, "hang.sh", "echo started; sleep 600")
    val queue = TaskQueue()
    val stopper = Recipes.Stopper()
    val done = java.util.concurrent.CompletableFuture.supplyAsync(() =>
      run(root, Recipe(Step.Check, Vector("./hang.sh")), Some(queue), stopper)
    )
    val deadline = System.currentTimeMillis() + 20000
    while !queue.now.exists(_.state == TaskQueue.State.Running) && System.currentTimeMillis() < deadline do
      Thread.sleep(20)
    while !Files.list(logs(root)).findAny().isPresent && System.currentTimeMillis() < deadline do Thread.sleep(20)
    Thread.sleep(300)
    queue.stop(queue.now.head)
    val result = done.get(20, java.util.concurrent.TimeUnit.SECONDS)
    assert(result.stopped && !result.passed && result.words.contains("stopped"), result.toString)
    assertEquals(queue.now.head.state, TaskQueue.State.Stopped)
  }

  // spec: aivrelon-178/AC-6.1
  test("two full checks of one project never run at once, also from a worktree of it") {
    assume(!PlatformTools.windows, "the recipes are shell scripts")
    val root = project()
    val times = root.resolve("times.txt")
    script(root, "full.sh", s"echo start >> '$times'; sleep 0.6; echo end >> '$times'")
    // A worktree of the same project: its .git names the main checkout's.
    Files.createDirectories(root.resolve(".git/worktrees/other"))
    val tree = Files.createDirectories(root.resolveSibling(root.getFileName.toString + "-tree"))
    Files.writeString(tree.resolve(".git"), s"gitdir: ${root.resolve(".git/worktrees/other")}\n")
    assertEquals(Recipes.project(tree), root)
    Files.copy(root.resolve("full.sh"), tree.resolve("full.sh"))
    val recipe = Recipe(Step.CheckAll, Vector("./full.sh"))
    val first = java.util.concurrent.CompletableFuture.supplyAsync(() => run(root, recipe))
    val second = java.util.concurrent.CompletableFuture.supplyAsync(() =>
      Recipes.run(recipe, tree, sandbox = none, into = logs(root), locks = locks(root))
    )
    assert(first.get().passed && second.get().passed)
    val events = Files.readAllLines(times).toArray.toVector.map(_.toString)
    assertEquals(events.map(_.takeWhile(_ != ' ')), Vector("start", "end", "start", "end"), events.toString)
    // One that waits can be stopped before it starts.
    val held = Recipes.Stopper()
    held.stop()
    val never = Recipes.run(recipe, root, sandbox = none, stopper = held, into = logs(root), locks = locks(root))
    assert(never.stopped && Files.readString(never.log).contains("waited"), never.toString)
  }

  // spec: aivrelon-178/AC-5.2
  test("a pattern gives the names and results of tests, with the file of their suite") {
    val root = project()
    Files.createDirectories(root.resolve("test/src/forge"))
    Files.writeString(root.resolve("test/src/forge/PayTest.scala"), "class PayTest")
    val tests = Recipes.Tests(
      "^\\s*(?<result>[+x]) (?<name>.+)$".r,
      suite = Some("^(?<suite>[\\w.]+):$".r),
      passed = Vector("+"),
      failed = Vector("x")
    )
    val found = Recipes.results(tests, "forge.PayTest:\n  + pays\n  x refunds\nnoise\n", root)
    assertEquals(
      found.map(one => (one.name, one.state)),
      Vector(
        "pays" -> TestState.Passed,
        "refunds" -> TestState.Failed
      )
    )
    assertEquals(found.head.file, Some(root.resolve("test/src/forge/PayTest.scala")))
    // The Passport gets them through the check recipe, with the names of the chosen test files.
    assume(!PlatformTools.windows, "the recipe is a shell script")
    script(root, "check.sh", "echo forge.PayTest:; for a in \"$@\"; do echo \"  + $a\"; done")
    Files.createDirectories(root.resolve(".aivrelon"))
    Files.writeString(
      root.resolve(Recipes.file),
      "[check]\ncommand = [\"./check.sh\", \"{tests}\"]\ntests = '^\\s*(?<result>[+x]) (?<name>.+)$'\n" +
        "suite = '^(?<suite>[\\w.]+):$'\n"
    )
    val asked = approvals()
    assertEquals(Recipes.passportTests(root, asked, none, logs(root)), None)
    asked.approve(root, Recipes.read(root).toOption.flatten.get)
    val proved = Recipes.passportTests(root, asked, none, logs(root)).get(Vector("test/src/forge/PayTest.scala"))
    assertEquals(proved.map(_.map(one => one.name -> one.state)), Right(Vector("PayTest" -> TestState.Passed)))
  }
