package forge

import scala.concurrent.duration.*
import java.nio.file.{Files, Path}
import java.net.{Socket, InetSocketAddress}
import java.util.concurrent.{CompletableFuture, TimeUnit, TimeoutException}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}
import scala.util.control.NonFatal

/** Whether a file is a program and how it runs alone. What each language says is in its `LanguageSupport`. */
object EntryPoint:
  def runnable(f: SourceFile): Boolean = LanguageSupport.of(f.language).running.runnable(f)

  /** The commands that run the file alone, in a folder that holds only it. */
  def commands(f: SourceFile): List[Seq[String]] = LanguageSupport.of(f.language).running.alone(f) match
    case Nil      => throw IllegalArgumentException("No standalone runner")
    case commands => commands

/** Scala CLI is installed as `scala-cli` or, with Scala 3.5 and later, as `scala`. */
object ScalaHome:
  def name: String = if PlatformTools.program("scala-cli").nonEmpty || PlatformTools.program("scala").isEmpty then
    "scala-cli"
  else "scala"

/** Python of a project lives in its folder `.venv`. */
object PythonHome:
  /** Python for Windows is called python, elsewhere python3. */
  val name: String = if PlatformTools.windows then "python" else "python3"
  def inside(folder: Path): Path = if PlatformTools.windows then
    folder.resolve(".venv").resolve("Scripts").resolve("python.exe")
  else folder.resolve(".venv").resolve("bin").resolve("python")
  def of(folder: Path): String = Some(inside(folder)).filter(Files.isExecutable(_)).fold(name)(_.toString)

/** How a JVM program of many files starts when no build tool says it. */
object JvmMain:
  def clean(code: String): String =
    code.replaceAll("(?s)/\\*.*?\\*/|\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*+\"|//[^\\n]*", " ")

  /** The class that holds `main`, with its package: as its language names it, else as Java does. */
  def name(file: SourceFile): String =
    LanguageSupport.of(file.language).running.mainClass(file).getOrElse(declared(file))

  /** The first public type of the file, else its first type, else the file's name, with the package. */
  def declared(file: SourceFile): String =
    val code = clean(file.code)
    packageOf(code) + first(code, """\bpublic\s+(?:final\s+)?(?:class|record|enum|interface)\s+(\w+)""")
      .orElse(first(code, """\b(?:class|record|enum|interface)\s+(\w+)""")).getOrElse(base(file))

  /** The package of code without comments and strings, with a dot after it, or nothing. */
  def packageOf(code: String): String =
    """(?m)^\s*package\s+([\w.]+)""".r.findFirstMatchIn(code).map(_.group(1) + ".").getOrElse("")

  /** The name of the file without its folders and its extension. */
  def base(file: SourceFile): String = file.name.split('/').last.replaceFirst("\\.\\w+$", "")

  def first(code: String, pattern: String): Option[String] = pattern.r.findFirstMatchIn(code).map(_.group(1))

/** A program that belongs to a project runs where it lies, with its neighbours, data and packages. */
object InPlace:
  /** The folder and the commands. */
  def of(
    file: SourceFile,
    path: Path,
    root: Path,
    files: Vector[(SourceFile, Path)] = Vector.empty,
    models: ProjectModels = ProjectModels()
  ): Option[(Path, Vector[Vector[String]])] =
    val running = LanguageSupport.of(file.language).running
    running.inProject(file, path, root, models).orElse(together(running, file, path, root, files))

  /** A program of several files without a build tool: everything of its language is compiled together. */
  private def together(
    running: Running,
    file: SourceFile,
    path: Path,
    root: Path,
    files: Vector[(SourceFile, Path)]
  ): Option[(Path, Vector[Vector[String]])] =
    val same = files.filter((other, at) => other.language == file.language && at.startsWith(root))
    val sources = running.companions(file, path, same).map((_, at) => root.relativize(at).toString)
      .filter(running.compiled).sorted
    def built = Files.createTempDirectory("aivrelon-build-")
    if sources.size > 1 then running.together(file, sources, () => built).map(root -> _) else None

enum Gate(val title: String):
  case Started extends Gate("No wait")
  case Output extends Gate("Log contains")
  case Port extends Gate("Local TCP port")
  case Success extends Gate("Exit code 0")
  override def toString = title

/** Looks for `wanted` in output that comes in pieces: a line may reach it in several, so the end of the last piece is
  * kept until the line ends.
  */
final class OutputGate(wanted: String):
  private var tail = ""
  def seen(piece: String, ended: Boolean): Boolean =
    val joined = tail + piece
    tail = if ended then "" else joined.takeRight((wanted.length - 1).max(0))
    wanted.nonEmpty && joined.contains(wanted)

