package forge
import javafx.application.Platform
import java.nio.file.{Files, Path, Paths}
import scala.concurrent.duration.*
import scala.util.Try

/** The download center: SDKs and Maven libraries, one download at a time, step by step. A component of the main window:
  * it knows only what it is given, and the settings show its buttons.
  *
  * @param status
  *   writes a line into the window's status
  * @param terminal
  *   writes into the Output console
  * @param console
  *   brings the Output console forward
  * @param tasks
  *   the window's task list, where every step can be seen and stopped
  * @param scalaCli
  *   finds Scala CLI, which resolves libraries and installs some SDKs
  */
private[forge] final class Downloads(
  status: String => Unit,
  terminal: String => Unit,
  console: () => Unit,
  tasks: TaskQueue,
  scalaCli: () => Option[Path] = () => Downloads.scalaCli()
):
  // All three are owned by the window's thread.
  private var active: Option[CliExecution] = None
  private var busy = false
  private var cancelled = false

  /** Whether a download runs now. */
  def running: Boolean = busy

  /** Installs an SDK or a toolchain into the folder the person typed. */
  def install(resource: InstallResource, rawTarget: String): Unit =
    if busy then
      status("Another download is already running")
      return
    if resource == InstallResource.XcodeTools && DownloadService.xcodeToolchainInstalled then
      status("Xcode Swift / C++ toolchain is already installed")
      terminal("Xcode toolchain found: /usr/bin/swiftc")
      return
    DownloadService.prepareTarget(Downloads.userPath(rawTarget)) match
      case Left(reason)  => status(reason)
      case Right(target) =>
        try
          if resource != InstallResource.XcodeTools then
            Files.createDirectories(DownloadService.resourceDirectory(resource, target))
          DownloadService.steps(resource, target, scalaCli().getOrElse(Paths.get("scala-cli"))) match
            case Left(reason) => status(reason)
            case Right(steps) =>
              begin(s"Installing ${resource.title} into $target", "Downloading " + resource.title + "…")
              run(steps, 0, target, DownloadService.environment(resource, target), resource.title + " installed")
        catch case error: Exception => status(Problems.text(error))

  /** Resolves a Maven library with its dependencies into the folder's `maven-cache`. */
  def resolveLibrary(value: String, rawTarget: String): Unit =
    if busy then
      status("Another download is already running")
      return
    DownloadService.prepareTarget(Downloads.userPath(rawTarget)) match
      case Left(reason)  => status(reason)
      case Right(target) =>
        scalaCli() match
          case None       => status("Scala CLI was not found in the application bundle")
          case Some(tool) =>
            DownloadService.libraryCommand(tool, value) match
              case Left(reason)   => status(reason)
              case Right(command) =>
                begin(s"Resolving ${value.trim} into ${target.resolve("maven-cache")}", "Resolving Maven library…")
                val environment = DownloadService.libraryEnvironment(target) +
                  ("JAVA_HOME" -> System.getProperty("java.home"))
                run(Vector(command), 0, target, environment, "Maven library and transitive dependencies are ready")

  /** Stops the running download. */
  def cancel(): Unit =
    if busy then
      cancelled = true
      active.foreach(_.cancel())
      status("Cancelling download…")

  /** Stops everything when the window closes. */
  def close(): Unit =
    cancelled = true
    active.foreach(_.cancel())
    active = None

  private def begin(line: String, state: String): Unit =
    busy = true
    cancelled = false
    console()
    terminal(line)
    status(state)

  private def run(
    steps: Vector[Seq[String]],
    index: Int,
    workingDirectory: Path,
    environment: Map[String, String],
    successMessage: String
  ): Unit =
    if cancelled || index >= steps.size then
      busy = false
      active = None
      if !cancelled then status(successMessage)
      return
    try
      val execution = CliRunner.start(steps(index), workingDirectory, 30.minutes, environment)
      tasks.track("Download · step " + (index + 1) + " of " + steps.size, "download", execution)
      active = Some(execution)
      terminal("❯ " + steps(index).head + " [step " + (index + 1) + "/" + steps.size + "]")
      execution.result.whenComplete((result, error) =>
        Platform.runLater(() =>
          active = None
          if error != null then
            busy = false
            status(Problems.text(error))
          else if result.cancelled || cancelled then
            busy = false
            status("Download cancelled; process stopped")
          else if result.timedOut then
            busy = false
            terminal("Download timed out after 30 minutes")
            status("Download timed out")
          else if result.exitCode != 0 then
            busy = false
            terminal(result.combinedOutput + s"\nDownload failed · exit ${result.exitCode}")
            status("Download failed · exit " + result.exitCode)
          else
            if result.combinedOutput.nonEmpty then terminal(result.combinedOutput)
            if index + 1 == steps.size then
              busy = false
              status(successMessage)
            else run(steps, index + 1, workingDirectory, environment, successMessage)
        )
      )
    catch
      case error: Exception =>
        busy = false
        active = None
        status(Problems.text(error))

private[forge] object Downloads:
  /** A folder the person typed: `~` and `~/…` mean the home folder. */
  def userPath(raw: String): Path =
    val value = Option(raw).getOrElse("").trim
    if value == "~" then Paths.get(System.getProperty("user.home"))
    else if value.startsWith("~/") then Paths.get(System.getProperty("user.home"), value.drop(2))
    else Paths.get(value)

  /** Scala CLI of the application: `AIVRELON_HOME/.tools`, `.tools` of the working folder, or `tools` of the bundle. */
  def scalaCli(): Option[Path] =
    val sourcePath = Try(Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)).toOption
    val candidates = Seq(
      sys.env.get("AIVRELON_HOME").map(path => Paths.get(path, ".tools")),
      Some(Paths.get(System.getProperty("user.dir"), ".tools")),
      sourcePath.map(path => (if Files.isDirectory(path) then path else path.getParent).resolve("tools"))
    ).flatten.flatMap(folder => Seq("scala-cli", "scala-cli.exe").map(folder.resolve))
    // The app no longer carries scala-cli: it comes with the Scala pack, into aivrelon's tool folder or the system.
    candidates.find(Files.isExecutable(_)).orElse(PlatformTools.program("scala-cli").map(Paths.get(_)))
