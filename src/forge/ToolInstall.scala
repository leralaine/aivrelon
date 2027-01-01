package forge

import java.nio.file.{Files, Path}
import scala.util.Try

/** Where the missing tools of one press go. */
enum Where(val title: String):
  case Own extends Where("aivrelon's own folder")
  case System extends Where("the package manager of this computer")

/** One step of bringing and setting up tools, as the person sees it before saying yes. */
enum PlanStep:
  case Fetch(tool: Tool, recipe: OwnRecipe, download: Download)
  case Run(title: String, command: Vector[String], environment: Map[String, String] = Map.empty)
  case Work(title: String, words: String, run: (String => Unit) => Unit)
  case Terminal(commands: Vector[String])

  def words(root: Path): String = this match
    case Fetch(tool, recipe, download) =>
      s"${tool.title} ${download.version}: download ${download.url}\n" +
        s"  ${download.digest.words}, published by ${recipe.maker}" +
        download.size.fold("")(size => s", ${math.max(1, size >> 20)} MB") +
        s"\n  Unpack into ${root.resolve(tool.id)}"
    case Run(title, command, _) => s"$title: run ${PluginScript.shown(command)}"
    case Work(title, words, _)  => s"$title: $words"
    case Terminal(commands)     =>
      "In a terminal, where the package manager may ask for your password:\n" + commands.map("  " + _).mkString("\n")

/** What one press does, in order, and what it cannot do. `later` are set-up steps that wait for the terminal. */
case class ToolPlan(steps: Vector[PlanStep], problems: Vector[String], later: Vector[String] = Vector.empty):
  def empty: Boolean = steps.isEmpty
  def terminal: Vector[String] = steps.collect { case PlanStep.Terminal(commands) => commands }.flatten
  def text(root: Path = ToolFolder.root): String =
    (steps.map(_.words(root)) ++
      Option.when(later.nonEmpty)("When the terminal is done, press Check again; then aivrelon sets up: " +
        later.mkString(", ") + ".") ++
      problems).mkString("\n\n")

object ToolPlan:
  /** Reads the makers' lists of the missing tools of aivrelon's folder and puts every step in order. It reads from the
    * network, so it never runs on the window's thread.
    */
  def make(
    tools: Vector[Tool],
    where: Where,
    platform: Platform = Platform.here,
    network: ToolNetwork = ToolNetwork.web,
    find: String => Option[String] = PlatformTools.program
  ): ToolPlan =
    val wanted = tools.distinctBy(_.id)
    val missing = wanted.filterNot(_.found)
    val (own, rest) = missing.partition(tool => (where == Where.Own || tool.version.nonEmpty) && tool.own.nonEmpty)
    val (system, nowhere) = rest.partition(_.bySystem(platform.system, find))
    val fetched = own.map(tool =>
      tool -> tool.own.get.resolve(network, platform).left.map(reason => s"${tool.title}: $reason")
    )
    val fetches = fetched.collect { case (tool, Right(download)) =>
      val recipe = tool.own.get
      val folder = ToolFolder.folder(tool.id)
      PlanStep.Fetch(tool, recipe, download) +: recipe.after(folder, platform).map(command =>
        PlanStep.Run(
          tool.title,
          command,
          recipe.environment.map((key, value) => key -> folder.resolve(value).normalize.toString)
        )
      )
    }.flatten
    val coming = fetched.collect { case (tool, Right(_)) => tool }
    def setup(tool: Tool): Vector[PlanStep] = tool.setup.filterNot(_.ready()).flatMap { step =>
      step.work.map((words, run) => PlanStep.Work(step.title, words, run)).toVector ++
        step.commands().map(command => PlanStep.Run(step.title, command))
    }
    val ready = wanted.filter(tool => tool.found || coming.contains(tool))
    val terminal = Installer.commandsFor(system, platform.system, find)
    ToolPlan(
      fetches ++ ready.flatMap(setup) ++ Option.when(terminal.nonEmpty)(PlanStep.Terminal(terminal)),
      fetched.collect { case (_, Left(problem)) => problem } ++ nowhere.map(tool =>
        s"${tool.title}: aivrelon cannot bring it here${
            if where == Where.System then " through the package manager" else ""
          }; " +
          s"get it from ${tool.need.site}"
      ),
      system.flatMap(_.setup.map(_.title))
    )

/** Carries out a plan beside the window: downloads, checks the digest, unpacks into aivrelon's folder and runs the
  * set-up commands. A step that fails stops the rest; a tool whose download failed leaves nothing behind.
  */