case class Service(
  name: String,
  directory: String,
  command: String,
  gate: Gate = Gate.Started,
  matchText: String = "",
  timeout: Int = 60,
  included: Boolean = true
):
  override def toString = name
  def plan: LaunchPlan =
    require(name.nonEmpty, "Enter a service name")
    require(
      directory.nonEmpty && Path.of(directory).isAbsolute && Files.isDirectory(Path.of(directory)),
      "Choose a working directory"
    )
    require(timeout >= 1 && timeout <= 86400, "Timeout must be 1–86400 seconds")
    if gate == Gate.Port then
      require(matchText.toIntOption.exists(p => p > 0 && p <= 65535), "Enter a port from 1 to 65535")
    if gate == Gate.Output then require(matchText.nonEmpty, "Enter a log fragment")
    LaunchPlan(this, List(Service.arguments(command)))

object Service:
  def arguments(line: String): Seq[String] =
    val result = Vector.newBuilder[String]
    val word = StringBuilder()
    var quote = 0.toChar
    var escaped = false
    var active = false
    def finish(): Unit =
      if active then result += word.toString
      word.clear()
      active = false
    line.foreach { c =>
      if escaped then
        word += c
        escaped = false
      else if c == 92 && quote != 39 && !PlatformTools.windows then escaped = true
      else if quote != 0 then
        if c == quote then quote = 0.toChar else word += c
      else if c == 34 || c == 39 then quote = c
      else if c.isWhitespace then finish()
      else word += c
      if !c.isWhitespace || word.nonEmpty then active = true
    }
    require(!escaped && quote == 0, "Close the quote or escape in the command")
    finish()
    val args = result.result()
    require(args.headOption.exists(_.nonEmpty), "Enter a launch command")
    args

case class LaunchPlan(service: Service, commands: List[Seq[String]], temporary: Boolean = false):
  /** Folders that were made for what the compiler builds, wherever a command names them. */
  def built: List[Path] =
    val temp = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath.normalize
    commands.flatten.flatMap(word => Try(Path.of(word)).toOption).filter(path =>
      path.isAbsolute && path.startsWith(temp) && path != temp
    )
      .map(path => temp.resolve(temp.relativize(path).getName(0))).filter(_.getFileName.toString.startsWith(
        "aivrelon-build-"
      )).distinct
object LaunchPlan:
  def file(f: SourceFile): LaunchPlan =
    require(EntryPoint.runnable(f), "No main entry point found")
    val dir = Files.createTempDirectory("aivrelon-run-")
    Files.writeString(dir.resolve(Path.of(f.name).getFileName), f.code)
    LaunchPlan(Service(f.name, dir.toString, "", timeout = 300), EntryPoint.commands(f), true)

