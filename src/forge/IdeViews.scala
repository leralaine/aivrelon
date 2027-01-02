package forge
import javafx.collections.FXCollections
import javafx.geometry.Insets
import javafx.scene.{control => jfxc}
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.{Modality, Stage}
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Try
import scala.util.chaining.*

/** Lines and authors, search in files, history, split view, bookmarks, and how the window follows its settings. A part
  * of the main window.
  */
private[forge] trait IdeViews:
  app: ForgeIde =>

  /** Tools → Proposed Changes: what agents proposed, to accept or reject. */
  private[forge] def showProposals(): Unit = project match
    case None       => setStatus("Open a project first")
    case Some(open) =>
      val hooks = ChangeGroupsView.Hooks(
        unsaved = () => project.fold(Set.empty[String])(_.modified.map(_.name).toSet),
        changed = () => reloadProject(),
        confirm = words => ui.confirm("Accept without what it needs?", words, "Accept"),
        ask = (question, initial) => ui.prompt(question, "", "OK", initial),
        provider = () => Option.when(state.aiEnabled.get())(providerAction(state.provider.get())).flatten,
        files = () => project.fold(Vector.empty[String])(_.files.map(_.name))
      )
      ui.window("Proposed Changes", ProposalWindow.content(open.root, hooks), 820, 720).show()

  /** Tools → Flight Recorder: what happened, and separate copies of the project. */
  private[forge] def showFlight(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      ui.window(
        "Flight Recorder",
        FlightWindow.content(
          open.root,
          Option(System.getProperty("jpackage.app-version")).getOrElse("development build"),
          copy => openProject(copy),
          confirm = words => ui.confirm("Delete the copies?", words, "Delete", danger = true)
        ),
        860,
        640
      ).show()

  /** Tools → Agents and Battle: one task for several assistants, each answer tried in its own copy. */
  private[forge] def showBattle(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      ui.window(
        "Agents and Battle",
        BattleWindow.content(
          open.root,
          () => Project.scan(open.root),
          Option(currentFile.name).filter(name => open.files.exists(_.name == name)).getOrElse(""),
          contenders(),
          () => showProposals()
        ),
        860,
        720
      ).show()

  /** Kept while the program runs, so that closing the window of the map does not lose what arrived. */
  private[forge] lazy val traces: Traces.Store = Traces.Store()

  /** Tools → Live Backend Map: requests of a running program, with the way to the code the traces name. */
  private var traceWindow = Option.empty[(javafx.stage.Stage, () => Unit)]
  private[forge] def closeTraces(): Unit =
    traceWindow.foreach((window, close) => { close(); window.close() })
    traceWindow = None
  private[forge] def showTraces(): Unit = project match
    case None                                          => setStatus("Open a project folder first")
    case Some(_) if traceWindow.exists(_._1.isShowing) => traceWindow.foreach(_._1.toFront())
    case Some(_)                                       =>
      def jump(name: String, method: Option[String]): Boolean =
        val path = name.takeWhile(_ != '$').replace('.', '/')
        project.exists(open =>
          open.files.find(file =>
            LanguageSupport.of(file.language).running.traced &&
              ("/" + file.name.substring(0, file.name.lastIndexOf('.').max(0))).endsWith("/" + path)
          ).exists { file =>
            val line = method.flatMap(wanted =>
              Try(open.peek(file)).toOption.flatMap(_.linesIterator.zipWithIndex.collectFirst {
                case (text, index)
                    if text.matches(".*\\b" + java.util.regex.Pattern.quote(wanted) + "\\s*[\\(\\[].*") => index + 1
              })
            )
            bridge.openAt(open.root.resolve(file.name), Some(line.getOrElse(1)))
          }
        )
      val (content, close) = TraceWindow.content(jump, traces)
      val window = ui.window("Live Backend Map", content, 860, 640)
      // Not in front of the editor like a question: its double click opens the code there.
      window.initModality(javafx.stage.Modality.NONE)
      traceWindow = Some(window -> close)
      window.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, _ => close())
      window.show()

  /** Tools → Workflows: steps of checks with their order, the same as `--cli … workflow`. */
  private[forge] def showWorkflows(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      ui.window(
        "Workflows",
        WorkflowWindow.content(
          open.root,
          words => ui.confirm("Go on?", words, "Approve"),
          () => saveOpened(),
          question => ui.prompt(question, "Make the failing test pass", "Add"),
          () => Option.when(state.aiEnabled.get())(providerAction(state.provider.get())).flatten
        ),
        760,
        720
      ).show()

  /** Tools → Issue to Pull Request: a GitHub issue, or a local task from a message (`task`, as `/task` of the assistant
    * gives it), made into a change in stages, with approvals. One window for a project, so that two windows never
    * decide on one run; a task for a project whose window is open starts there.
    */
  private var pipelineWindows = Map.empty[Path, (Stage, javafx.scene.Node)]
  private[forge] def showPipeline(task: Option[String] = None): Unit = project match
    case None                                                                => setStatus("Open a project folder first")
    case Some(open) if pipelineWindows.get(open.root).exists(_._1.isShowing) =>
      val (window, view) = pipelineWindows(open.root)
      window.toFront()
      task.foreach(PipelineWindow.startTask(view, _))
    case Some(open) =>
      val view = PipelineWindow.content(
        open.root,
        PipelineWindow.hands(
          open.root,
          () => Option.when(state.aiEnabled.get())(providerAction(state.provider.get())).flatten,
          approvals = Some(recipeApprovals),
          queue = Some(taskQueue),
          reviewer = name => Option.when(state.aiEnabled.get())(providerAction(name)).flatten,
          named = () => choices.asScala.toVector
        ),
        question => ui.confirm(question.headline, question.words, question.action, danger = question.danger),
        copy => openProject(copy),
        url => getHostServices.showDocument(url),
        start = task
      )
      val window = ui.window("Issue to Pull Request", view, 900, 760)
      // Stages may take long: the editor stays usable beside the window.
      window.initModality(javafx.stage.Modality.NONE)
      pipelineWindows += open.root -> (window, view)
      window.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, _ => pipelineWindows -= open.root)
      window.show()

  /** Tools → Swarm (roadmap F10): one feature split between many agents, each in a working copy of its own. One engine
    * and one window for a project, so that two windows never drive one swarm. The AI screen places `SwarmView` with the
    * same engine.
    */
  private var swarmWindows = Map.empty[Path, Stage]
  private var swarmEngines = Map.empty[Path, SwarmEngine]
  private[forge] def swarmEngine(root: Path): SwarmEngine =
    swarmEngines.getOrElse(
      root, {
        val provider = () => Option.when(state.aiEnabled.get())(providerAction(state.provider.get())).flatten
        val made = SwarmEngine(
          root,
          _ => Some(SwarmAgents.Assistant(provider)),
          SwarmAgents.coordinator(provider),
          approvals = Some(recipeApprovals),
          queue = Some(taskQueue)
        )
        swarmEngines += root -> made
        made
      }
    )
  private[forge] def showSwarm(): Unit = project match
    case None                                                          => setStatus("Open a project folder first")
    case Some(open) if swarmWindows.get(open.root).exists(_.isShowing) => swarmWindows(open.root).toFront()
    case Some(open)                                                    =>
      val engine = swarmEngine(open.root)
      val view = SwarmView(
        engine,
        SwarmView.Hooks(confirm =
          (headline, words, action, danger) => ui.confirm(headline, words, action, danger = danger)
        )
      )
      view.show(engine.store.boards.headOption)
      val window = ui.window("Swarm", view.node, 1000, 720)
      window.initModality(javafx.stage.Modality.NONE)
      swarmWindows += open.root -> window
      window.addEventHandler(
        javafx.stage.WindowEvent.WINDOW_HIDDEN,
        _ =>
          view.close()
          swarmWindows -= open.root
      )
      window.show()

  /** The recipe files the person approved (aivrelon-178): a command in a file runs only after that. */
  private[forge] lazy val recipeApprovals = Recipes.Approvals(preferences.node("recipes"))

  /** Tools → Project Recipes: the project's own commands for start, check, check everything, format and build. */
  private[forge] def showRecipes(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      val window = ui.window(
        "Project Recipes",
        RecipesWindow.content(
          open.root,
          recipeApprovals,
          question => ui.confirm(question.headline, question.words, question.action, danger = question.danger),
          showLog,
          Some(taskQueue)
        ),
        820,
        620
      )
      window.initModality(javafx.stage.Modality.NONE)
      window.show()

  /** The whole log of a recipe run, in a window of its own: the last two megabytes of it. */
  private[forge] def showLog(log: Path): Unit =
    val text = TextArea()
    text.setEditable(false)
    text.getStyleClass.add("code-output")
    text.setAccessibleText("Log")
    InBackground(Recipes.tail(log, Int.MaxValue).takeRight(2 * 1024 * 1024))(done =>
      text.setText(done.getOrElse("The log cannot be read: " + log))
    )
    val box = VBox(8, Ui.label(log.toString, "muted wrap"), text)
    VBox.setVgrow(text, Priority.ALWAYS)
    box.setPadding(Insets(12))
    ui.window("Log", box, 900, 640).tap(_.initModality(Modality.NONE)).show()

  /** The check recipe for Run Its Tests of the Passport; without a sandbox it asks first, as Project Recipes does. */
  private def passportRecipe(root: Path): Option[Vector[String] => Either[String, Vector[TestResult]]] =
    Recipes.passportTests(root, recipeApprovals).map { run =>
      val found = RunScope.current
      if found.available || ui.confirm(
          "Run without a sandbox?",
          RunScope.describe(Recipes.pipelineScope(root), found).mkString("\n") +
            "\n\nThe check recipe can write outside the project and reach the network. You may go on without a sandbox.",
          "Run without a sandbox",
          danger = true
        )
      then run
      else (_: Vector[String]) => Left("Not run: there is no sandbox here and you chose not to run without one")
    }

  /** Build → Build and Restart aivrelon (aivrelon-178): the build recipe of this checkout, then the new build. This
    * window stays until the new one has shown its own, and stays for good when the build or the start fails.
    */
  private[forge] def buildAndRestart(): Unit = project match
    case None                                           => setStatus("Open a project folder first")
    case Some(open) if !SelfBuild.isAivrelon(open.root) =>
      setStatus("Build and Restart is there only for a checkout of aivrelon")
    case Some(open) =>
      Recipes.read(open.root).map(_.flatMap(book => book.get(Recipes.Step.Build).map(book -> _))) match
        case Left(problem) => setStatus("The recipes cannot be read: " + problem)
        case Right(None)   =>
          setStatus(s"This checkout has no build recipe in ${Recipes.file}")
          showRecipes()
        case Right(Some((_, recipe))) if !recipeApprovals.approved(open.root, recipe) =>
          setStatus("Approve the build recipe of this checkout first")
          showRecipes()
        case Right(Some((_, recipe))) =>
          val found = RunScope.current
          val sandboxWords =
            if found.available then ""
            else
              s"\n\nThere is no sandbox here (${found match { case RunScope.Sandbox.Missing(why) => why; case _ => "" }}):" +
                " the build runs with your rights."
          if ui.confirm(
              "Build and restart aivrelon?",
              SelfBuild.question(open.root, recipe) + sandboxWords,
              "Build and restart",
              danger = true
            ) && saveOpened()
          then
            setStatus("Building aivrelon: the Tasks panel shows it and can stop it")
            InBackground(SelfBuild.run(
              open.root,
              recipe,
              found,
              Some(taskQueue),
              said = words => Threads.ui(setStatus("Build and restart " + words))
            )) {
              case scala.util.Success(Right(started)) =>
                appendLog("BUILD", "The new build runs: " + started)
                // The new window is shown; this one ends, after asking about unsaved changes as a close does.
                if confirmChanges(project.toVector.flatMap(_.modified)) then javafx.application.Platform.exit()
                else setStatus("The new build runs; this window stays because you kept its changes")
              case scala.util.Success(Left(problem)) =>
                appendLog("BUILD", problem)
                showConsole("Output")
                setStatus("The build or the start failed, so this aivrelon stays: " + problem.linesIterator.next())
              case scala.util.Failure(problem) => setStatus(InBackground.message(problem))
            }

  private[forge] var startPage = Option.empty[javafx.scene.Node]

  /** View → Start Page, and what is seen after a project is closed. */
  private[forge] def showStartPage(): Unit =
    hideStartPage()
    val page = StartPage.content(StartPage.Actions(
      () => chooseProject(),
      () => createProject(),
      () => vcs.cloneDialog(),
      () => recent.entries.filter(java.nio.file.Files.isDirectory(_)),
      folder => openProject(folder),
      () => hideStartPage(),
      () => state.aiEnabled.get() && state.mode != PerformanceMode.Notepad
    ))
    startPage = Some(page)
    editorArea.getChildren.add(page)
    ()
  private[forge] def hideStartPage(): Unit =
    startPage.foreach(editorArea.getChildren.remove(_))
    startPage = None

  /** Tools → Feature Passport: criteria, their code and tests, and what is proved. */
  private[forge] def showPassport(): Unit = project match
    case None       => setStatus("Open a project first")
    case Some(open) =>
      def show(file: String, line: Int): Unit =
        if !bridge.openAt(open.root.resolve(file), Some(line)) then
          setStatus("The file is not open to the editor: " + file)
      ui.window(
        "Feature Passport",
        PassportWindow.content(
          () => Project.scan(open.root),
          show,
          setStatus,
          () => saveOpened(),
          () => passportRecipe(open.root)
        ),
        860,
        640
      ).show()

  private[forge] def goToLine(): Unit = inEditor(findBar.open(findBar.Mode.Line))

  /** Goes to a line, from 1; past the end it says so instead of stopping at the last line in silence. */
  private[forge] def showLine(line: Int): Unit =
    val count = codeArea.getParagraphs.size()
    val row = (line - 1).max(0).min(count - 1)
    imports.reveal(row)
    codeArea.moveTo(row, 0)
    codeArea.requestFollowCaret()
    codeArea.requestFocus()
    if line > count then setStatus(s"Line $line does not exist, went to $count")
    else if line < 1 then setStatus(s"Line $line does not exist, went to 1")
  private[forge] var annotating = false
  private[forge] var authors = (Option.empty[SourceFile], Vector.empty[BlameLine])
  private[forge] val annotatePause = javafx.animation.PauseTransition(javafx.util.Duration.millis(500))

  private[forge] def drawGutter(): Unit =
    val (file, lines) = authors
    coverageDrawn = coverageHere
    val counted = coverageDrawn
    codeArea.setParagraphGraphicFactory { index =>
      val plain = imports.graphic(index)
      val number = counted.fold(plain) { found =>
        val strip = Region()
        strip.getStyleClass.add("coverage")
        found.mark(index + 1).foreach(strip.getStyleClass.add(_))
        HBox(plain, strip)
      }
      if !annotating || !file.contains(currentFile) then number
      else
        val line = lines.lift(index)
        val who = Label(line.fold("")(_.short))
        who.getStyleClass.add("blame")
        line.filter(_.committed).foreach(found =>
          who.setTooltip(Tooltip(found.commit.take(8) + "  " + found.author + "\n" + found.title))
        )
        HBox(who, number)
    }

  /** Git → Annotate Lines: the date and author of every line beside its number. */
  private[forge] def toggleAnnotations(): Unit =
    annotating = !annotating
    if annotating then annotate()
    else
      authors = (None, Vector.empty)
      drawGutter()

  private[forge] def annotate(): Unit = if annotating then
    val opened = currentFile
    project.flatMap(_.paths.get(opened)) match
      case None       => setStatus("Open a project folder first")
      case Some(path) =>
        val text = editorText
        InBackground(Blame.of(path, text, trust.trusted)) {
          case scala.util.Success(lines) =>
            if annotating && currentFile == opened && editorText == text then
              authors = (Some(opened), lines)
              drawGutter()
          case scala.util.Failure(error) =>
            if currentFile == opened then setStatus("No authors of lines: " + InBackground.message(error))
        }

  private[forge] var finder = Option.empty[(Project, Stage)]
  private[forge] lazy val findWindow: FindWindow = FindWindow(new FindWindow.Ide:
    def current(open: Project): Boolean = project.contains(open)
    def files: Vector[SourceFile] = app.files
    def front: SourceFile = currentFile
    def open(file: SourceFile, line: Int): Unit =
      openFile(file)
      showLine(line)
    def edit(text: String): Unit = imports.edit(text)
    def changed(file: Path): Unit = help.closed(file)
    def written(): Unit =
      markTabs()
      vcs.refresh()
    def status(text: String): Unit = setStatus(text)
    def ui: Ui = app.ui)

  /** Edit → Find in Files: every line of the project with the text, and Replace All. */
  private[forge] def findInFiles(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      val selected = oneLineSelection
      finder.filter(_._1 eq open) match
        case Some((_, window)) if window.isShowing => window.toFront()
        case _                                     => finder = Some(open -> findWindow(open, selected))

  /** File → Local History: what the file in front had before its saves. */
  private[forge] def showHistory(): Unit = project.flatMap(open => open.paths.get(currentFile).map(open -> _)) match
    case None               => setStatus("Open a file of a project first")
    case Some((open, path)) =>
      LocalHistory.usual.finish()
      val (file, versions) = (currentFile, LocalHistory.usual.versions(path))
      if versions.isEmpty then setStatus("No earlier versions yet. Every save keeps one")
      else
        val format =
          java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.systemDefault())
        val list = ListView[Version](FXCollections.observableArrayList(versions*))
        list.setPrefWidth(190)
        list.setMinWidth(190)
        list.setCellFactory(_ =>
          new ListCell[Version]:
            override def updateItem(version: Version, empty: Boolean): Unit =
              super.updateItem(version, empty)
              setText(if empty || version == null then null
              else format.format(java.time.Instant.ofEpochMilli(version.time)))
        )
        val view = DiffView()
        def text(): Option[String] =
          Option(list.getSelectionModel.getSelectedItem).flatMap(version => Try(version.text).toOption)
            .map(_.stripPrefix("\ufeff").replace("\r\n", "\n"))
        list.getSelectionModel.selectedItemProperty().addListener((_, _, _) =>
          text().foreach { old =>
            val changes = LocalHistory.diff(old, if openedFiles.contains(file) then file.code else textOf(file))
            view.show(if changes.isEmpty then "The same as now" else changes)
          }
        )
        val note = Label("Green lines appeared after this version, red ones were removed.")
        note.getStyleClass.add("soft")
        val restore = Button("Restore This Version")
        val row = HBox(10, list, view.pane)
        HBox.setHgrow(view.pane, Priority.ALWAYS)
        val box = VBox(8, note, row, restore)
        box.setPadding(Insets(14))
        VBox.setVgrow(row, Priority.ALWAYS)
        val window = ui.window("History of " + shortName(file), box, 820, 540)
        restore.setOnAction(_ =>
          text().filter(_ => project.contains(open) && open.paths.contains(file)).foreach { old =>
            openFile(file)
            if currentFile == file then
              imports.edit(old)
              window.close()
              setStatus("Restored in the editor. Undo takes it back, Save writes it")
          }
        )
        list.getSelectionModel.select(0)
        window.show()

  private[forge] var answer = Option.empty[(Stage, TextArea)]
  private[forge] var sent = 0

  /** Run → Send HTTP Request: the request of a `.http` file around the cursor, and what the server answered. */
  private[forge] def sendHttpRequest(): Unit =
    if !HttpRequests.isFile(currentFile.name) then setStatus("Open a .http file and put the cursor on a request")
    else
      HttpRequests.at(editorText, codeArea.getCurrentParagraph) match
        case Left(problem)  => setStatus(problem)
        case Right(request) =>
          val (window, view) = answer.filter(_._1.isShowing).getOrElse {
            val view = TextArea()
            view.setEditable(false)
            view.setStyle("-fx-font-family: Menlo, Consolas, monospace;")
            val box = VBox(view)
            VBox.setVgrow(view, Priority.ALWAYS)
            box.setPadding(Insets(14))
            val window = ui.window("HTTP response", box, 720, 540)
            window.initModality(Modality.NONE)
            answer = Some(window -> view)
            window -> view
          }
          sent += 1
          val mine = sent
          view.setText(s"${request.method} ${request.url}\n\nSending...")
          window.show()
          window.toFront()
          InBackground(HttpRequests.send(request)) { result =>
            if mine == sent then
              view.setText(result match
                case scala.util.Success(text)  => text
                case scala.util.Failure(error) => s"${request.method} ${request.url}\n\nNot sent: " +
                    InBackground.message(error))
          }

  private[forge] var side = Option.empty[(SideEditor, javafx.scene.control.SplitPane)]
  private[forge] val sidePause = javafx.animation.PauseTransition(javafx.util.Duration.millis(250))

  /** View → Split Editor: the file in front also stands beside the editor, then another tab may be chosen on either
    * side.
    */
  private[forge] def toggleSplit(): Unit = if side.nonEmpty then closeSide()
  else
    val shell = editorArea.getChildren.get(0).asInstanceOf[Region]
    val view = SideEditor(takeSide, () => closeSide())
    val split = javafx.scene.control.SplitPane()
    editorArea.getChildren.set(0, split)
    split.getItems.addAll(shell, view.pane)
    split.setDividerPositions(0.5)
    view.show(currentFile, Some(codeArea.firstVisibleParToAllParIndex()))
    side = Some(view -> split)

  private[forge] def closeSide(): Unit = side.foreach { (view, split) =>
    val shell = split.getItems.asScala.find(_ ne view.pane).get
    split.getItems.clear()
    editorArea.getChildren.set(0, shell)
    side = None
    codeArea.requestFocus()
  }

  /** A click in the other file: the editor goes to that side and the file it had stays where the editor was. */
  private[forge] def takeSide(file: SourceFile, at: Int): Unit = side.foreach { (view, split) =>
    val (left, top) = (currentFile, codeArea.firstVisibleParToAllParIndex())
    openFile(file)
    if currentFile == file then
      val parts = split.getItems.asScala.toVector
      val divider = split.getDividerPositions.head
      split.getItems.clear()
      split.getItems.addAll(parts.reverse*)
      split.setDividerPositions(divider)
      view.show(left, Some(top))
      codeArea.moveTo(at.min(codeArea.getLength))
      codeArea.requestFollowCaret()
      codeArea.requestFocus()
  }

  private[forge] lazy val cursors = MultiCaret(
    codeArea,
    () => project.flatMap(_.paths.get(currentFile)).flatMap(EditorConfig.of(_).indent).getOrElse("\t"),
    setStatus
  )

  private[forge] def openRecent(): Unit =
    val names = places.recent(currentFile.name).filter(name => files.exists(_.name == name))
    if names.isEmpty then setStatus("No other file was open yet")
    else
      imports.choose("Recent files", names, now = true)(index => files.find(_.name == names(index)).foreach(openFile))
  private[forge] def toggleBookmark(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      val mark = Bookmark(currentFile.name, codeArea.getCurrentParagraph + 1)
      setStatus((if places.toggle(open.root, mark) then "Bookmark set on line " else "Bookmark removed from line ") +
        mark.line)
  private[forge] def showBookmarks(): Unit = project match
    case None       => setStatus("Open a project folder first")
    case Some(open) =>
      val marks = places.bookmarks(open.root).filter(mark => files.exists(_.name == mark.file))
      if marks.isEmpty then setStatus("No bookmarks yet. Navigate → Toggle Bookmark marks a line")
      else
        imports.choose("Bookmarks", marks.map(mark => mark.file + ":" + mark.line), now = true) { index =>
          files.find(_.name == marks(index).file).foreach { file =>
            openFile(file)
            showLine(marks(index).line)
          }
        }
  private[forge] def nextProblem(): Unit =
    val lines = diagnostics.map(_.line).sorted
    lines.find(_ > codeArea.getCurrentParagraph + 1).orElse(lines.headOption) match
      case Some(line) =>
        showLine(line)
        diagnostics.find(_.line == line).foreach(problem => setStatus(problem.message))
      case None => setStatus("No problems found")
  private[forge] def resizeText(by: Int): Unit =
    state.fontSize.set((state.fontSize.get().toInt + by).max(12).min(16).toString)
  private[forge] def showConsole(title: String): Unit =
    bottomTabs.setVisible(true)
    consoleTabs.find(_.getText == title).foreach { tab =>
      // A tab that the setup leaves out comes when it is needed and stays until the next start.
      if !bottomTabs.getTabs.contains(tab) then
        calledTabs += title
        refreshTabs()
      bottomTabs.getSelectionModel.select(tab)
    }
  private[forge] def buildWith(task: BuildTask): Unit = project match
    case None                       => setStatus("Open a project folder first")
    case Some(_) if dotnet.nonEmpty =>
      showSide("dotnet")
      task match
        case BuildTask.Build => buildDotnet(None)
        case BuildTask.Test  => testDotnet(None, None)
        case BuildTask.Run   => launcher.dotnet()
        case _               => dotnet.foreach(all =>
            runs.runTool(
              "dotnet " + task.productPrefix.toLowerCase,
              all.root,
              Vector(Vector("dotnet", if task == BuildTask.Clean then "clean" else "restore") ++
                all.whole.map(_.toString))
            )(_ => ())
          )
    case Some(open) =>
      showSide("build")
      BuildService.of(open.root) match
        case None       => setStatus("No Maven, Gradle, CMake, Cargo, Python or .NET project file in this folder")
        case Some(tool) =>
          showTool(tool)
          buildTaskCombo.setValue(task)
          runBuildTask()

  private[forge] def showShortcuts(): Unit =
    val content = VBox(6)
    menus.foreach { (title, entries) =>
      val rows = AppMenu.shortcuts(entries)
      if rows.nonEmpty then
        content.getChildren.add(label(title, "section-title"))
        rows.foreach((name, keys) =>
          content.getChildren.add(Ui.row(label(name, ""), Ui.space(), label(AppMenu.shown(keys), "muted")))
        )
    }
    val scroll = ScrollPane(content)
    content.setPadding(Insets(0, 14, 0, 0))
    scroll.setFitToWidth(true)
    scroll.setPrefHeight(440)
    ui.dialog("Help", "Keyboard shortcuts", scroll, 420, null, ButtonType.CLOSE).show()
  private[forge] def showAbout(): Unit =
    val version = Option(System.getProperty("jpackage.app-version")).fold("development build")("version " + _)
    val picture = javafx.scene.image.ImageView()
    picture.imageProperty().bind(appearance.icon)
    picture.setFitWidth(72)
    picture.setFitHeight(72)
    ui.dialog(
      "About",
      "aivrelon",
      Ui.row(picture, VBox(4, label(version, ""), label("Java " + System.getProperty("java.version"), "muted small"))),
      360,
      null,
      ButtonType.CLOSE
    ).show()

  private[forge] def applyAppearance(): Unit =
    val full = state.mode == PerformanceMode.Full
    val footer = root.getBottom.asInstanceOf[VBox]
    if full && !footer.getChildren.contains(docks.console) then
      workspace.setBottom(null)
      footer.getChildren.add(0, docks.console)
    else if !full && workspace.getBottom == null then
      footer.getChildren.remove(docks.console)
      workspace.setBottom(docks.console)
    diagnosticSummary.setManaged(full)
    diagnosticSummary.setVisible(full)
    related.setManaged(full)
    related.setVisible(related.isManaged)
    generation += 1
    appearance.apply()
    updateMetrics()
    refreshAiVisibility()
    refreshNavigation()
    if codeArea != null then
      scheduleHighlight()
      scheduleDiagnostics()

  private[forge] def updateMetrics(): Unit =
    metricsLabel.setText(
      s"RUNTIME\nJDK ${System.getProperty("java.version")} · Scala 3 · JavaFX\n\n${memoryHistory.summary}\n\nPROFILE\n${state.mode.title}\n${state.mode.subtitle}\n\nMODULES\nLanguages: ${state.languages.count(_._2.get())}/${Language.values.length}\nDatabase: ${state.databaseEnabled.get()}\nDocker: ${state.dockerEnabled.get()}\nAI: ${state.aiEnabled.get()}\n\nEDITOR\nSyntax highlighting: ${state.mode !=
          PerformanceMode.Notepad}\nDiagnostics: ${state.mode != PerformanceMode.Notepad}\nPrediction: ${state.mode !=
          PerformanceMode.Notepad}"
    )

  /** Reads the settings that are kept, then follows them: every change of one redraws what shows it. */
  private[forge] def loadPreferences(): Unit =
    appearance.custom = state.load(preferences)
    state.languages.values.foreach(_.addListener((_, _, _) =>
      if !state.settingUp then { refreshFileTree(); updateRelated() }
    ))
    Seq(
      state.gitPanel,
      state.buildPanel
    ).foreach(_.addListener((_, _, _) => if !state.settingUp then refreshNavigation()))
    state.tabs.addListener((_, _, _) =>
      calledTabs = Set.empty
      refreshTabs()
    )
    state.consoleAtStart.addListener((_, _, now) => bottomTabs.setVisible(now))
    // Kept at once, not only when the window closes: a look chosen and then lost to a crash is chosen twice.
    state.railNames.addListener((_, _, now) =>
      Settings.railNames(preferences) = now.booleanValue
      preferences.flush()
      refreshNavigation()
    )
    // The setup's tool counts only where the project does not tell its own.
    state.tool.addListener((_, _, _) => showProjectTool())
    watchChosenTool()
    state.framework.addListener((_, _, now) => now.foreach(pythonFrameworkCombo.setValue))
    def panelsChanged(): Unit =
      refreshNavigation()
      refreshAiVisibility()
      updateMetrics()
    Seq(state.databaseEnabled, state.dockerEnabled, state.aiEnabled).foreach(_.addListener((_, _, _) =>
      if !state.settingUp then panelsChanged()
    ))
    state.afterSetup = () =>
      refreshFileTree()
      updateRelated()
      panelsChanged()
    state.performance.addListener((_, _, _) =>
      syncScripts()
      applyAppearance()
    )
    state.theme.addListener((_, _, _) => applyAppearance())
    CliLocator.chosen = chosenAi
    state.keymap.addListener((_, _, _) => showPlugins(installedPlugins))
    appearance.listen()
    state.fontSize.addListener((_, _, size) => terminalView.resizeText(size.toDouble - 1))

  private[forge] def savePreferences(): Unit = state.save(preferences, appearance.custom)
