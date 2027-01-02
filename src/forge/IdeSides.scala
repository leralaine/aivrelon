package forge
import javafx.application.Platform
import javafx.collections.FXCollections
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.*
import javafx.stage.DirectoryChooser
import java.nio.file.{Path, Paths}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.concurrent.duration.*

/** The bar at the top and the panels at the side. A part of the main window. */
private[forge] trait IdeSides:
  app: ForgeIde =>

  private[forge] def createTopBar(): Region =
    projectButton.setOnShowing(_ => projectMenu())
    projectButton.getStyleClass.add("project-switch")
    projectButton.setTooltip(Tooltip(if PlatformTools.mac then "Open a project · ⌘O" else "Open a project · Ctrl+O"))
    val logo = new javafx.scene.image.ImageView()
    logo.imageProperty().bind(appearance.icon)
    logo.setSmooth(true)
    logo.setFitWidth(36)
    logo.setFitHeight(36)
    val brand = HBox(4, logo, projectButton)
    brand.setAlignment(Pos.CENTER_LEFT)
    val performance = ComboBox[String](FXCollections.observableArrayList(PerformanceMode.values.map(_.title)*))
    performance.setValue(state.mode.title)
    performance.valueProperty().bindBidirectional(state.performance)
    performance.getStyleClass.add("mode-select")
    search.textProperty().addListener((_, _, _) => if sideMode != "project" then showSide("project"))
    search.setPromptText(if PlatformTools.mac then "Search files     ⌘ K" else "Search files     Ctrl K")
    search.getStyleClass.add("search-field")
    search.setOnAction(_ =>
      files.find(f =>
        state.languageEnabled(f.language) && f.name.toLowerCase.contains(search.getText.toLowerCase)
      ) match
        case Some(file) =>
          openFile(file)
          // The tree shows all again: once it kept the one file found and the others seemed gone (aivrelon-137).
          search.clear()
          codeArea.requestFocus()
        case None =>
          val symbol = matchingSymbols.headOption
          val command = active.find(search.getText).headOption
          if symbol.isEmpty && command.isEmpty then setStatus(s"Nothing found for \"${search.getText}\"")
          else
            symbol.map(openSymbol).getOrElse(command.foreach(runFound))
            search.clear()
    )
    search.setOnKeyPressed(e => if e.getCode == KeyCode.ESCAPE then search.clear())
    def tool(title: String, key: String, action: () => Unit): Button =
      val b = navButton(title, key, false, action)
      b.getStyleClass.add("tool")
      b
    pluginTools.setAlignment(Pos.CENTER)
    moduleTools.setAlignment(Pos.CENTER)
    moduleTools.managedProperty().bind(javafx.beans.binding.Bindings.isNotEmpty(moduleTools.getChildren))
    moduleStatus.setAlignment(Pos.CENTER)
    commandResults.getStyleClass.add("command-results")
    val actions = HBox(
      5,
      modeSwitch,
      performance,
      runs.target,
      tool("Run selected target", "run", () => runs.run(launcher.current())),
      tool("Debug", "debug", () => debuggers.start()),
      tool(
        "Toggle console",
        "terminal",
        () =>
          bottomTabs.setVisible(!bottomTabs.isVisible)
      ),
      pluginTools,
      moduleTools,
      tool("Settings", "settings", () => openConstructor())
    )
    actions.setAlignment(Pos.CENTER_RIGHT)
    val top: Region =
      if PlatformTools.mac then HeaderBar(brand, search, actions)
      else
        val bar = HBox(10, brand, spacerHBox(), search, spacerHBox(), actions)
        bar.setAlignment(Pos.CENTER_LEFT)
        bar
    top.getStyleClass.add("topbar")
    top

  private[forge] def createWorkspaceNavigation(): HBox =
    navRail.getStyleClass.add("nav-rail")
    navRail.setAlignment(Pos.TOP_CENTER)
    sideContent.getStyleClass.addAll("side-content", "glass-panel")
    // The gaps between the buttons give way first: at a height of 700 the last button was cut by the window's edge.
    // The gap is fitted at every layout of the rail: a pass of CSS (the focus moves, the theme changes the buttons)
    // came after the last change of the height, and the last button stayed under the status bar (aivrelon-140).
    def fitRail(height: Double): Unit =
      val shown = navRail.getChildren.asScala.filter(_.isManaged).toVector
      val needed = shown.map(_.prefHeight(-1)).sum + navRail.getPadding.getTop + navRail.getPadding.getBottom
      val gaps = (shown.size - 1).max(1)
      navRail.setSpacing(((height - needed) / gaps).max(2).min(9))
    // In a short window the rail scrolls instead of pushing the status bar out of it (aivrelon-137).
    val rail = new ScrollPane(navRail):
      override protected def layoutChildren(): Unit =
        // With no scroll bars the content is seen at the height of the rail without its insets.
        fitRail(getHeight - snappedTopInset - snappedBottomInset)
        super.layoutChildren()
    rail.getStyleClass.add("rail-scroll")
    rail.setFitToHeight(true)
    rail.setFitToWidth(true)
    rail.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    rail.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    rail.setMinHeight(0)
    rail.setFocusTraversable(false)
    val container = HBox(rail, sideContent, docks.projectGrip)
    container.getStyleClass.add("workspace-navigation")
    container

  private[forge] def refreshNavigation(): Unit =
    navRail.getChildren.clear()
    sideButtons.clear()
    navRail.getChildren.add(navButton("Search files", "search", false, () => search.requestFocus()))
    sideButton("Project", "project")
    if state.gitPanel.get() then sideButton("Source control", "vcs")
    if state.databaseEnabled.get() && state.mode != PerformanceMode.Notepad then
      sideButton("Database", "database")
    if state.dockerEnabled.get() && state.mode != PerformanceMode.Notepad then
      sideButton("Docker", "docker")
    if nodes.nonEmpty && state.mode != PerformanceMode.Notepad then
      sideButton("Node.js", "node")
    if dotnet.nonEmpty && state.mode != PerformanceMode.Notepad then
      sideButton(".NET", "dotnet")
    if state.buildPanel.get() && state.mode != PerformanceMode.Notepad then
      sideButton("Build", "build")
    if state.mode != PerformanceMode.Notepad then sideButton("Tasks", "tasks")
    if state.aiEnabled.get() && state.mode != PerformanceMode.Notepad then
      navRail.getChildren.add(navButton("AI assistant", "ai", rightPanel.isVisible, () => toggleAi()))
    navRail.getChildren.addAll(pluginButtons("sidebar", 5)*)
    scripts.panels.foreach { (plugin, dir, panel) =>
      val key = panelKey(plugin.id)
      val b = navButton(panel.title + "\n" + plugin.name, "more", false, () => showSide(key))
      b.setAccessibleText(panel.title)
      b.setGraphic(pluginMark(plugin.icon.map(dir.resolve), panel.title))
      sideButtons(key) = b
      navRail.getChildren.add(b)
    }
    modulePanels.foreach { case (key, (plugin, dir, title, _)) =>
      val b = navButton(title + "\n" + plugin.name, "more", false, () => showSide(key))
      b.setAccessibleText(title)
      b.setGraphic(pluginMark(plugin.icon.map(dir.resolve), title))
      sideButtons(key) = b
      navRail.getChildren.add(b)
    }
    val spacer = VBox()
    VBox.setVgrow(spacer, Priority.ALWAYS)
    navRail.getChildren.add(spacer)
    // The tools of a task open windows of their own and do not change the panel: they stand apart, under a line,
    // above Settings (aivrelon-137). The Tools menu has them too.
    if project.nonEmpty && state.mode != PerformanceMode.Notepad then
      val line = Separator()
      line.getStyleClass.add("rail-divider")
      navRail.getChildren.addAll(
        line,
        navButton("Agents and Battle", "agents", false, () => showBattle()),
        navButton("Flight Recorder", "flight", false, () => showFlight()),
        navButton("Live Backend Map", "map", false, () => showTraces()),
        navButton("Workflows", "workflow", false, () => showWorkflows())
      )
    navRail.getChildren.add(navButton("Settings", "settings", false, () => openConstructor()))
    nameButtons()
    if (sideMode == "database" && !state.databaseEnabled.get()) || (sideMode == "docker" && !state.dockerEnabled.get())
    then showSide("project")
    else if sideMode.startsWith(panelPrefix) && panelNode(sideMode).isEmpty then showSide("project")
    // Moving the panel out and back would take the cursor out of its fields.
    else if !sideMode.startsWith(panelPrefix) then showSide(sideMode)
    else sideButtons.get(sideMode).foreach(_.getStyleClass.add("selected"))

  /** The Tasks panel: what runs for the person now and what ended a moment ago, with a way to stop it. */
  private[forge] lazy val taskView: TaskView = TaskView(taskQueue)

  private[forge] val sideButtons = mutable.Map.empty[String, Button]
  private[forge] def sideButton(tooltip: String, key: String): Unit =
    val b = navButton(
      tooltip,
      key,
      false,
      () => {
        // Asking for a panel while only the editor is shown brings the side panel back.
        showSidePanel(true)
        showSide(key)
      }
    )
    sideButtons(key) = b
    navRail.getChildren.add(b)

  private[forge] def navButton(tooltip: String, glyph: String, selected: Boolean, action: () => Unit): Button =
    val result = button("", if selected then "nav-button selected" else "nav-button", action)
    result.setGraphic(icon(glyph))
    result.setTooltip(Tooltip(RailTools.tooltip(tooltip)))
    result.setAccessibleText(tooltip)
    result

  /** With the names on, every button of the rail shows its name next to its icon; the name is the accessible text,
    * which a plugin's button sets to its title. Off, the buttons are icons only, as before (aivrelon-169).
    */
  private def nameButtons(): Unit =
    val named = state.railNames.get()
    if named then { if !navRail.getStyleClass.contains("named") then navRail.getStyleClass.add("named") }
    else navRail.getStyleClass.remove("named")
    navRail.getChildren.asScala.foreach {
      case button: Button =>
        val name = Option(button.getAccessibleText).getOrElse("").linesIterator.nextOption().getOrElse("")
        button.setText(if named then name else "")
        // Icons differ in width; in a box of one width every name starts at the same place. The rail makes its
        // buttons anew at every refresh, so nothing has to take the box off again.
        if named && button.getGraphic != null && !button.getGraphic.isInstanceOf[StackPane] then
          val holder = StackPane(button.getGraphic)
          holder.setMinWidth(24)
          holder.setPrefWidth(24)
          button.setGraphic(holder)
        button.setContentDisplay(if named then ContentDisplay.LEFT else ContentDisplay.GRAPHIC_ONLY)
        button.setAlignment(if named then Pos.CENTER_LEFT else Pos.CENTER)
        button.setMnemonicParsing(false)
      case _ => ()
    }

  private[forge] def showSide(mode: String): Unit =
    sideMode = mode
    sideButtons.foreach((key, b) =>
      b.getStyleClass.remove("selected")
      if key == mode then b.getStyleClass.add("selected")
    )
    sideContent.getChildren.clear()
    mode match
      case "vcs" =>
        sideContent.getChildren.add(vcs.side)
        vcs.refresh()
      case "database"                         => sideContent.getChildren.add(databases.view())
      case "docker"                           => sideContent.getChildren.add(containers.view())
      case key if key.startsWith(panelPrefix) => panelNode(key).foreach(sideContent.getChildren.add(_))
      case "build"                            => sideContent.getChildren.add(buildView())
      case "tasks"                            => sideContent.getChildren.add(taskView.node)
      case "node"                             =>
        nodePanel.show(nodes)
        sideContent.getChildren.add(nodePanel.pane)
      case "dotnet" =>
        dotnetPanel.show(dotnet)
        sideContent.getChildren.add(dotnetPanel.pane)
      case _ => sideContent.getChildren.add(projectView())

  private[forge] def projectView(): VBox =
    val header = Ui.paneHeader(
      "Project",
      Ui.iconButton("Open folder", "folder")(chooseProject()),
      Ui.iconButton("Reload folder", "refresh")(project.foreach(p => openProject(p.root, true)))
    )
    outlineToggle.getStyleClass.setAll("button", "outline-toggle")
    outlineToggle.setMaxWidth(Double.MaxValue)
    outlineToggle.setOnAction(_ =>
      outline.setVisible(!outline.isVisible)
      outline.setManaged(outline.isVisible)
      outlineToggle.setText(if outline.isVisible then "⌄   Outline" else "›   Outline")
    )
    // A class can have many methods; they must not push the tree away.
    val outlineScroll = new ScrollPane(outline) {
      override protected def computeMinHeight(width: Double): Double = math.min(prefHeight(width), 90)
    }
    outlineScroll.setFitToWidth(true)
    outlineScroll.setMaxHeight(220)
    // The least height stops at the limit too: a minimum above the maximum wins, and the list covered the tree.
    outlineScroll.getStyleClass.add("outline-scroll")
    outlineScroll.visibleProperty.bind(outline.visibleProperty)
    outlineScroll.managedProperty.bind(outline.managedProperty)
    val box = VBox(header, commandResults, fileTree, outlineToggle, outlineScroll)
    VBox.setVgrow(fileTree, Priority.ALWAYS); fileTree.setMinHeight(120)
    fileTree.setCellFactory(_ =>
      FileTreeCell(item =>
        treeFiles.get(item).map(_.name).orElse(folderTree.paths.get(item).orElse(folderTree.folders.get(item))
          .map(path => project.fold(path)(open => scala.util.Try(open.root.relativize(path)).getOrElse(path)).toString))
      )
    )
    VBox.setVgrow(box, Priority.ALWAYS)
    box

  /** The folders that were open before the tree showed search results. */
  private[forge] var openBeforeFilter = Option.empty[Set[Path]]
  private[forge] val mostShown = 1000

  /** How many times the tree was made: a preset makes it once (aivrelon-137). */
  private[forge] var treeBuilds = 0
  private[forge] def refreshFileTree(filter: String = search.getText): Unit =
    treeBuilds += 1
    val open = openBeforeFilter.getOrElse(Option(fileTree.getRoot).fold(Set.empty[Path])(folderTree.openUnder))
    openBeforeFilter = Option.when(filter.nonEmpty)(open)
    treeFiles.clear()
    folderTree.clear()
    val rootItem = TreeItem(projectName, icon("folder"))
    rootItem.setExpanded(true)
    project match
      // Without a filter the tree is the folder on disk, everything in it.
      case Some(found) if filter.isEmpty => folderTree.fill(rootItem, found.root, open)
      case _                             =>
        val folders = mutable.Map("" -> rootItem)
        def add(name: String): TreeItem[String] =
          val pieces = if project.isEmpty then List("src", name) else name.split("/").toList
          var parent = rootItem
          var key = ""
          pieces.init.foreach { folder =>
            key += "/" + folder
            parent = folders.getOrElseUpdate(
              key, {
                val node = TreeItem(folder, icon("folder"))
                node.setExpanded(true)
                parent.getChildren.add(node)
                node
              }
            )
          }
          val leaf = TreeItem(pieces.last, FileIcons(pieces.last))
          parent.getChildren.add(leaf)
          leaf
        val wanted = filter.toLowerCase
        def matches(name: String) = name.toLowerCase.contains(wanted)
        val code = files.filter(file => matches(file.name))
        val others = project.fold(Vector.empty[String])(_.others.filter(matches))
        code.take(mostShown).foreach(file => treeFiles(add(file.name)) = file)
        project.foreach(found =>
          others.take(mostShown - code.size).foreach(name => treePaths(add(name)) = found.root.resolve(name))
        )
        // Thousands of rows would stop the window, and nobody reads them.
        val more = code.size + others.size - mostShown
        if more > 0 then rootItem.getChildren.add(TreeItem(s"... $more more, type more letters"))
        if project.nonEmpty && code.isEmpty && others.isEmpty then
          rootItem.getChildren.add(TreeItem(s"Nothing found for \"$filter\""))
    fileTree.setRoot(rootItem)
    selectCurrent()

  /** Typing quickly makes the tree once, after a short pause. */
  private[forge] lazy val treePause =
    val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(150))
    pause.setOnFinished(_ => refreshFileTree())
    pause

  /** Opening the folders above a file moves the selection for a moment. That must not open other files. */
  private[forge] var selectingFile = false
  private[forge] def selectCurrent(): Unit =
    selectingFile = true
    try
      // In the tree of the disk, the folders above the file are opened one by one, which reads them.
      if search.getText.isEmpty then
        for found <- project; path <- found.paths.get(currentFile) do
          var item = fileTree.getRoot
          var folder = found.root
          found.root.relativize(path).iterator.asScala.toVector.dropRight(1).foreach { part =>
            folder = folder.resolve(part)
            if item != null then
              item = item.getChildren.asScala.find(child => folderItems.get(child).contains(folder)).orNull
              if item != null then item.setExpanded(true)
          }
      val wanted = project.flatMap(_.paths.get(currentFile))
      treeFiles.collectFirst { case (leaf, file) if file == currentFile => leaf }
        .orElse(treePaths.collectFirst { case (leaf, path) if wanted.contains(path) => leaf }).foreach { leaf =>
          var parent = leaf.getParent
          while parent != null do
            parent.setExpanded(true)
            parent = parent.getParent
          fileTree.getSelectionModel.select(leaf)
        }
    finally selectingFile = false

  private[forge] lazy val databases: DatabasePanel = DatabasePanel(new DatabasePanel.Ide:
    def root = project.map(_.root)
    def names = project.fold(Vector.empty[String])(open => open.others)
    def memory = preferences.node("databases")
    def ui = app.ui
    def log(text: String) = appendLog("SQL", text))
  private[forge] lazy val containers: DockerPanel = DockerPanel(new DockerPanel.Ide:
    def root = project.map(_.root)
    def ui = app.ui
    def log(text: String) = appendLog("DOCKER", text))

  /** Tools chosen by hand in the Build panel, for the projects of this run. */
  private[forge] var chosenTools = Map.empty[java.nio.file.Path, BuildTool]
  private var settingTool = false

  /** A tool chosen by hand stays for its project; one set by aivrelon is not a choice. */
  private[forge] def watchChosenTool(): Unit =
    buildToolCombo.valueProperty.addListener((_, _, now) =>
      if !settingTool && now != null then project.foreach(open => chosenTools += open.root -> now)
    )

  /** The tool of the open project: chosen by hand, else from its files, else the one of the setup. */
  /** Puts a tool into the panel without taking it for a choice of the person. */
  private[forge] def showTool(tool: BuildTool): Unit =
    settingTool = true
    try buildToolCombo.setValue(tool)
    finally settingTool = false

  private[forge] def projectTool: BuildTool =
    project.flatMap(open => chosenTools.get(open.root).orElse(BuildService.of(open.root)))
      .orElse(state.tool.get()).getOrElse(BuildTool.Maven)

  private[forge] def showProjectTool(): Unit =
    showTool(projectTool)
    // The end of the path is the project's name: it stays in sight, the whole path is the tooltip.
    projectPathInput.end()
    projectPathInput.setTooltip(Tooltip(projectPathInput.getText))

  private[forge] def buildView(): VBox =
    buildToolCombo.setItems(FXCollections.observableArrayList(BuildTool.values*))
    if buildToolCombo.getValue == null then showProjectTool()
    buildTaskCombo.setItems(FXCollections.observableArrayList(BuildTask.values*))
    if buildTaskCombo.getValue == null then buildTaskCombo.setValue(BuildTask.Build)
    pythonFrameworkCombo.setItems(FXCollections.observableArrayList(PythonFramework.values*))
    if pythonFrameworkCombo.getValue == null then
      pythonFrameworkCombo.setValue(state.framework.get().getOrElse(PythonFramework.FastAPI))
    pythonFrameworkCombo.visibleProperty().bind(buildToolCombo.valueProperty().isEqualTo(BuildTool.Python))
    pythonFrameworkCombo.managedProperty().bind(pythonFrameworkCombo.visibleProperty())
    val browse = button(
      "Browse",
      "",
      () =>
        val chooser = DirectoryChooser()
        chooser.setTitle("Select project directory")
        val directory = chooser.showDialog(root.getScene.getWindow)
        if directory != null then projectPathInput.setText(directory.getAbsolutePath)
    )
    val pathRow = HBox(6, projectPathInput, browse)
    HBox.setHgrow(projectPathInput, Priority.ALWAYS)
    val run = button("Run task", "primary-button", () => runBuildTask())
    val stop = button(
      "Stop",
      "",
      () =>
        activeBuild.foreach(_.cancel())
        activeBuild = None
    )
    val actions = HBox(6, run, stop)
    val descriptor = label(
      "Runs the project's own tool. It needs its project file: pom.xml, build.gradle, pyproject.toml, Cargo.toml, " +
        "CMakeLists.txt, a .csproj or project.scala.\nFor Python, Run starts the chosen Django, Flask or FastAPI app.",
      "muted small wrap"
    )
    Seq(buildToolCombo, buildTaskCombo, pythonFrameworkCombo).foreach(_.setMaxWidth(Double.MaxValue))
    val framework = Ui.field("Framework", pythonFrameworkCombo)
    framework.visibleProperty().bind(pythonFrameworkCombo.visibleProperty())
    framework.managedProperty().bind(framework.visibleProperty())
    val body = VBox(
      Ui.field("Project directory", pathRow),
      Ui.field("Tool", buildToolCombo),
      Ui.field("Task", buildTaskCombo),
      framework,
      actions,
      descriptor
    )
    body.getStyleClass.add("side-view")
    val box = VBox(Ui.paneHeader("Build"), body)
    box

  private[forge] def runBuildTask(): Unit =
    if activeBuild.nonEmpty then
      setStatus("A build task is already running")
      return
    val tool = buildToolCombo.getValue
    val task = buildTaskCombo.getValue
    val project = Paths.get(projectPathInput.getText).toAbsolutePath.normalize()
    BuildService.locate(tool) match
      case None             => appendTerminal(tool.displayName + " CLI not found in PATH or standard user directories")
      case Some(executable) =>
        if tool == BuildTool.Python && task == BuildTask.Clean then
          appendTerminal("Clean is not supported for Python; use Build or Test")
        else if !BuildService.descriptorExists(tool, project) then
          appendTerminal(s"Missing ${tool.descriptor} (or supported alternative) in $project")
        else
          val command = if tool == BuildTool.Python && task == BuildTask.Run then
            pythonFrameworkCombo.getValue.runCommand(executable)
          else BuildService.command(tool, task, executable)
          showConsole("Output")
          recent.touch(project)
          appendTerminal(s"$tool $task in $project")
          try
            val execution = CliRunner.start(command, project, 600.seconds)
            taskQueue.track(s"$tool $task", "build", execution)
            activeBuild = Some(execution)
            val started = openRoot
            execution.result.whenComplete((result, error) =>
              Platform.runLater(() =>
                activeBuild = None
                if error != null then appendTerminal(error.getMessage)
                else
                  appendTerminal(result.combinedOutput + s"\n${tool.displayName} finished · exit ${result.exitCode}")
                  val name = s"${tool.displayName} $task"
                  buildEnded(name, result.exitCode, result.combinedOutput, "Output", from = Some(started))
              )
            )
          catch case error: Exception => appendTerminal(error.getMessage)