final class Supervisor(event: (String, String, String) => Unit):
  private val running = scala.collection.mutable.Map.empty[String, Job]
  private var closed = false
  private val path = PlatformTools.search
  private def executable(name: String): String =
    if name.contains("/") || Path.of(name).isAbsolute || name.contains(java.io.File.separator) then name
    else
      PlatformTools.program(
        name
      ).getOrElse(throw IllegalArgumentException(s"$name not found. Install the toolchain or specify its full path."))
  private def open(port: Int): Boolean =
    Try(Using.resource(new Socket())(_.connect(new InetSocketAddress("127.0.0.1", port), 150))).isSuccess

  def active: Set[String] = synchronized(running.keySet.toSet)
  def start(plans: Seq[LaunchPlan]): Unit = synchronized {
    require(!closed && plans.nonEmpty, "Select services to launch")
    val names = plans.map(_.service.name)
    require(names.distinct.size == names.size, "Service names must be unique")
    val busy = names.filter(running.contains)
    require(busy.isEmpty, "Already running or queued: " + busy.mkString(", "))
    val jobs = plans.map(p => new Job(p))
    jobs.foreach { j =>
      running(j.spec.name) = j
      j.report("Queued")
    }
    Threads.io(() =>
      var proceed = true
      jobs.foreach { j =>
        if !proceed || j.stopped then
          j.finish("Skipped")
          proceed = false
        else proceed = j.launch()
      }
    )
  }

  /** Sends a line of text to a running program's input. False when nothing is running under that name. */
  def send(name: String, text: String): Boolean = synchronized { running.get(name).exists(_.write(text)) }
  def stop(name: String): Unit = synchronized { running.get(name).foreach(_.cancel()) }
  def stopAll(): Unit = synchronized { running.values.toList.foreach(_.cancel()) }
  def close(): Unit = synchronized {
    closed = true
    stopAll()
  }

  private class Job(plan: LaunchPlan):
    val spec = plan.service
    @volatile var stopped = false
    @volatile private var child: Process = null

    /** The program's input. It stays open while the program runs, so typed lines reach it. */
    @volatile private var stdin: java.io.OutputStream = null
    private val ready = CompletableFuture[Boolean]()
    private val dir = Path.of(spec.directory)
    @volatile private var done = false
    def report(status: String, text: String = ""): Unit = event(spec.name, status, text)
    private val inbox = java.util.concurrent.LinkedBlockingQueue[(java.io.OutputStream, String)](200)

    /** A program that does not read fills its input, and the writing waits: so it waits here and not in the window. */
    private lazy val writer = Threads.io(() =>
      while !done do
        Option(inbox.poll(200, TimeUnit.MILLISECONDS)).foreach((out, text) =>
          Try { out.write((text + "\n").getBytes("UTF-8")); out.flush() }
        )
    )

    /** Writes a line to the program's input. False when the program has no open input. */
    def write(text: String): Boolean =
      val out = stdin
      val taken = out != null && !done && child != null && child.isAlive && inbox.offer(out -> text)
      if taken then writer
      taken
    def finish(status: String, reason: String = ""): Unit = Supervisor.this.synchronized {
      if !done then
        done = true
        // Closing waits while a line is being written.
        val input = stdin
        if input != null then
          Threads.io(() =>
            Problems.ignore("The input of a program that ended is closed with it")(input.close())
          )
        running.remove(spec.name)
        report(status, reason)
        ready.complete(false)
        (Option.when(plan.temporary)(dir).toList ++ plan.built).foreach(folder =>
          Try(Using.resource(Files.walk(folder))(_.iterator.asScala.toList.reverse.foreach(Files.deleteIfExists(_))))
        )
    }
    def cancel(): Unit =
      stopped = true
      ready.complete(false)
      val p = child
      if p != null then
        val tree = p.descendants().iterator.asScala.toList.reverse :+ p.toHandle
        tree.foreach(h => Try(h.destroy()))
        Threads.lasting(
          "end-children",
          () =>
            Problems.ignore("What did not end in time is stopped next")(
              java.util.concurrent.CompletableFuture.allOf(tree.map(_.onExit())*).get(500, TimeUnit.MILLISECONDS)
            )
            tree.filter(_.isAlive).foreach(h => Try(h.destroyForcibly()))
        )
    private def signal(): Unit = Supervisor.this.synchronized {
      if !done && !stopped && !ready.isDone then
        report(if spec.gate == Gate.Started then "Running" else "Ready")
        ready.complete(true)
    }
    private def execute(): Unit =
      try
        var exit = 0
        val it = plan.commands.iterator
        while it.hasNext && exit == 0 && !stopped do
          val args = it.next()
          val cmd = executable(PlatformTools.inside(dir, args.head)) +: args.tail
          val builder = Processes.builder(cmd*).directory(dir.toFile).redirectErrorStream(true)
          PlatformTools.putPath(builder.environment(), path.mkString(java.io.File.pathSeparator))
          // Python writes its prompts at once, so a typed answer follows the question on screen.
          builder.environment().put("PYTHONUNBUFFERED", "1")
          val process = Supervisor.this.synchronized {
            if stopped then throw InterruptedException()
            report(if it.hasNext then "Compiling" else "Starting")
            child = builder.start()
            stdin = child.getOutputStream
            child
          }
          if !it.hasNext && spec.gate == Gate.Started then signal()
          Using.resource(process.inputReader(java.nio.charset.StandardCharsets.UTF_8)) { reader =>
            val pending = StringBuilder()
            val gate = OutputGate(spec.matchText)
            def emit(text: String, ended: Boolean): Unit =
              report("", text)
              if spec.gate == Gate.Output && gate.seen(text, ended) then signal()
            // A prompt such as "First number: " has no line end, so a line is also shown when no more text is ready.
            var code = reader.read()
            while code != -1 do
              if code == '\n' then
                emit(pending.toString.stripSuffix("\r"), ended = true)
                pending.clear()
              else pending.append(code.toChar)
              // A line without an end is shown in pieces, so that it does not fill the memory.
              if pending.nonEmpty && (!reader.ready() || pending.length >= Lines.longest) then
                emit(pending.toString, ended = false)
                pending.clear()
              code = reader.read()
            if pending.nonEmpty then emit(pending.toString, ended = true)
          }
          exit = process.waitFor()
        if stopped then finish("Stopped")
        else
          if exit == 0 && spec.gate == Gate.Success then signal()
          val missing = !ready.isDone && exit == 0
          finish(if missing then "Not ready" else s"Exit $exit", if missing then "Exited before readiness" else "")
      catch
        case _: InterruptedException => finish("Stopped")
        case NonFatal(e)             =>
          if child != null && child.isAlive then cancel()
          finish("Failed", e.getMessage)
    def launch(): Boolean =
      try
        if spec.gate == Gate.Port && open(spec.matchText.toInt) then
          finish("Failed", "Port " + spec.matchText + " is already in use")
          return false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(spec.timeout)
        Supervisor.this.synchronized {
          if closed || stopped then finish("Stopped")
          else Threads.io(() => execute())
        }
        if spec.gate == Gate.Port then
          Waiting.until((deadline - System.nanoTime()).nanos, 100) {
            val p = child
            if !ready.isDone && p != null && p.isAlive && open(spec.matchText.toInt) then signal()
            ready.isDone
          }
        ready.get(math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
      catch
        case _: TimeoutException =>
          Supervisor.this.synchronized {
            report("Timeout", "Not ready after " + spec.timeout + "s. Remaining steps skipped.")
            cancel()
          }
          false
        case NonFatal(e) =>
          finish("Failed", e.getMessage)
          false
