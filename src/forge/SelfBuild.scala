package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.util.Try

/** Build → Build and Restart aivrelon (aivrelon-178, R-0.4 of the roadmap): builds the open checkout of aivrelon with
  * its build recipe and starts the new build. The running aivrelon stays until the new one has shown its window; a
  * build that fails, or a new build that does not start, leaves the person in the running one. It is offered only for a
  * checkout of aivrelon, and asks first, because the build replaces the app it makes.
  */
object SelfBuild:
  /** The variable that names the file a new build writes once its window is shown. */
  val startedKey = "AIVRELON_STARTED"

  /** Whether a folder is a checkout of aivrelon itself: its window's source and its build. */
  def isAivrelon(root: Path): Boolean =
    val window = root.resolve("src/forge/ForgeIde.scala")
    Files.isRegularFile(root.resolve("project.scala")) && Files.isRegularFile(window) &&
    Vector("build.sh", "build.cmd").exists(name => Files.isRegularFile(root.resolve(name))) &&
    Try(Files.readString(window, UTF_8).contains("final class ForgeIde")).getOrElse(false)

  /** Told by a new build once its window is shown, so that the one that started it may end. */
  def announce(environment: Map[String, String] = sys.env): Unit =
    environment.get(startedKey).filter(_.nonEmpty).foreach(file =>
      Problems.ignore("The build that waits gives up after its time and stays")(
        Files.writeString(Path.of(file), ProcessHandle.current.pid.toString, UTF_8)
      )
    )

  /** The program of the new build: from the build's own words ("Built: <path>"), else where the build of this system
    * puts it. None when there is none.
    */
  def program(root: Path, output: String, os: String = sys.props.getOrElse("os.name", "")): Option[Path] =
    val name = os.toLowerCase
    val said = output.linesIterator.map(_.trim).collect {
      case line if line.startsWith("Built:") => line.stripPrefix("Built:").trim
    }.toVector.map(text => Try(root.resolve(text).normalize).toOption).flatten
    def runnable(path: Path): Option[Path] =
      val text = path.toString
      if text.endsWith(".app") then Some(path.resolve("Contents/MacOS/aivrelon"))
      else if text.toLowerCase.endsWith(".exe") && !path.getFileName.toString.toLowerCase.contains("setup") then
        Some(path)
      // Linux names the archive; the program beside it is the one the archive holds.
      else if text.endsWith(".tar.gz") then Some(path.getParent.resolve("aivrelon/bin/aivrelon"))
      else None
    val usual =
      if name.contains("mac") then root.resolve("release/apps.noindex/aivrelon.app/Contents/MacOS/aivrelon")
      else if name.contains("windows") then root.resolve("release/aivrelon/aivrelon.exe")
      else root.resolve("release/aivrelon/bin/aivrelon")
    (said.flatMap(runnable) :+ usual).find(Files.isRegularFile(_))

  /** Starts the new build so that it outlives this program: no pipes to this one, its words in a log. */
  def start(program: Path, started: Path, log: Path): Process =
    val builder = Processes.builder(Vector(program.toString), program.getParent)
    builder.environment().put(startedKey, started.toString)
    builder.redirectErrorStream(true).redirectOutput(log.toFile)
      .redirectInput(ProcessBuilder.Redirect.from(Path.of(if Recipes.onWindows then "NUL" else "/dev/null").toFile))
      .start()

  /** Waits until the new build says its window is shown. Left with the reason when it ends first or takes too long;
    * then it is ended, and the running aivrelon stays.
    */
  def waitStarted(process: Process, started: Path, log: Path, seconds: Int = 120): Either[String, Unit] =
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong)
    while !Files.exists(started) && process.isAlive && System.nanoTime() < deadline do
      process.waitFor(200, TimeUnit.MILLISECONDS)
    if Files.exists(started) then Right(())
    else
      val said = Recipes.tail(log, 20)
      if process.isAlive then
        Processes.end(process)
        Left(s"The new build did not show its window within $seconds s, so it was ended. Its words: $log\n$said")
      else Left(s"The new build ended at its start (exit ${process.exitValue}). Its words: $log\n$said")

  /** What the person is asked before anything runs. */
  def question(root: Path, recipe: Recipes.Recipe): String =
    s"Build this checkout ($root) with ${recipe.words(Recipes.onWindows).mkString(" ")} and start the new build?\n\n" +
      "The build replaces the app it makes and runs every test, so it takes minutes. This window stays open and " +
      "usable until the new build has shown its window; if the build or the start fails, you go on working here."

  /** The whole: the build recipe, then the new build started. Right with the program when it runs; Left with what
    * failed, and the running aivrelon stays.
    */
  def run(
    root: Path,
    recipe: Recipes.Recipe,
    sandbox: RunScope.Sandbox = RunScope.current,
    queue: Option[TaskQueue] = None,
    stopper: Recipes.Stopper = Recipes.Stopper(),
    logs: Path = Recipes.logs,
    locks: Path = Recipes.logs.resolveSibling("locks"),
    said: String => Unit = _ => (),
    seconds: Int = 120
  ): Either[String, Path] =
    val built = Recipes.run(recipe, root, Map.empty, sandbox, queue, stopper, logs, locks, said)
    if !built.passed then Left(built.words.capitalize + "\n" + built.tail)
    else
      val output = Try(Files.readString(built.log, UTF_8)).getOrElse(built.tail)
      program(root, output).toRight(
        s"The build passed but its program was not found (no \"Built: <path>\" line). The whole log: ${built.log}"
      ).flatMap { found =>
        said("starts the new build: " + found)
        val started = logs.resolve(s"started-${ProcessHandle.current.pid}-${System.nanoTime()}")
        val log = logs.resolve(s"new-build-${ProcessHandle.current.pid}.log")
        Files.deleteIfExists(started)
        Try(start(found, started, log)).toEither.left.map(problem =>
          "The new build could not start: " + Problems.text(problem)
        ).flatMap(waitStarted(_, started, log, seconds)).map { _ =>
          Problems.ignore("A file left in the logs folder is harmless")(Files.deleteIfExists(started))
          found
        }
      }
