package forge

import java.nio.channels.{FileChannel, FileLock, OverlappingFileLockException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardOpenOption}
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import scala.util.Try
import scala.util.matching.Regex

import RunScope.{Ask, Sandbox, Scope}

/** The project's own commands for the steps of a task (aivrelon-178, F3 of the roadmap): start a task, check, check
  * everything, format and build, read from `.aivrelon/recipes.toml` of the project. A recipe runs through `Processes`
  * in the folder it is given (the task's working copy), inside the scope of `RunScope`. Its exit code decides whether
  * it passed; the end of its output is shown and the whole of it is kept in a log. Two full checks of one project never
  * run at once, because the tests of a project share the Java preferences of the person.
  *
  * A recipe is a command found in a file, so it never runs before the person approved the text of the file: a changed
  * file is asked about again (`Approvals`).
  */
object Recipes:
  val file = ".aivrelon/recipes.toml"

  enum Step(val key: String, val title: String):
    case Start extends Step("start", "Start a task")
    case Check extends Step("check", "Check")
    case CheckAll extends Step("check-all", "Check everything")
    case Format extends Step("format", "Format")
    case Build extends Step("build", "Build")
  object Step:
    def named(key: String): Option[Step] = values.find(_.key == key)

  /** How a recipe names its results: `tests` finds a test in a line of the output (groups `name` and `result`, and
    * `file` or `suite` where the line has them), `suite` a line that names the suite of the lines after it. A result
    * word is one of `passed`, `failed` or `skipped`.
    */
  case class Tests(
    line: Regex,
    suite: Option[Regex] = None,
    passed: Vector[String] = Vector("+", "ok", "pass", "passed", "success", "✓", "✔"),
    failed: Vector[String] = Vector("==> X", "x", "fail", "failed", "error", "✗", "✘"),
    skipped: Vector[String] = Vector("==> s", "s", "skip", "skipped", "ignored", "pending")
  )

  /** One step's command. `windows` replaces `command` on Windows. `full` marks a run of every test: one at a time per
    * project. `log` finds, in the end of the output, the log the recipe writes itself (group 1). `asks` are the kinds
    * of action that are asked for apart before each run (`RunScope.Ask`), besides those its words show.
    */
  case class Recipe(
    step: Step,
    command: Vector[String],
    windows: Vector[String] = Vector.empty,
    minutes: Int = 30,
    full: Boolean = false,
    network: Boolean = false,
    writable: Vector[String] = Vector.empty,
    environment: Vector[String] = Vector.empty,
    asks: Set[Ask] = Set.empty,
    log: Option[Regex] = None,
    tests: Option[Tests] = None
  ):
    def words(onWindows: Boolean): Vector[String] = if onWindows && windows.nonEmpty then windows else command
    def isFull: Boolean = full || step == Step.CheckAll

  /** The recipes of a project with the text they were read from, which is what the person approves. */
  case class Book(recipes: Vector[Recipe], text: String):
    def get(step: Step): Option[Recipe] = recipes.find(_.step == step)

  // ---- The file ----

  /** None when the project has no recipes file; Left with the line when it cannot be read. */
  def read(root: Path): Either[String, Option[Book]] =
    val path = root.resolve(file)
    if !Files.isRegularFile(path) then Right(None)
    else Try(Files.readString(path, UTF_8)).toEither.left.map(Problems.text).flatMap(parse).map(Some(_))

  def parse(text: String): Either[String, Book] = Toml.parse(text).flatMap { tables =>
    val unknown = tables.keys.filterNot(name => name.isEmpty || Step.named(name).nonEmpty).toVector.sorted
    if tables.get("").exists(_.nonEmpty) then Left("A key stands before the first [step] of " + file)
    else if unknown.nonEmpty then
      Left(s"Unknown steps in $file: ${unknown.mkString(", ")} (known: ${Step.values.map(_.key).mkString(", ")})")
    else
      Step.values.toVector.flatMap(step => tables.get(step.key).map(step -> _)).foldLeft[Either[
        String,
        Vector[Recipe]
      ]](
        Right(Vector.empty)
      ) { case (done, (step, keys)) => done.flatMap(all => recipe(step, keys).map(all :+ _)) }.map(Book(_, text))
  }

  private def recipe(step: Step, keys: Map[String, Toml.Value]): Either[String, Recipe] =
    import Toml.Value
    def where = s"[${step.key}] of $file"
    def words(key: String): Either[String, Vector[String]] = keys.get(key) match
      case None                   => Right(Vector.empty)
      case Some(Value.Text(text)) => Right(split(text))
      case Some(Value.Words(all)) => Right(all)
      case Some(_)                => Left(s"$key of $where is a list of words")
    def text(key: String): Either[String, Option[String]] = keys.get(key) match
      case None                   => Right(None)
      case Some(Value.Text(text)) => Right(Some(text))
      case Some(_)                => Left(s"$key of $where is text")
    def yes(key: String): Either[String, Boolean] = keys.get(key) match
      case None                   => Right(false)
      case Some(Value.Yes(value)) => Right(value)
      case Some(_)                => Left(s"$key of $where is true or false")
    def pattern(key: String): Either[String, Option[Regex]] = text(key).flatMap {
      case None          => Right(None)
      case Some(written) =>
        Try(written.r).toEither.left.map(problem => s"$key of $where is not a pattern: ${Problems.text(problem)}")
          .map(Some(_))
    }
    val known = Set(
      "command",
      "windows",
      "minutes",
      "full",
      "network",
      "writable",
      "environment",
      "asks",
      "log",
      "tests",
      "suite",
      "passed",
      "failed",
      "skipped"
    )
    val strange = keys.keys.filterNot(known).toVector.sorted
    for
      _ <- Either.cond(strange.isEmpty, (), s"Unknown keys in $where: ${strange.mkString(", ")}")
      command <- words("command")
      _ <- Either.cond(command.nonEmpty, (), s"$where has no command")
      windows <- words("windows")
      minutes <- keys.get("minutes") match
        case None                                          => Right(30)
        case Some(Value.Number(value)) if value.toInt >= 1 => Right(value.toInt)
        case Some(_)                                       => Left(s"minutes of $where is a whole number above 0")
      full <- yes("full")
      network <- yes("network")
      writable <- words("writable")
      environment <- words("environment")
      asked <- words("asks")
      asks <- asked.foldLeft[Either[String, Set[Ask]]](Right(Set.empty))((done, key) =>
        done.flatMap(all =>
          Ask.named(key).toRight(s"asks of $where knows ${Ask.values.map(_.key).mkString(", ")}, not $key")
            .map(all + _)
        )
      )
      log <- pattern("log")
      line <- pattern("tests")
      suite <- pattern("suite")
      passed <- words("passed")
      failed <- words("failed")
      skipped <- words("skipped")
      _ <- Either.cond(
        line.forall(found => Try(found.pattern.matcher("").groupCount).isSuccess && names(found, "name", "result")),
        (),
        s"tests of $where needs the groups (?<name>...) and (?<result>...)"
      )
    yield
      val usual = Tests("".r)
      Recipe(
        step,
        command,
        windows,
        minutes,
        full,
        network,
        writable,
        environment,
        asks,
        log,
        line.map(found =>
          Tests(
            found,
            suite,
            if passed.isEmpty then usual.passed else passed,
            if failed.isEmpty then usual.failed else failed,
            if skipped.isEmpty then usual.skipped else skipped
          )
        )
      )

  /** The words of a command line as a person writes it, with no shell; nothing when it cannot be split. */
  private def split(line: String): Vector[String] = Try(CommandLine.arguments(line).toVector).getOrElse(Vector.empty)

  private def names(pattern: Regex, wanted: String*): Boolean =
    wanted.forall(name => pattern.regex.contains(s"(?<$name>"))

  private def quote(text: String): String =
    "\"" + text.flatMap {
      case '"'                 => "\\\""
      case '\\'                => "\\\\"
      case '\n'                => "\\n"
      case '\t'                => "\\t"
      case c if c.toInt < 0x20 => f"\\u${c.toInt}%04x"
      case c                   => c.toString
    } + "\""
  private def list(items: Vector[String]) = items.map(quote).mkString("[", ", ", "]")

  /** The text of a recipes file, as the person confirmed the proposals. */
  def render(recipes: Vector[Recipe]): String =
    val head = Vector(
      "# The project's own commands for aivrelon: start a task, check, check everything, format, build.",
      "# A command is a list of words, never a line for a shell. aivrelon asks before it runs a file it has not seen.",
      "# See docs/recipes.md of aivrelon for every key."
    )
    val parts = recipes.sortBy(_.step.ordinal).map { one =>
      Vector(s"[${one.step.key}]", s"command = ${list(one.command)}") ++
        Option.when(one.windows.nonEmpty)(s"windows = ${list(one.windows)}") ++
        Option.when(one.minutes != 30)(s"minutes = ${one.minutes}") ++
        Option.when(one.full && one.step != Step.CheckAll)("full = true") ++
        Option.when(one.network)("network = true") ++
        Option.when(one.writable.nonEmpty)(s"writable = ${list(one.writable)}") ++
        Option.when(one.environment.nonEmpty)(s"environment = ${list(one.environment)}") ++
        Option.when(one.asks.nonEmpty)(s"asks = ${list(one.asks.toVector.map(_.key).sorted)}") ++
        one.log.map(found => s"log = ${quote(found.regex)}") ++
        one.tests.toVector.flatMap(found =>
          Vector(s"tests = ${quote(found.line.regex)}") ++ found.suite.map(s =>
            s"suite = ${quote(s.regex)}"
          )
        )
    }
    (head +: parts).map(_.mkString("\n")).mkString("\n\n") + "\n"

  /** Writes the recipes the person confirmed. */
  def save(root: Path, recipes: Vector[Recipe]): Either[String, Book] =
    val text = render(recipes)
    // A project whose .aivrelon/ was ignored whole before recipes existed lets the recipes into Git now.
    val ignore = root.resolve(".aivrelon/.gitignore")
    val before = Try(Files.readString(ignore, UTF_8)).toOption
    val kept = before match
      case None => OwnFiles.write(root, ".aivrelon/.gitignore", OwnFiles.ignored)
      case Some(old) if old.linesIterator.exists(_.trim == "!recipes.toml") => Right(ignore)
      case Some(old) => OwnFiles.write(root, ".aivrelon/.gitignore", old.stripSuffix("\n") + "\n!recipes.toml\n")
    kept.flatMap(_ => OwnFiles.write(root, file, text)).map(_ => Book(recipes, text))

  // ---- Proposals from the documents of the project ----

  private val documents = Vector("AGENTS.md", "CLAUDE.md", "README.md", "README", "CONTRIBUTING.md")
  private val starts = Vector(
    "scripts/",
    "./",
    "bin/",
    "npm ",
    "yarn ",
    "pnpm ",
    "make",
    "mvn ",
    "gradle ",
    "sbt ",
    "cargo ",
    "go ",
    "dotnet ",
    "pytest",
    "python -m pytest",
    "python3 -m pytest",
    "tox",
    "just ",
    "scala-cli ",
    "deno ",
    "bun "
  )

  /** Commands that the documents of the project name, one per step, for the person to confirm. Nothing here runs: a
    * command found in a file runs only once the person saved it as a recipe and approved it.
    */
  def propose(root: Path): Vector[Recipe] =
    val found = documents.map(root.resolve).filter(Files.isRegularFile(_)).flatMap(path =>
      Try(Files.readString(path, UTF_8)).toOption.toVector.flatMap(candidates)
    )
    val usable = found.map(_.replaceFirst("^\\$\\s+", "").trim).filter(line => starts.exists(line.startsWith))
      .map(line =>
        split(line).flatMap {
          case word if word.startsWith("<") && word.endsWith(">") => None
          case word                                               => Some(word)
        }
      ).filter(words =>
        words.nonEmpty && (!words.head.contains('/') || Files.isRegularFile(root.resolve(words.head).normalize))
      )
    Step.values.toVector.flatMap(step => usable.find(kind(_).contains(step)).map(words => proposed(step, words)))

  private def proposed(step: Step, words: Vector[String]): Recipe = step match
    case Step.Start =>
      // The title the documents show as an example becomes the title the person types.
      Recipe(step, words.take(1) ++ Vector("{title}"))
    case Step.CheckAll => Recipe(step, words, minutes = 60, full = true)
    case Step.Build    => Recipe(step, words, minutes = 60, full = true)
    case _             => Recipe(step, words)

  /** Inline code and the lines of fenced blocks: where documents write commands. */
  private def candidates(text: String): Vector[String] =
    val fenced = text.split("```", -1).toVector.zipWithIndex.collect { case (part, at) if at % 2 == 1 => part }
      .flatMap(_.linesIterator.drop(1).map(_.trim).filter(_.nonEmpty))
    val spans = "`([^`\n]+)`".r.findAllMatchIn(text.split("```", -1).toVector.zipWithIndex.collect {
      case (part, at) if at % 2 == 0 => part
    }.mkString("\n")).map(_.group(1).trim).toVector
    spans ++ fenced

  private def kind(words: Vector[String]): Option[Step] =
    val line = words.mkString(" ").toLowerCase
    def has(part: String*) = part.exists(line.contains)
    if has("new-task", "new_task", "start-task") then Some(Step.Start)
    else if has("format", "fmt", "prettier", "black ", "scalafmt") && !has("--test", "--check", "check ") then
      Some(Step.Format)
    else if has("check", "test", "verify", "lint") && has("--all", " all") then Some(Step.CheckAll)
    else if has("check", "test", "verify") then Some(Step.Check)
    else if has("build", "package", "assemble") then Some(Step.Build)
    else None

  // ---- Approval ----

  /** The recipes the person approved, one by one, per project: a recipe that changed is asked about again, and
    * approving one (the check the pipeline shows) approves none of the others.
    */
  final class Approvals(prefs: Preferences):
    private def key(root: Path, recipe: Recipe): String = ChangeSets.hash(
      (root.toAbsolutePath.normalize.toString + "\u0000" + fingerprint(recipe)).getBytes(UTF_8)
    ).take(40)
    def approved(root: Path, recipe: Recipe): Boolean = prefs.getBoolean(key(root, recipe), false)

    /** Every recipe of the file is approved. */
    def approved(root: Path, book: Book): Boolean = book.recipes.forall(approved(root, _))
    def approve(root: Path, recipe: Recipe): Unit =
      prefs.putBoolean(key(root, recipe), true)
      Problems.ignore("An approval that was not written is asked for again at the next run")(prefs.flush())
    def approve(root: Path, book: Book): Unit = book.recipes.foreach(approve(root, _))

  /** Everything a recipe says, so that any change of it is a new recipe to approve. */
  private def fingerprint(recipe: Recipe): String =
    val tests = recipe.tests.fold("")(one =>
      Vector(one.line.regex, one.suite.fold("")(_.regex), one.passed, one.failed, one.skipped).mkString("\u0001")
    )
    Vector(
      recipe.step.key,
      recipe.command.mkString("\u0002"),
      recipe.windows.mkString("\u0002"),
      recipe.minutes,
      recipe.full,
      recipe.network,
      recipe.writable.mkString("\u0002"),
      recipe.environment.mkString("\u0002"),
      recipe.asks.map(_.key).toVector.sorted.mkString("\u0002"),
      recipe.log.fold("")(_.regex),
      tests
    ).mkString("\u0000")

  /** What is asked for apart before each run of the recipe: what it declares and what its words show. */
  def asks(recipe: Recipe, onWindows: Boolean = Recipes.onWindows): Set[Ask] =
    recipe.asks ++ RunScope.asks(recipe.words(onWindows))

  def onWindows: Boolean = sys.props.getOrElse("os.name", "").toLowerCase.contains("windows")

  // ---- Running ----

  /** The words to start: `{title}` becomes one word, `{tests}` the names of the tests to run (nothing when none). */
  def command(recipe: Recipe, values: Map[String, Vector[String]], onWindows: Boolean = Recipes.onWindows)
    : Vector[String] = recipe.words(onWindows).flatMap {
    case "{title}" => values.getOrElse("title", Vector.empty).take(1).filter(_.nonEmpty)
    case "{tests}" => values.getOrElse("tests", Vector.empty)
    case word      => Vector(word)
  }

  private def home(text: String): Path =
    if text == "~" then Path.of(sys.props("user.home"))
    else if text.startsWith("~/") then Path.of(sys.props("user.home"), text.drop(2))
    else Path.of(text)

  /** The scope of a recipe run in `folder`: its command, its network, its folders and its variables. */
  def scope(recipe: Recipe, folder: Path, words: Vector[String]): Scope = Scope(
    folder,
    Vector(words),
    recipe.network,
    RunScope.usualEnvironment ++ recipe.environment,
    recipe.writable.map(one => if home(one).isAbsolute then home(one) else folder.resolve(one))
  )

  /** `stopped` the person stopped it, `timedOut` it ran past its minutes. `log` is the whole output, `named` the log
    * the recipe wrote itself, `tests` the results its pattern found. `blocked` says when the sandbox held the run.
    */
  case class Result(
    step: Step,
    exit: Int,
    stopped: Boolean,
    timedOut: Boolean,
    tail: String,
    log: Path,
    named: Option[Path],
    tests: Vector[TestResult],
    blocked: Option[String],
    seconds: Long
  ):
    def passed: Boolean = exit == 0 && !stopped && !timedOut

    /** One line: what happened, as a check of the pipeline reports it. */
    def words: String =
      val what =
        if stopped then "stopped"
        else if timedOut then "ran past its time and was stopped"
        else if passed then "passed"
        else s"failed (exit $exit)"
      val counted = Option.when(tests.nonEmpty) {
        val failed = tests.count(_.state == TestState.Failed)
        s"; ${tests.count(_.state == TestState.Passed)} of ${tests.size} tests passed" +
          (if failed > 0 then s", $failed failed" else "")
      }.getOrElse("")
      s"the ${step.title.toLowerCase} recipe $what$counted in $seconds s" + blocked.fold("")(". " + _) +
        s"; the whole log: ${named.getOrElse(log)}"

  /** Lets the person stop a run: while it waits for another full check, or while it runs. */
  final class Stopper:
    @volatile private var asked = false
    @volatile private var process = Option.empty[Process]
    def stopped: Boolean = asked
    def stop(): Unit =
      asked = true
      process.foreach(Processes.end(_, 0))
    private[Recipes] def running(started: Process): Unit =
      process = Some(started)
      if asked then Processes.end(started, 0)

  /** Where the logs of recipe runs are kept. */
  def logs: Path = Path.of(sys.props("user.home"), ".aivrelon", "logs")

  /** The project a folder belongs to: a worktree or a working copy of the pipeline shares the Java preferences of its
    * main checkout, so it is the main checkout.
    */
  def project(folder: Path): Path =
    val dot = folder.resolve(".git")
    val pointed = Option.when(Files.isRegularFile(dot))(Try(Files.readString(dot).trim).toOption).flatten
      .filter(_.startsWith("gitdir:")).map(text => folder.resolve(text.stripPrefix("gitdir:").trim).normalize)
    // <main>/.git/worktrees/<name>
    pointed.filter(path => path.getParent != null && path.getParent.getFileName.toString == "worktrees")
      .map(_.getParent.getParent.getParent).getOrElse(folder).toAbsolutePath.normalize

  /** The lock of the full checks of a project, shared by every aivrelon that runs on this computer. */
  private def fullLock(folder: Path, locks: Path, stopper: Stopper, cancelled: () => Boolean)
    : Option[(FileChannel, FileLock)] =
    Files.createDirectories(locks)
    val name = ChangeSets.hash(project(folder).toString.getBytes(UTF_8)).take(24)
    val channel = FileChannel.open(
      locks.resolve(s"full-check-$name.lock"),
      StandardOpenOption.CREATE,
      StandardOpenOption.WRITE
    )
    var held = Option.empty[FileLock]
    while held.isEmpty && !stopper.stopped && !cancelled() do
      held = Try(Option(channel.tryLock())).recover { case _: OverlappingFileLockException => None }.get
      if held.isEmpty then Thread.sleep(200)
    if held.isEmpty then
      channel.close()
      None
    else held.map(channel -> _)

  /** Runs a recipe and waits for its end: never on the thread of the window. `said` hears what it waits for. `queue`
    * shows it in the Tasks panel, where it can be stopped.
    */
  def run(
    recipe: Recipe,
    folder: Path,
    values: Map[String, Vector[String]] = Map.empty,
    sandbox: Sandbox = RunScope.current,
    queue: Option[TaskQueue] = None,
    stopper: Stopper = Stopper(),
    into: Path = logs,
    locks: Path = logs.resolveSibling("locks"),
    said: String => Unit = _ => (),
    cancelled: () => Boolean = () => false,
    held: Option[Scope] = None
  ): Result =
    val words = command(recipe, values)
    // A task runs in the scope the person accepted for it; a run of its own in the scope of the recipe.
    val scope = held.fold(Recipes.scope(recipe, folder, words))(_.in(folder).copy(commands = Vector(words)))
    val entry =
      queue.map(_.start(s"${recipe.step.title} · ${folder.getFileName}", "recipe", Some(() => stopper.stop())))
    val started = System.nanoTime()
    Files.createDirectories(into)
    val log = into.resolve(
      s"${recipe.step.key}-${java.time.LocalDateTime.now.toString.replace(':', '-')}-${ProcessHandle.current.pid}.log"
    )
    def seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started)
    def ended(result: Result): Result =
      entry.foreach(one =>
        queue.get.finish(
          one,
          if result.stopped then TaskQueue.State.Stopped
          else if result.passed then TaskQueue.State.Done
          else TaskQueue.State.Failed
        )
      )
      FlightRecorder.record(project(folder), "recipe", s"${recipe.step.key}: ${result.words.takeWhile(_ != ';')}")
      result
    val lock =
      if !recipe.isFull then None
      else
        said("waits until no other full check of this project runs")
        Some(fullLock(folder, locks, stopper, cancelled))
    if lock.contains(None) then
      Files.writeString(log, "Stopped while it waited for another full check of the project\n")
      ended(Result(recipe.step, -1, true, false, "", log, None, Vector.empty, None, seconds))
    else
      try
        said("runs " + words.mkString(" "))
        val process = RunScope.builder(scope, sandbox, words).redirectErrorStream(true)
          .redirectInput(ProcessBuilder.Redirect.from(nullDevice.toFile))
          .redirectOutput(log.toFile).start()
        stopper.running(process)
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(recipe.minutes.toLong)
        // Looked at four times a second: the Stop of a pipeline is a question, not a call.
        while process.isAlive && System.nanoTime() < deadline && !stopper.stopped do
          if cancelled() then stopper.stop() else process.waitFor(250, TimeUnit.MILLISECONDS)
        val inTime = !process.isAlive || stopper.stopped
        if process.isAlive then Processes.end(process, 0)
        val exit = Try {
          process.waitFor(10, TimeUnit.SECONDS)
          process.exitValue
        }.getOrElse(-1)
        val tail = Recipes.tail(log)
        val named = recipe.log.flatMap(found =>
          tail.linesIterator.toVector.reverse.flatMap(line => found.findFirstMatchIn(line)).headOption
            .flatMap(found => Try(found.group(1)).toOption)
        ).map(text => folder.resolve(text.trim).normalize).filter(Files.isRegularFile(_))
        val tests = recipe.tests.fold(Vector.empty[TestResult])(pattern =>
          results(pattern, Try(Files.readString(named.getOrElse(log), UTF_8)).getOrElse(""), folder)
        )
        ended(Result(
          recipe.step,
          exit,
          stopper.stopped,
          !inTime && !stopper.stopped,
          tail,
          log,
          named,
          tests,
          RunScope.blocked(scope, sandbox, exit, Try(Files.readString(log, UTF_8)).getOrElse("")),
          seconds
        ))
      catch
        case problem: java.io.IOException =>
          Files.writeString(log, Problems.text(problem) + "\n")
          ended(Result(recipe.step, -1, false, false, Problems.text(problem), log, None, Vector.empty, None, seconds))
      finally
        lock.flatten.foreach { (channel, held) =>
          Problems.ignore("The lock ends with its channel")(held.release())
          channel.close()
        }

  private def nullDevice: Path = Path.of(if onWindows then "NUL" else "/dev/null")

  /** The last lines of a log, without the colours of a terminal. */
  def tail(log: Path, lines: Int = 40): String =
    val text = Try {
      scala.util.Using.resource(java.io.RandomAccessFile(log.toFile, "r")) { file =>
        val from = math.max(0L, file.length - 64 * 1024)
        val bytes = new Array[Byte]((file.length - from).toInt)
        file.seek(from)
        file.readFully(bytes)
        String(bytes, UTF_8)
      }
    }.getOrElse("")
    text.replaceAll("\u001b\\[[0-9;?]*[A-Za-z]", "").linesIterator.toVector.takeRight(lines).mkString("\n")

  /** The tests a recipe's pattern finds in its output, each with its file when the output names it or its suite. */
  def results(pattern: Tests, output: String, folder: Path): Vector[TestResult] =
    val clean = output.replaceAll("\u001b\\[[0-9;?]*[A-Za-z]", "")
    var suite = Option.empty[String]
    def group(found: Regex.Match, name: String) = Try(Option(found.group(name))).toOption.flatten.map(_.trim)
    clean.linesIterator.toVector.flatMap { line =>
      pattern.suite.flatMap(_.findFirstMatchIn(line)).foreach(found =>
        suite = group(found, "suite").orElse(Try(found.group(1)).toOption)
      )
      pattern.line.findFirstMatchIn(line).flatMap { found =>
        val said = group(found, "result").getOrElse("")
        val state =
          if pattern.failed.exists(_.equalsIgnoreCase(said)) then Some(TestState.Failed)
          else if pattern.skipped.exists(_.equalsIgnoreCase(said)) then Some(TestState.Skipped)
          else if pattern.passed.exists(_.equalsIgnoreCase(said)) then Some(TestState.Passed)
          else None
        val where = group(found, "suite").orElse(suite)
        val file = group(found, "file").map(folder.resolve(_).normalize).orElse(where.flatMap(testFile(folder, _)))
        state.map(TestResult(file, group(found, "name").getOrElse(""), _, 0, "", None))
      }
    }

  /** The file of a suite named as `forge.KeymapTest` or `KeymapTest`: a file with its last name under the project's
    * test folders.
    */
  private def testFile(folder: Path, suite: String): Option[Path] =
    val name = suite.split('.').last
    val found = Try {
      scala.util.Using.resource(Files.walk(folder, 8))(_.filter(path =>
        val base = path.getFileName.toString
        val inside = folder.relativize(path).toString.replace('\\', '/')
        base.startsWith(name + ".") && !inside.startsWith(".") && !inside.contains("/.") && Files.isRegularFile(path)
      ).findFirst())
    }.toOption.flatMap(found => Option(found.orElse(null)))
    found.map(_.normalize)

  /** Why the check recipe of a project may not run in the pipeline now: not approved since it changed, or it does
    * something that is asked for apart. None when it may run, or when there is no check recipe.
    */
  def blocker(root: Path, copy: Path, approvals: Approvals, held: Option[Scope] = None): Option[String] =
    checkRecipe(root, copy).flatMap((_, recipe) =>
      if held.exists(!_.sameRights(scope(recipe, copy, command(recipe, Map.empty)))) then
        Some(
          "The check recipe asks for other rights than the scope this task accepted (network, writable folders or " +
            "variables): turn Allow tests off and on to see the new scope. Nothing was checked"
        )
      else if !approvals.approved(root, recipe) then
        Some(
          s"The check recipe of $file is not approved: Tools → Project Recipes… shows it. Nothing was checked, " +
            "the AI was not asked again"
        )
      else
        Option.when(asks(recipe).nonEmpty)(
          s"The check recipe means ${asks(recipe).map(_.title).mkString(" and ")}, which is asked for apart: run it " +
            "from Tools → Project Recipes…"
        )
    )

  /** The recipes that hold for a working copy: its own file, which the AI cannot change, else the project's. */
  private def checkRecipe(root: Path, copy: Path): Option[(Book, Recipe)] =
    read(copy).toOption.flatten.orElse(read(root).toOption.flatten).flatMap(book =>
      book.get(Step.Check).map(book -> _)
    )

  /** The check of a task's working copy with the project's check recipe, as the pipeline asks for it. None when the
    * project has no check recipe; Left when it may not run (`blocker`).
    */
  def check(
    root: Path,
    copy: Path,
    approvals: Approvals,
    sandbox: Sandbox = RunScope.current,
    queue: Option[TaskQueue] = None,
    cancelled: () => Boolean = () => false,
    into: Path = logs,
    held: Option[Scope] = None
  ): Option[Either[String, Result]] =
    checkRecipe(root, copy).map((_, recipe) =>
      blocker(root, copy, approvals, held).toLeft(
        run(recipe, copy, sandbox = sandbox, queue = queue, cancelled = cancelled, into = into, held = held)
      )
    )

  /** The scope the pipeline shows before the first run of a task: that of the check recipe, or of the found tests. */
  def pipelineScope(root: Path): Scope =
    read(root).toOption.flatten.flatMap(_.get(Step.Check)).fold(Scope(root))(recipe =>
      scope(recipe, root, command(recipe, Map.empty))
    )

  /** The tests of a Passport run by the check recipe, when the recipe can name them: `{tests}` in its command and a
    * `tests` pattern. None when it cannot.
    */
  def passportTests(
    root: Path,
    approvals: Approvals,
    sandbox: Sandbox = RunScope.current,
    into: Path = logs
  ): Option[Vector[String] => Either[String, Vector[TestResult]]] =
    read(root).toOption.flatten.flatMap(_.get(Step.Check)).filter(recipe =>
      approvals.approved(root, recipe) && recipe.tests.nonEmpty && recipe.words(onWindows).contains("{tests}") &&
        asks(recipe).isEmpty
    ).map(recipe =>
      (files: Vector[String]) =>
        val names = files.map(file => Path.of(file).getFileName.toString.takeWhile(_ != '.')).distinct
        val result =
          run(recipe, root, Map("tests" -> names), sandbox, into = into, locks = into.resolveSibling("locks"))
        if result.tests.isEmpty || !result.passed && !result.tests.exists(_.state == TestState.Failed) then
          Left("The check recipe did not run the tests to the end: " + result.words + "\n" +
            result.tail.takeRight(2000))
        else Right(result.tests)
    )

  /** A small reader of the TOML a recipes file needs: tables, and keys with text, numbers, true or false, and lists of
    * text. Anything else is refused with its line.
    */
  object Toml:
    enum Value:
      case Text(value: String)
      case Words(values: Vector[String])
      case Number(value: Long)
      case Yes(value: Boolean)

    def parse(text: String): Either[String, Map[String, Map[String, Value]]] =
      val lines = text.linesIterator.toVector
      var tables = Map("" -> Map.empty[String, Value])
      var table = ""
      var at = 0
      var problem = Option.empty[String]
      while at < lines.size && problem.isEmpty do
        val line = stripComment(lines(at)).trim
        val number = at + 1
        if line.isEmpty then at += 1
        else if line.startsWith("[") then
          if !line.endsWith("]") || line.startsWith("[[") then problem = Some(s"line $number: a table is [name]")
          else
            table = line.drop(1).dropRight(1).trim.stripPrefix("\"").stripSuffix("\"")
            if tables.contains(table) then problem = Some(s"line $number: [$table] stands twice")
            else tables += table -> Map.empty
          at += 1
        else
          val equals = line.indexOf('=')
          if equals <= 0 then
            problem = Some(s"line $number: a key = value was expected")
            at += 1
          else
            val key = line.take(equals).trim.stripPrefix("\"").stripSuffix("\"")
            var value = line.drop(equals + 1).trim
            // A list may go on over several lines.
            while value.startsWith("[") && !closed(value) && at + 1 < lines.size do
              at += 1
              value = value + " " + stripComment(lines(at)).trim
            at += 1
            if tables(table).contains(key) then problem = Some(s"line $number: $key stands twice in [$table]")
            else
              read(value) match
                case Left(why)   => problem = Some(s"line $number: $why")
                case Right(read) => tables += table -> (tables(table) + (key -> read))
      problem.toLeft(tables)

    /** Whether a list is closed: its last bracket stands outside text. */
    private def closed(value: String): Boolean =
      var depth = 0
      var quote = Option.empty[Char]
      var escaped = false
      value.foreach { c =>
        quote match
          case Some('"') if escaped          => escaped = false
          case Some('"') if c == '\\'        => escaped = true
          case Some(q) if c == q             => quote = None
          case Some(_)                       => ()
          case None if c == '"' || c == '\'' => quote = Some(c)
          case None if c == '['              => depth += 1
          case None if c == ']'              => depth -= 1
          case None                          => ()
      }
      depth == 0

    private def stripComment(line: String): String =
      var quote = Option.empty[Char]
      var escaped = false
      var at = 0
      var end = line.length
      while at < line.length && end == line.length do
        val c = line(at)
        quote match
          case Some('"') if escaped          => escaped = false
          case Some('"') if c == '\\'        => escaped = true
          case Some(q) if c == q             => quote = None
          case Some(_)                       => ()
          case None if c == '#'              => end = at
          case None if c == '"' || c == '\'' => quote = Some(c)
          case None                          => ()
        at += 1
      line.take(end)

    private def read(value: String): Either[String, Value] =
      if value == "true" then Right(Value.Yes(true))
      else if value == "false" then Right(Value.Yes(false))
      else if value.matches("[+-]?[0-9][0-9_]*") then Right(Value.Number(value.replace("_", "").toLong))
      else if value.startsWith("[") then words(value)
      else
        string(value, 0).flatMap((text, end) =>
          if value.drop(end).trim.isEmpty then Right(Value.Text(text)) else Left("text goes on after its quote")
        )

    private def words(value: String): Either[String, Value] =
      var at = 1
      var found = Vector.empty[String]
      var problem = Option.empty[String]
      var done = false
      def skip(): Unit = while at < value.length && value(at).isWhitespace do at += 1
      while !done && problem.isEmpty do
        skip()
        if at >= value.length then problem = Some("a list is not closed")
        else if value(at) == ']' then
          done = true
          at += 1
        else
          string(value, at) match
            case Left(why)          => problem = Some(why)
            case Right((text, end)) =>
              found :+= text
              at = end
              skip()
              if at < value.length && value(at) == ',' then at += 1
              else if at < value.length && value(at) != ']' then problem = Some("items of a list stand apart by commas")
      problem.toLeft(()).flatMap(_ =>
        if value.drop(at).trim.nonEmpty then Left("text goes on after a list") else Right(Value.Words(found))
      )

    /** Text in "..." with escapes, or in '...' as it is. Gives the text and where it ended. */
    private def string(value: String, from: Int): Either[String, (String, Int)] =
      if from >= value.length then Left("a value was expected")
      else if value(from) == '\'' then
        val end = value.indexOf('\'', from + 1)
        if end < 0 then Left("a text in ' is not closed") else Right(value.substring(from + 1, end) -> (end + 1))
      else if value(from) != '"' then Left("text stands in quotes, a list in [ ]")
      else
        val out = StringBuilder()
        var at = from + 1
        var end = -1
        var problem = Option.empty[String]
        while end < 0 && problem.isEmpty && at < value.length do
          value(at) match
            case '"'  => end = at + 1
            case '\\' =>
              if at + 1 >= value.length then problem = Some("a text in \" is not closed")
              else
                value(at + 1) match
                  case 'n'                          => out += '\n'; at += 1
                  case 't'                          => out += '\t'; at += 1
                  case '"'                          => out += '"'; at += 1
                  case '\\'                         => out += '\\'; at += 1
                  case 'u' if at + 5 < value.length =>
                    Try(Integer.parseInt(value.substring(at + 2, at + 6), 16)).toOption match
                      case Some(code) => out += code.toChar; at += 5
                      case None       => problem = Some("\\u needs four hexadecimal digits")
                  case other => problem = Some(s"\\$other is not an escape TOML knows")
            case c => out += c
          at += 1
        problem.toLeft(()).flatMap(_ =>
          if end < 0 then Left("a text in \" is not closed") else Right(out.toString -> end)
        )