object ToolInstall:
  final class Cancelled extends Exception("Stopped.")

  /** Runs every step but the terminal, which the window opens. `say` hears progress and the output of commands. */
  def run(
    plan: ToolPlan,
    say: String => Unit,
    cancelled: () => Boolean = () => false,
    network: ToolNetwork = ToolNetwork.web,
    platform: Platform = Platform.here
  ): Either[String, Unit] =
    plan.steps.foldLeft[Either[String, Unit]](Right(())) { (before, step) =>
      before.flatMap { _ =>
        if cancelled() then Left("Stopped.")
        else
          Try(step match
            case PlanStep.Fetch(tool, recipe, download) =>
              fetch(tool, recipe, download, network, platform, say, cancelled)
            case PlanStep.Run(title, command, environment) => execute(title, command, environment, say, cancelled)
            case PlanStep.Work(title, _, work)             =>
              say(title + "…")
              work(say)
            case PlanStep.Terminal(_) => ()).toEither.left.map(error => Problems.text(error))
      }
    }

  /** Downloads one tool, checks it and puts it into its folder. The old folder goes only when the new one is whole. */
  def fetch(
    tool: Tool,
    recipe: OwnRecipe,
    download: Download,
    network: ToolNetwork,
    platform: Platform,
    say: String => Unit,
    cancelled: () => Boolean = () => false
  ): Unit =
    val root = Files.createDirectories(ToolFolder.root)
    val work = Files.createTempDirectory(root, "." + tool.id + "-")
    try
      val file = work.resolve("download")
      var shown = -1L
      say(s"Downloading ${tool.title} ${download.version} from ${download.url}")
      network.download(
        download.url,
        file,
        download.size.map(_ + (1L << 20)).getOrElse(3L << 30),
        done =>
          if cancelled() then throw Cancelled()
          if done / (10L << 20) != shown then
            shown = done / (10L << 20)
            say(s"${tool.title}: ${done >> 20} MB" + download.size.fold("")(size => s" of ${size >> 20} MB"))
      )
      if !download.digest.matches(file) then
        throw java.io.IOException(
          s"The download of ${tool.title} is not the file its maker published (${download.digest.algorithm} differs). Nothing was installed."
        )
      say(s"${tool.title}: the ${download.digest.algorithm} is the published one. Unpacking…")
      val unpacked = Files.createDirectory(work.resolve("tool"))
      download.kind match
        case Some(Archives.Kind.Package) =>
          val manifest = Archives.unpackPackage(file, unpacked)
          if "pack-" + manifest.id != tool.id || manifest.version != download.version then
            throw java.io.IOException(
              s"The package is ${manifest.id} ${manifest.version}, not ${tool.title} ${download.version}. Nothing was installed."
            )
        case Some(kind) => Archives.unpack(file, kind, unpacked, download.program)
        case None       =>
          val program = unpacked.resolve(download.program)
          Files.move(file, program)
          Archives.executable(program)
      def place(pattern: String): String =
        ToolRecipes.locate(unpacked, pattern).getOrElse(
          throw java.io.IOException(s"The download of ${tool.title} has no $pattern inside.")
        )
      val record = OwnTool(
        tool.id,
        tool.title,
        download.version,
        download.url,
        download.digest.words,
        recipe.bins(platform).map(pattern => if download.kind.isEmpty then pattern else place(pattern)),
        recipe.home(platform).map(place),
        recipe.environment
      )
      // A folder named in the environment (the homes of rustup) is made by the commands after unpacking.
      ToolFolder.writeRecord(unpacked, record)
      val target = ToolFolder.folder(tool.id)
      val aside = work.resolve("old")
      PackLoader.release(tool.id)
      JvmHelp.replace(unpacked, target, aside)
      ToolFolder.refresh()
      say(s"${tool.title} ${download.version} is in ${target}")
    finally PluginRepositories.deleteTree(work)

  /** Runs one command with the tools of aivrelon's folder in its PATH and tells its output line by line. */
  def execute(
    title: String,
    command: Vector[String],
    environment: Map[String, String],
    say: String => Unit,
    cancelled: () => Boolean = () => false
  ): Unit =
    val program = PlatformTools.program(command.head).getOrElse(
      throw java.io.IOException(s"$title: ${command.head} was not found.")
    )
    say(s"$title: ${PluginScript.shown(command)}")
    val builder = Processes.builder(program +: command.tail*).redirectErrorStream(true)
    builder.directory(Files.createDirectories(ToolFolder.root).toFile)
    environment.foreach((key, value) => builder.environment().put(key, value))
    PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    val process = builder.start()
    process.getOutputStream.close()
    val last = scala.collection.mutable.Queue.empty[String]
    val reader = Threads.io(
      "tool-output",
      () =>
        scala.util.Using.resource(java.io.BufferedReader(java.io.InputStreamReader(process.getInputStream, "UTF-8"))) {
          lines =>
            Lines.of(lines).foreach { line =>
              say(line.take(500))
              last.synchronized {
                last.enqueue(line.take(500))
                if last.size > 8 then last.dequeue()
              }
            }
        }
    )
    val deadline = System.nanoTime + 30L * 60 * 1_000_000_000
    while process.isAlive && System.nanoTime < deadline && !cancelled() do
      process.waitFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)
    if process.isAlive then
      Processes.end(process)
      throw java.io.IOException(if cancelled() then "Stopped." else s"$title took longer than 30 minutes.")
    reader.join(2000)
    if process.exitValue != 0 then
      throw java.io.IOException(
        s"$title failed (exit code ${process.exitValue}):\n" + last.synchronized(last.mkString("\n"))
      )
