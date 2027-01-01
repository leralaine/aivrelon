package forge

import javafx.application.{Application, Platform}
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import javafx.scene.shape.SVGPath
import javafx.stage.{Stage, StageStyle}

import java.nio.file.{Files, Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.{CompletableFuture, TimeUnit}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

case class VariableRow(name: String, value: String)

object Main:
  def main(args: Array[String]): Unit =
    if args.headOption.contains("--check-plugin") then System.exit(PluginCheck.main(args.toVector.tail))
    else if args.headOption.contains("--write-catalog") then System.exit(PluginPublish.main(args.toVector.tail))
    else if args.headOption.contains("--split-base") then System.exit(BaseSplit.main(args.toVector.tail))
    else if args.headOption.contains("--cli") then System.exit(Cli.main(args.toVector.tail))
    else if args.headOption.contains("--mcp") then System.exit(Mcp.main(args.toVector.tail))
    else if args.headOption.contains("--train") then
      Training.prepare()
      Application.launch(classOf[ForgeIde])
    else Application.launch(classOf[ForgeIde], args*)

final class ForgeIde extends Application,
      IdeProjects,
      IdeSides,
      IdeEditor,
      IdeCodeNavigation,
      IdeCompletion,
      IdeAssistant,
      IdeAssistantSetup,
      IdeVoice,
      IdeBottomPanel,
      IdeMenus,
      IdeFiles,
      IdeRefactoring,
      IdeViews,
      IdeRunning,
      IdeDebugging,
      IdeSetup,
      IdePlugins,
      IdeSettings,
      IdeDownloads,
      IdeAppearance:
  private[forge] val state = IdeState()
  // A test keeps its own settings, so that it never touches those of the person.
  private[forge] val preferences = sys.props.get(
    "aivrelon.prefs"
  ).fold(Preferences.userNodeForPackage(classOf[ForgeIde]))(Preferences.userRoot().node(_))
  private[forge] val debugSession = DebugSession()
  private[forge] val openedFiles = mutable.LinkedHashSet.empty[SourceFile]
  private[forge] lazy val session = SessionMemory(preferences.node("session"))
  private[forge] lazy val places = Places(preferences.node("places"))

  /** The session of the last start, until its project is open. Nothing is remembered before that. */
  private[forge] var restoring = Option.empty[SavedSession]
  private[forge] def permissionScope: String = project.map(_.root.toString).getOrElse("aivrelon-demo")
  private[forge] def aiIdentity: String =
    val name = state.provider.get()
    localModels.find(_.name == name).map(m => m.name + " · " + m.base + " · " + m.model).getOrElse(name)
  private[forge] val ui = Ui(() => root)
  private[forge] var themeTokens = ""
  private[forge] lazy val access = AccessUI(
    preferences.node("aiPermissions"),
    ui,
    () => permissionScope,
    () => aiIdentity,
    msg => appendLog("ACCESS", msg)
  )
  private[forge] def aiSnapshot = (permissionScope, aiIdentity, access.mode)
  private[forge] val projectButton = MenuButton("aivrelon-demo")
  private[forge] lazy val recent = ProjectHistory(preferences.node("projects"))
  private[forge] var project = Option.empty[Project]
  private[forge] var switching = false
  private[forge] val treeFiles = mutable.Map.empty[TreeItem[String], SourceFile]
  private[forge] val folderTree = FolderTree(
    Project.list,
    () => icon("folder"),
    FileIcons(_),
    fill => {
      val selecting = selectingFile
      selectingFile = true
      try fill()
      finally selectingFile = selecting
    }
  )
  private[forge] def treePaths = folderTree.paths
  private[forge] def folderItems = folderTree.folders
  private[forge] def files = project.map(_.files).getOrElse(DemoData.files)
  private[forge] def shortName(file: SourceFile) = Path.of(file.name).getFileName.toString
  private[forge] def projectName =
    project.map(p => Option(p.root.getFileName).fold("/ ")(_.toString)).getOrElse("aivrelon-demo")
  private[forge] def onSave(action: String): Set[String] =
    Settings.onSave(action)(preferences).split(",").filter(_.nonEmpty).toSet
  private[forge] val fileFormat = label("", "small")

  override def start(stage: Stage): Unit =
    // It asks a program of the system, so it runs beside the building of the window.
    val dark = CompletableFuture.supplyAsync(() => SystemTheme.isDark())
    loadPreferences()
    // The plugin folders are read beside the building of the window; the theme and the menu are the first to need them.
    val reading = CompletableFuture.supplyAsync(() =>
      Try {
        Problems.ignore("What was interrupted does not run until it is brought back")(pluginStore.recover())
        pluginStore.list
      }
    )
    root = BorderPane()
    root.getStyleClass.addAll("root", "app-root")
    if PlatformTools.mac then
      // A preview of JavaFX, which it marks as deprecated until it is final.
      stage.initStyle(StageStyle.EXTENDED)
      HeaderBar.setSystemButtonHeight(stage, 52)
    root.setTop(createTopBar())
    root.setLeft(createWorkspaceNavigation())
    root.setCenter(workspace)
    workspace.setCenter(createEditor())
    createAiPanel()
    workspace.setRight(docks.assistant)
    root.setBottom(createBottomPanel())
    val bounds = javafx.stage.Screen.getPrimary.getVisualBounds
    val (width, height) = WindowSize.first(bounds.getWidth, bounds.getHeight, PlatformTools.linux)
    val scene = Scene(root, width, height)
    scene.getStylesheets.add(Stylesheet.address)
    appIcon.addListener((_, _, image) => stage.getIcons.setAll(image))
    if appIcon.get() != null then stage.getIcons.setAll(appIcon.get())
    stage.setTitle("aivrelon — aivrelon-demo")
    // Tiling window managers give narrow windows; a small screen, or a large one scaled up, gives less than 700 points.
    val (leastWidth, leastHeight) = WindowSize.least(bounds.getWidth, bounds.getHeight, PlatformTools.linux)
    stage.setMinWidth(leastWidth)
    stage.setMinHeight(leastHeight)
    stage.setScene(scene)
    // On a Mac the keys belong to the menu at the top of the screen. Elsewhere there is no such menu.
    if !PlatformTools.mac then
      scene.addEventFilter(
        KeyEvent.KEY_PRESSED,
        event =>
          if Keymap.run(menus.flatMap(_._2), event, menuKeys.allows, otherWindow.isEmpty) then event.consume()
      )
    stage.setOnCloseRequest(e =>
      if confirmChanges(project.toVector.flatMap(_.modified)) then shutdown()
      else e.consume()
    )
    // Themes of plugins count from the first colouring on.
    val installed = reading.join()
    installed.foreach(found => active = ActivePlugins.from(found))
    systemDark = dark.join()
    applyTheme()
    if Training.running then stage.setOpacity(0)
    stage.show()
    if Training.running then
      // Long enough for the file of the project to be coloured and analysed.
      val enough = javafx.animation.PauseTransition(javafx.util.Duration.seconds(5))
      enough.setOnFinished { _ =>
        Training.finish()
        System.exit(0)
      }
      enough.play()
      println("Window shown after " + java.lang.management.ManagementFactory.getRuntimeMXBean.getUptime + " ms")
    docks.settle()
    // Without it macOS takes every button for disabled.
    Try(MacAccessibility.install()).failed.foreach(Problems.note("Accessibility", _))
    Problems.report = line => Platform.runLater(() => appendLog("PROBLEM", line))
    ServerProcess.report = (program, words) =>
      Platform.runLater(() => appendLog("SERVER", Path.of(program).getFileName.toString + " ended:\n" + words))
    // Files made or removed by other programs meanwhile are seen on coming back.
    stage.focusedProperty().addListener((_, _, focused) =>
      if focused && project.nonEmpty then
        vcs.refresh()
        if search.getText.isEmpty then refreshFileTree()
    )
    themeWatcher.scheduleWithFixedDelay(
      () =>
        val dark = SystemTheme.isDark()
        if dark != systemDark && state.theme.get() == "System" then
          Platform.runLater(() =>
            systemDark = dark
            applyAppearance()
          )
      ,
      15,
      15,
      TimeUnit.SECONDS
    )
    diagnosticsWatcher.scheduleWithFixedDelay(() => memoryHistory.record(), 0, 2, TimeUnit.SECONDS)
    val fromStudio = PluginTry.default
    // Read once: a new version that is put in the place of this one while it runs has its own requests.
    lazy val program = Option(System.getProperty("jpackage.app-path")).map(Path.of(_))
      .flatMap(path => Try(PluginTry.Target(path, fromStudio.version(path))).toOption)
    diagnosticsWatcher.execute(() => program.foreach(own => Try(fromStudio.installedAt(own.program, own.version))))
    diagnosticsWatcher.scheduleWithFixedDelay(
      () =>
        Try(fromStudio.take(program = program)).foreach(_.foreach(request =>
          Platform.runLater(() =>
            plugins.tryOut(
              request.folder,
              outcome =>
                Threads.io(() => Problems.ignore("Plugin Studio is not told")(fromStudio.answer(request, outcome))),
              Some(request.id),
              () => fromStudio.withdrawn(request),
              request.updates,
              request.turn
            )
          )
        )),
      1,
      1,
      TimeUnit.SECONDS
    )

    configureEditor()
    configureTerminal()
    refreshMenu()
    // Errors in the listeners and buttons of a plugin arrive here.
    val fallback = Thread.currentThread().getUncaughtExceptionHandler
    Thread.currentThread().setUncaughtExceptionHandler((thread, error) =>
      modules.owner(error) match
        case Some(id) => modules.stumble(id, error)
        case None     => fallback.uncaughtException(thread, error)
    )
    careful = startGuard.failedBefore && installed.toOption.exists(_.exists(resting))
    startGuard.done()
    startPause.setOnFinished(_ => startGuard.done())
    updates.start()
    // The window was closed by force while this plugin held it.
    Option(Settings.hungPlugin(preferences)).foreach { id =>
      Settings.hungPlugin.remove(preferences)
      pluginStore.turn(id, false)
      appendLog("PLUGIN", id + " · switched off · it held the window until aivrelon was closed")
    }
    installed.foreach(showPlugins)
    search.textProperty().addListener((_, _, value) =>
      if value.isEmpty then
        treePause.stop()
        refreshFileTree(value)
      else treePause.playFromStart()
      refreshCommandResults()
    )
    fileTree.getStyleClass.add("file-tree")
    treeMenu
    fileTree.getSelectionModel.selectedItemProperty().addListener((_, _, item) =>
      if !selectingFile && item != null && !switching then
        val chosen = treeFiles.get(item).orElse(treePaths.get(item).flatMap(path =>
          project.flatMap(_.at(path) match
            case Right(file)  => Some(file)
            case Left(reason) =>
              setStatus(reason)
              None)
        ))
        chosen.filter(_ != currentFile).foreach(openFile)
    )
    refreshFileTree()
    refreshNavigation()
    refreshAiVisibility()
    applyAppearance()
    val available = files.filter(f => state.languageEnabled(f.language))
    // A folder given on the command line wins. Otherwise the last project comes back with its tabs.
    val fromArgs = startFolder
    val last = if fromArgs.isEmpty then session.load else None
    fromArgs.orElse(last.map(_.project)) match
      case Some(dir) =>
        restoring = last
        openProject(dir)
      case None =>
        available.headOption.foreach(openFile)
        if state.mode == PerformanceMode.Full then
          available.slice(1, 3).foreach(openFile)
          available.headOption.foreach(openFile)
    renderDebug()
    updateMetrics()
    Platform.runLater(() =>
      appendTerminal("aivrelon shell · type 'help' · JVM " + System.getProperty("java.version"))
      appendLog("INFO", "aivrelon initialized · native JavaFX · JDK 25")
      setStatus("Ready · " + currentFile.name)
      if project.isEmpty && fromArgs.isEmpty && last.isEmpty then showStartPage()
      InBackground { LocalHistory.usual.tidy(); ProjectIndex.tidy() }(_ => ())
      InBackground(Recording.start())(_ => ())
      watchdog.start()
      if Settings.setupAsked(preferences) == "no" then packs.show(first = true)
      // Once, for those who set aivrelon up before it came in packs: its Kotlin and Java code left the app.
      else if Settings.packs(preferences).isEmpty && Settings.packsOffered(preferences) != "yes" &&
        ContentPacks.all.exists(pack => !PackLoader.ready(pack))
      then
        Settings.packsOffered(preferences) = "yes"
        packs.show()
      Option(
        getParameters
      ).flatMap(_.getRaw.asScala.headOption).filter(_.toLowerCase.endsWith(".aivplugin")).map(Path.of(_))
        .filter(Files.isRegularFile(_)).foreach(plugins.offer)
      if careful && installedPlugins.exists(resting) then
        setStatus(
          "aivrelon did not finish its last start, so plugins with full access are resting. See Settings → Plugins."
        )
    )

  // The program ends: the pools of Threads end with it. Tests close only the window and keep them for the next one.
  override def stop(): Unit =
    shutdown()
    Threads.close()

  private[forge] def icon(key: String): SVGPath = Ui.icon(key)
  outlinePause.setOnFinished(_ => readOutline())
  lintPause.setOnFinished { _ =>
    lint()
    analyzeOpenFile()
  }
  private[forge] val hintLayer = Pane(hintLabel)
  private[forge] var lineHints = Settings.lineHints(preferences)
  completionPause.setOnFinished(_ =>
    if codeArea.getScene.getFocusOwner == codeArea && !completionList.showing then showCompletions(typed = true)
  )
  sidePause.setOnFinished(_ => side.foreach((view, _) => view.file.filter(_ == currentFile).foreach(view.show(_))))

  private lazy val watchdog = Watchdog(words =>
    Platform.runLater { () =>
      appendLog("WARN", words)
      project.foreach(open => FlightRecorder.record(open.root, "slow", words))
    }
  )
  private[forge] def shutdown(): Unit =
    watchdog.close()
    watchFolder(None)
    rememberSession()
    closeTraces()
    LocalHistory.usual.finish()
    themeWatcher.shutdownNow()
    iconWorker.shutdown()
    diagnosticsWatcher.shutdownNow()
    cancelAi()
    themeGeneration.foreach(_.cancel())
    themeGeneration = None
    activeBuild.foreach(_.cancel())
    activeBuild = None
    activeDownload.foreach(_.cancel())
    activeDownload = None
    jvm.cancel()
    activeVoice.foreach(_.cancel())
    activeVoice = None
    recording.foreach(_.stop())
    recording = None
    help.close()
    terminalView.close()
    tests.close()
    debugger.stop()
    linting.foreach(_.stop())
    checking.foreach(_.stop())
    scripts.close()
    modules.close()
    startGuard.done()
    runs.close()
    if debugTimeline != null then debugTimeline.stop()
    savePreferences()

  private[forge] def appendTerminal(text: String): Unit =
    val updated =
      (terminalOutput.getText + (if terminalOutput.getText.isEmpty then "" else "\n") +
        text).linesIterator.toSeq.takeRight(300).mkString("\n")
    terminalOutput.setText(updated)
    terminalOutput.positionCaret(updated.length)

  private[forge] def nativeHelper(): Path =
    val sourcePath = Try(Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)).toOption
    val candidates = Seq(
      sys.env.get("AIVRELON_HOME").map(Paths.get(_)),
      Some(Paths.get(System.getProperty("user.dir"))),
      sourcePath.map(path => if Files.isDirectory(path) then path else path.getParent)
    ).flatten.flatMap(base =>
      Seq(base.resolve("native/VoiceCapture"), base.resolve("../native/VoiceCapture").normalize())
    )
    candidates.find(path => Files.isExecutable(path)).orElse(candidates.headOption).getOrElse(Paths.get(
      "native/VoiceCapture"
    ))

  private[forge] def appendLog(level: String, message: String): Unit =
    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    // Every record ends with its line end, so the next one starts on a line of its own (aivrelon-137).
    val updated = (logsOutput.getText + s"$time  $level  $message\n").linesIterator.toSeq.takeRight(300).mkString(
      "",
      "\n",
      "\n"
    )
    logsOutput.setText(updated)

  private[forge] def setStatus(text: String): Unit = state.status.set(text)

  private[forge] def sectionHeader(title: String, subtitle: String): VBox =
    VBox(2, label(title, "section-title"), label(subtitle, "muted small wrap"))
  private[forge] def label(text: String, classes: String): Label = Ui.label(text, classes)
  private[forge] def button(text: String, classes: String, action: () => Unit): Button =
    Ui.button(text, classes)(action())
  private[forge] def spacerHBox(): HBox =
    val result = HBox()
    HBox.setHgrow(result, Priority.ALWAYS)
    result
  private[forge] def stringColumn(title: String, value: VariableRow => String): TableColumn[VariableRow, String] =
    val column = TableColumn[VariableRow, String](title)
    column.setCellValueFactory(data => ReadOnlyStringWrapper(value(data.getValue)))
    column
  private[forge] def squircle(glyph: String, shapeClass: String, glyphClass: String): StackPane =
    val shape = SVGPath()
    shape.setContent("M14 0 C4 0 0 4 0 14 L0 30 C0 40 4 44 14 44 L30 44 C40 44 44 40 44 30 L44 14 C44 4 40 0 30 0 Z")
    shape.getStyleClass.add(shapeClass)
    val text = label(glyph, glyphClass)
    val pane = StackPane(shape, text)
    pane.setPrefSize(44, 44)
    pane.setMaxSize(44, 44)
    pane
