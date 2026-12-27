package forge
import scala.annotation.nowarn
import javafx.animation.{KeyFrame, Timeline}
import javafx.application.{Application, Platform}
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.collections.{FXCollections, ObservableList}
import javafx.concurrent.Task
import javafx.event.ActionEvent
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.{Scene, control => jfxc, shape => jfxshape}
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCodeCombination, KeyCombination, KeyEvent}
import javafx.scene.layout.*
import javafx.scene.shape.SVGPath
import javafx.scene.paint.Color
import javafx.stage.{DirectoryChooser, Modality, Popup, Stage, StageStyle}
import javafx.util.Duration
import org.fxmisc.richtext.CodeArea
import org.fxmisc.richtext.LineNumberFactory
import java.nio.file.{Files, Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.{CompletableFuture, Executors, TimeUnit}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.concurrent.duration.*
import scala.util.Try
import scala.util.chaining.*

/** Downloading libraries and resources. A part of the main window. */
private[forge] trait IdeDownloads:
  app: ForgeIde =>


  private[forge] def resolveUserPath(raw: String): Path =
    val value = Option(raw).getOrElse("").trim
    if value == "~" then Paths.get(System.getProperty("user.home"))
    else if value.startsWith("~/") then Paths.get(System.getProperty("user.home"), value.drop(2))
    else Paths.get(value)

  private[forge] def scalaCliPath(): Option[Path] =
    val sourcePath = Try(Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)).toOption
    val candidates = Seq(
      sys.env.get("AIVRELON_HOME").map(path => Paths.get(path, ".tools")),
      Some(Paths.get(System.getProperty("user.dir"), ".tools")),
      sourcePath.map(path => (if Files.isDirectory(path) then path else path.getParent).resolve("tools"))
    ).flatten.flatMap(folder => Seq("scala-cli", "scala-cli.exe").map(folder.resolve))
    candidates.find(Files.isExecutable(_))

  private[forge] def startResourceInstall(resource: InstallResource, rawTarget: String): Unit =
    if downloadRunning then
      setStatus("Another download is already running")
      return
    if resource == InstallResource.XcodeTools && DownloadService.xcodeToolchainInstalled then
      setStatus("Xcode Swift / C++ toolchain is already installed")
      appendTerminal("Xcode toolchain found: /usr/bin/swiftc")
      return
    DownloadService.prepareTarget(resolveUserPath(rawTarget)) match
      case Left(reason) => setStatus(reason)
      case Right(target) =>
        try
          if resource != InstallResource.XcodeTools then Files.createDirectories(DownloadService.resourceDirectory(resource, target))
          DownloadService.steps(resource, target, scalaCliPath().getOrElse(Paths.get("scala-cli"))) match
            case Left(reason) => setStatus(reason)
            case Right(steps) =>
              downloadRunning = true
              downloadCancelled = false
              showConsole("Output")
              appendTerminal(s"Installing ${resource.title} into $target")
              setStatus("Downloading " + resource.title + "…")
              runDownloadSteps(steps, 0, target, DownloadService.environment(resource, target), resource.title + " installed")
        catch case error: Exception => setStatus(Problems.text(error))

  private[forge] def startLibraryDownload(value: String, rawTarget: String): Unit =
    if downloadRunning then
      setStatus("Another download is already running")
      return
    DownloadService.prepareTarget(resolveUserPath(rawTarget)) match
      case Left(reason) => setStatus(reason)
      case Right(target) => scalaCliPath() match
        case None => setStatus("Scala CLI was not found in the application bundle")
        case Some(scalaCli) => DownloadService.libraryCommand(scalaCli, value) match
          case Left(reason) => setStatus(reason)
          case Right(command) =>
            downloadRunning = true
            downloadCancelled = false
            showConsole("Output")
            appendTerminal(s"Resolving ${value.trim} into ${target.resolve("maven-cache")}")
            setStatus("Resolving Maven library…")
            val environment = DownloadService.libraryEnvironment(target) + ("JAVA_HOME" -> System.getProperty("java.home"))
            runDownloadSteps(Vector(command), 0, target, environment, "Maven library and transitive dependencies are ready")

  private[forge] def runDownloadSteps(
      steps: Vector[Seq[String]],
      index: Int,
      workingDirectory: Path,
      environment: Map[String, String],
      successMessage: String
  ): Unit =
    if downloadCancelled || index >= steps.size then
      downloadRunning = false
      activeDownload = None
      if !downloadCancelled then setStatus(successMessage)
      return
    try
      val execution = CliRunner.start(steps(index), workingDirectory, 30.minutes, environment)
      activeDownload = Some(execution)
      appendTerminal("❯ " + steps(index).head + " [step " + (index + 1) + "/" + steps.size + "]")
      execution.result.whenComplete((result, error) => Platform.runLater(() =>
        activeDownload = None
        if error != null then
          downloadRunning = false
          setStatus(Problems.text(error))
        else if result.cancelled || downloadCancelled then
          downloadRunning = false
          setStatus("Download cancelled; process stopped")
        else if result.timedOut then
          downloadRunning = false
          appendTerminal("Download timed out after 30 minutes")
          setStatus("Download timed out")
        else if result.exitCode != 0 then
          downloadRunning = false
          appendTerminal(result.combinedOutput + s"\nDownload failed · exit ${result.exitCode}")
          setStatus("Download failed · exit " + result.exitCode)
        else
          if result.combinedOutput.nonEmpty then appendTerminal(result.combinedOutput)
          if index + 1 == steps.size then
            downloadRunning = false
            setStatus(successMessage)
          else runDownloadSteps(steps, index + 1, workingDirectory, environment, successMessage)
      ))
    catch case error: Exception =>
      downloadRunning = false
      activeDownload = None
      setStatus(Problems.text(error))

  private[forge] def cancelDownload(): Unit =
    if downloadRunning then
      downloadCancelled = true
      activeDownload.foreach(_.cancel())
      setStatus("Cancelling download…")

  private[forge] def generateTheme(mood: String): Unit =
    if mood == null || mood.trim.isEmpty then
      setStatus("Describe the desired theme first")
      return
    if themeGeneration.nonEmpty || activeAi.nonEmpty then
      setStatus("Another AI request is already running")
      return
    val snapshot = aiSnapshot
    providerAction(state.provider.get()) match
      case None => setStatus("Choose an available AI provider")
      case Some(requestModel) =>
        setStatus("Generating a validated theme…")
        try
          val execution = requestModel(ThemeContract.generatorPrompt(mood))
          themeGeneration = Some(execution)
          execution.result.whenComplete((result, error) => Platform.runLater(() =>
            themeGeneration = None
            if error != null then setStatus(error.getMessage)
            else if result.exitCode != 0 then setStatus(result.combinedOutput)
            else ThemeContract.parse(result.stdout) match
              case Left(reason) => setStatus("Theme rejected: " + reason)
              case Right(theme) if snapshot != aiSnapshot || !access.permit("Apply theme " + theme.serialized,theme.serialized) =>
                setStatus("Theme not applied. Review AI permissions.")
              case Right(theme) =>
                customTheme = Some(theme)
                state.theme.set("Custom")
                applyAppearance()
                setStatus("Applied AI theme: " + theme.name)
          ))
        catch case error: Exception => setStatus(error.getMessage)
