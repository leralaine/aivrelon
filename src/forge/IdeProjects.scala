package forge
import javafx.animation.Timeline
import javafx.application.Platform
import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.input.KeyCombination
import javafx.scene.layout.*
import javafx.stage.{DirectoryChooser, Stage}
import javafx.util.Duration
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.CompletableFuture
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Saving, opening and switching projects, and what a project brings: Node.js, .NET, tests. A part of the main window.
  */
private[forge] trait IdeProjects:
  app: ForgeIde =>

  /** What the person asked to happen to a file they save themselves. */
  private[forge] def actOnSave(file: SourceFile): Unit =
    val kind = file.language.title
    def put(text: String): Unit = if text != file.code then
      if file == currentFile then imports.edit(text) else file.code = text
    if onSave("imports")(kind) then put(Imports.removeUnused(file.language, file.code))
    if onSave("format")(kind) then
      val formatted =
        if file.language == Language.Kotlin then Reformat.kotlin(file.code) else Reformat.layout(file.code)
      formatted.foreach(put)

  private[forge] def saveFile(file: SourceFile, asked: Boolean = false): Boolean =
    try
      project.foreach { open =>
        if asked && !plain then actOnSave(file)
        if open.dirty(file) then
          val tidy = open.paths.get(file).fold(file.code)(EditorConfig.of(_).tidy(file.code))
          if tidy != file.code then
            if file == currentFile then imports.edit(tidy) else file.code = tidy
        open.save(file)
      }
      markTabs()
      if project.nonEmpty then vcs.refresh()
      setStatus("Saved " + file.name)
      if file == currentFile then pluginEvent("saved")
      true
    catch
      case error: Exception =>
        ui.error("Cannot save " + shortName(file), Problems.text(error))
        false

  private[forge] def markTabs(): Unit =
    editorTabs.getTabs.asScala.foreach { tab =>
      val f = tab.getUserData.asInstanceOf[SourceFile]
      tab.setText(shortName(f) + (if project.exists(_.dirty(f)) then " •" else ""))
    }

  /** What the person chose not to save, until the folder is read again. */
  private[forge] var discarded = Map.empty[String, String]

  private[forge] def confirmChanges(dirty: Vector[SourceFile]): Boolean =
    if dirty.isEmpty then true
    else
      val save = ButtonType("Save", ButtonBar.ButtonData.OK_DONE)
      val discard = ButtonType("Don't save", ButtonBar.ButtonData.OTHER)
      val choice = ui.choose(
        "Save changes before continuing?",
        dirty.map(_.name).mkString("\n"),
        Vector(ButtonType.CANCEL, discard, save)
      )
      if choice == discard then discarded ++= dirty.map(file => file.name -> file.code)
      choice == discard || (choice == save && dirty.forall(saveFile(_)))

  private[forge] def openProject(dir: Path, reload: Boolean = false): Unit =
    if !reload && project.exists(_.root == dir) then
      showSide("project")
      return
    // Another project is open: the user decides whether it is replaced here or opened in a new window.
    if !reload && project.exists(_.root != dir) then
      val here = ButtonType("This window", ButtonBar.ButtonData.OK_DONE)
      val newWindow = ButtonType("New window", ButtonBar.ButtonData.OTHER)
      val name = Option(dir.getFileName).fold(dir.toString)(_.toString)
      val choice = ui.choose(
        "Open " + name + "?",
        "Open it in this window, or in a new window? " + projectName + " stays open where it is.",
        Vector(ButtonType.CANCEL, newWindow, here)
      )
      if choice == newWindow then
        openInNewWindow(dir)
        return
      if choice != here then return
    projectButton.setDisable(true)
    setStatus("Opening " + dir)
    CompletableFuture.supplyAsync(() => Project.scan(dir)).whenComplete((loaded, error) =>
      Platform.runLater(() =>
        projectButton.setDisable(false)
        if error != null then
          restoring = None
          setStatus("Unable to open " + dir)
          ui.error(
            "Cannot open this folder",
            dir.toString + "\nCheck folder access or remove the missing entry from Recent projects."
          )
        else
          // Set before the switch, so that nothing is written over the memory of this project meanwhile.
          if restoring.forall(_.project != loaded.root) then restoring = session.of(loaded.root)
          switchProject(Some(loaded))
          restoreSession(loaded)
      )
    )

  /** Starts one more window of this program on the folder. The current window is not touched. */
  private[forge] def openInNewWindow(dir: Path): Unit =
    // The packaged app is started by its launcher. A run from the sources repeats the same java command with the folder added:
    // the JVM options, the class path and the main class of this run are all that is needed.
    val command: Option[Seq[String]] =
      Option(System.getProperty("jpackage.app-path")).map(app => Seq(app, dir.toString))
        .orElse {
          val javaExe = Paths.get(
            System.getProperty("java.home"),
            "bin",
            if PlatformTools.windows then "java.exe" else "java"
          ).toString
          for
            main <- NewWindow.mainClassOf(System.getProperty("sun.java.command", ""))
            classpath <- Option(System.getProperty("java.class.path")).filter(_.nonEmpty)
          yield NewWindow.command(
            javaExe,
            java.lang.management.ManagementFactory.getRuntimeMXBean.getInputArguments.asScala.toSeq,
            classpath,
            main,
            dir.toString
          )
        }
    command match
      case None => ui.error(
          "Cannot open a new window",
          "This copy of aivrelon cannot start another window. Open the folder in this window instead."
        )
      case Some(args) =>
        Try(Processes.builder(
          args*
        ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()) match
          case scala.util.Success(_)     => setStatus("Opened " + dir + " in a new window")
          case scala.util.Failure(error) => ui.error("Cannot open a new window", InBackground.message(error))

  /** Opens the tabs that were open at the last start, in their order, with the one in front last. */
  private[forge] def restoreSession(loaded: Project): Unit =
    restoring.foreach { saved =>
      restoring = None
      if saved.project == loaded.root then
        saved.files.foreach(name => loaded.at(loaded.root.resolve(name)).foreach(openFile))
        saved.current.foreach(name => loaded.at(loaded.root.resolve(name)).foreach(openFile))
    }
    rememberSession()

  /** Writes what is open now, so the next start shows it again. Nothing is written while the last session is still
    * being restored.
    */
  private[forge] def rememberSession(): Unit =
    if restoring.isEmpty then
      val tabs = editorTabs.getTabs.asScala.toVector.flatMap(tab =>
        Option(tab.getUserData).collect { case file: SourceFile => file }
      )
      val current = Option(currentFile).filter(openedFiles.contains)
      session.save(project.map(_.root), tabs.map(_.name), current.map(_.name))

  private[forge] lazy val bridge: IdeBridge = new IdeBridge:
    def status(text: String): Unit = setStatus(text)
    def browse(url: String): Unit = getHostServices.showDocument(url)
    def chooseFolder(title: String): Option[Path] =
      val chooser = DirectoryChooser()
      chooser.setTitle(title)
      Option(chooser.showDialog(root.getScene.getWindow)).map(_.toPath)
    def openFolder(path: Path): Unit = openProject(path)
    def settleEdits(): Boolean = confirmChanges(project.toVector.flatMap(_.modified))
    def lockEditor(locked: Boolean): Unit =
      editorLocked = locked
      codeArea.setDisable(locked)
    def reloadFiles(): Unit = reloadProject()
    def reveal(tab: String): Unit =
      showConsole((if tab == "pulls" then pullsTab else gitTab).getText)
    def showSide(): Unit = app.showSide("vcs")
    private def source(path: Path): Option[SourceFile] =
      project.flatMap(p => p.paths.collectFirst { case (f, at) if at == path => f })
    def openAt(path: Path, line: Option[Int]): Boolean = source(path).exists { f =>
      openFile(f)
      val opened = currentFile == f
      if opened then
        line.foreach { n =>
          val row = (n - 1).max(0).min(codeArea.getParagraphs.size() - 1)
          imports.reveal(row)
          codeArea.moveTo(row, 0)
          codeArea.showParagraphAtCenter(row)
        }
      opened
    }
    def buffer(path: Path): Option[String] = source(path).filter(_ == currentFile).map(_ => editorText)
    def replace(path: Path, before: String, after: String): Either[String, Unit] =
      if !openAt(path, None) then Left("The file is no longer available.")
      else
        val text = editorText
        val start = text.indexOf(before)
        if start < 0 then Left("The code changed since the answer was written. Ask again.")
        else if text.indexOf(before, start + 1) >= 0 then
          Left("The fragment appears more than once in this file. Ask again.")
        else
          codeArea.replaceText(start, start + before.length, after)
          codeArea.moveTo(start)
          codeArea.requestFollowCaret()
          Right(())
    def codeAllowed: Boolean = state.aiCodeAccess.get()
    def askAi(title: String, prompt: String)(done: String => Unit): Unit = askReviewAi(title, prompt)(done)

  private[forge] def askReviewAi(title: String, prompt: String)(done: String => Unit): Unit =
    if activeAi.nonEmpty then setStatus("Wait for a response or press Stop")
    else
      val provider = state.provider.get()
      showAi()
      providerAction(provider) match
        case None => appendChat("error", provider + " is not available. Choose another provider in the assistant.")
        case Some(request) =>
          appendChat("user", title)
          val pending = appendChat("pending", provider + " is reading the comment…")
          def finish(): Unit =
            activeAi = None
            sendButton.setDisable(false)
            stopAiButton.setDisable(true)
            chatMessages.getChildren.remove(pending)
          sendButton.setDisable(true)
          stopAiButton.setDisable(false)
          setStatus(provider + " · request running")
          try
            val running = taskQueue.track(provider + " · " + title.take(60), "ai", request(prompt))
            activeAi = Some(running)
            running.result.whenComplete((result, error) =>
              Platform.runLater(() =>
                finish()
                if error != null then appendChat("error", Problems.text(error))
                else if result.cancelled then appendChat("system", "Request cancelled.")
                else if result.timedOut then appendChat("error", "No answer within the time limit.")
                else if result.exitCode != 0 || result.stdout.isBlank then
                  appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
                else
                  setStatus(provider + " · response received")
                  val (prose, edit) = ReviewAi.parse(result.stdout)
                  appendChat(
                    "assistant",
                    if prose.nonEmpty then prose
                    else if edit.nonEmpty then "Suggested a change. Review it before applying." else result.stdout.trim
                  )
                  done(result.stdout)
              )
            )
          catch
            case error: Exception =>
              finish()
              appendChat("error", Problems.text(error))

  /** Rereads the folder after Git changed it and restores the open tabs. */
  private[forge] def reloadProject(after: () => Unit = () => (), moved: String => String = identity): Unit =
    project.foreach { p =>
      val names = editorTabs.getTabs.asScala.map(tab => moved(tab.getUserData.asInstanceOf[SourceFile].name)).toVector
      val active = moved(currentFile.name)
      val line = codeArea.getCurrentParagraph
      val side = sideMode
      codeArea.setDisable(true)
      CompletableFuture.supplyAsync(() => Project.scan(p.root)).whenComplete((loaded, error) =>
        Platform.runLater(() =>
          codeArea.setDisable(false)
          if error != null then setStatus("Unable to reload " + p.root)
          else if project.contains(p) then
            // Typed after the question about saving, for example while a generator or an install ran.
            val unsaved = p.modified.filterNot(file => discarded.get(file.name).contains(file.code))
              .map(file => (moved(file.name), p.paths.get(file), p.original(file), file.code))
            discarded = Map.empty
            switchProject(Some(loaded), settled = true)
            showSide(side)
            val byName = files.map(f => f.name -> f).toMap
            // Also a file that is not code is opened again.
            def again(name: String) =
              byName.get(name).orElse(project.flatMap(open => open.at(open.root.resolve(name)).toOption))
            names.flatMap(again).foreach(openFile)
            unsaved.foreach { (name, path, before, text) =>
              again(name) match
                case Some(file) =>
                  openFile(file)
                  if currentFile.name == name && editorText != text then
                    val both = before.exists(_ != editorText)
                    codeArea.replaceText(text)
                    if both then
                      ui.error(
                        "Changed in two places",
                        name +
                          " was changed on disk while you were editing it. The editor keeps your text; the other one is in Local History once you save."
                      )
                case None =>
                  path.foreach(LocalHistory.usual.keepLater(_, text))
                  ui.error(
                    "The file is gone",
                    name + " was removed while you were editing it. Your text is kept in Local History."
                  )
            }
            markTabs()
            again(active).foreach { f =>
              openFile(f)
              val row = line.min(codeArea.getParagraphs.size() - 1)
              codeArea.moveTo(row, 0)
              codeArea.requestFollowCaret()
            }
            after()
        )
      )
    }

  /** Programs that know a language exactly. */
  private[forge] lazy val trust = ProjectTrust(preferences.node("trust"))
  private[forge] var nodes = Vector.empty[NodeProject]
  private[forge] lazy val sharedTypeScript = TypeScript.shared()
  private[forge] lazy val help: CodeHelp = CodeHelp(
    new CodeHelp.Ide:
      def root: Option[Path] = project.map(_.root)
      def path: Option[Path] = project.flatMap(_.paths.get(currentFile))
      def text: String = editorText
      def program(file: Path): Option[HelpProgram] =
        if state.mode == PerformanceMode.Notepad || !state.languageEnabled(currentFile.language) then None
        else if currentFile.language == Language.JavaScript || currentFile.language == Language.TypeScript then
          val choice = TypeScript.choose(NodeProject.of(nodes, file), sharedTypeScript)
          val at = root.getOrElse(file.getParent)
          choice match
            case TypeScript.Choice.Own(folder, version) =>
              Some(HelpProgram(folder.toString, "TypeScript " + version, true, () => TypeScript.start(choice, at)))
            case TypeScript.Choice.Shared(program) =>
              Some(HelpProgram(program, "TypeScript", false, () => TypeScript.start(choice, at)))
            case TypeScript.Choice.Missing => None
        else if currentFile.language == Language.Python && root.nonEmpty then
          PythonHelp.server(root.get, trust.trusted(root.get))
        else if (currentFile.language == Language.Java || currentFile.language == Language.Kotlin) && root.nonEmpty then
          JvmHelp.server(currentFile.language, root.get)
        else if currentFile.language == Language.CSharp && dotnet.exists(_.of(file).nonEmpty) then
          val at = root.getOrElse(file.getParent)
          sharpServer.map((title, command) => HelpProgram("csharp", title, true, () => Dotnet.startServer(at, command)))
        else None
      def problems(found: Vector[ServerProblem]): Unit =
        exactProblems = Some(found.filter(_.serious))
        showProblems()
        refreshHint()
      def status(text: String): Unit = setStatus(text)
    ,
    trust
  )
  private[forge] var dotnet = Option.empty[Dotnet]
  private[forge] var sharpServer = Option.empty[(String, Vector[String])]

  /** Reads package.json and the .NET projects again: another program may have changed them. */
  private[forge] def readNodes(after: () => Unit = () => ()): Unit = project.foreach { open =>
    CompletableFuture.supplyAsync(() => {
      sharedTypeScript; (NodeProject.find(open.root), Dotnet.find(open.root), Dotnet.server)
    }).thenAccept((found, sharp, server) =>
      Platform.runLater(() =>
        if project.contains(open) then
          val before = (nodes.isEmpty, dotnet.isEmpty)
          nodes = found
          dotnet = sharp
          sharpServer = server
          if before != (nodes.isEmpty, dotnet.isEmpty) then
            if nodes.isEmpty && sideMode == "node" || dotnet.isEmpty && sideMode == "dotnet" then sideMode = "project"
            refreshNavigation()
          if sideMode == "dotnet" then dotnetPanel.show(sharp)
          if sideMode == "node" then nodePanel.show(found)
          after()
          help.changed()
          terminalView.follow()
          showNotice()
      )
    )
  }

  private[forge] lazy val nodePanel: NodePanel = NodePanel(
    ui,
    new NodePanel.Ide:
      private def inner(project: NodeProject): String =
        app.project.fold("")(_.root.relativize(project.folder).toString.replace('\\', '/'))
      def shown(project: NodeProject): String = project.name +
        (if inner(project).isEmpty then "" else "  ·  " + inner(project))
      def shownFolder(project: NodeProject): String = if inner(project).isEmpty then "" else inner(project) + "/"
      def suffix(project: NodeProject): String = if inner(project).isEmpty then "" else "  ·  " + inner(project)
      def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
        if saveOpened() then runs.runTool(name, folder, Vector(command))(done)
        else done(false)
      def browse(url: String): Unit = getHostServices.showDocument(url)
      def status(text: String): Unit = setStatus(text)
      def reload(): Unit = readNodes()
      def packagesChanged(): Unit =
        app.help.close()
        readNodes()
      def filesChanged(open: Option[String]): Unit =
        reloadProject(() => open.flatMap(name => files.find(_.name == name)).foreach(openFile))
      def settle(work: () => Unit): Unit = if bridge.settleEdits() then work()
      def create(path: String, text: String): Unit = newFile(path, text)
      def help(project: NodeProject): (String, Boolean, Boolean) =
        TypeScript.choose(Some(project), sharedTypeScript) match
          case TypeScript.Choice.Own(_, version) => (
              s"TypeScript $version of this project" + (if Checks.linted(project.folder) then " and ESLint" else ""),
              app.project.exists(open => trust.trusted(open.root)),
              false
            )
          case TypeScript.Choice.Shared(_) => ("TypeScript of this computer", true, true)
          case TypeScript.Choice.Missing   => ("They need TypeScript, also for JavaScript", false, true)
      def setHelp(on: Boolean): Unit = trustProject(on)
      def check(project: NodeProject): Unit = checkProject(project)
      def debug(project: NodeProject, arguments: Vector[String]): Unit = debugProgram(arguments, project.folder)
      def test(project: NodeProject): Unit = runTests(Some(project), None)
      def newProject(): Unit = createProject()
  )

  private[forge] lazy val dotnetPanel: DotnetPanel = DotnetPanel(
    ui,
    new DotnetPanel.Ide:
      def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
        if saveOpened() then runs.runTool(name, folder, Vector(command))(done)
        else done(false)
      def start(project: DotnetProject): Unit = startDotnet(project)
      def build(project: Option[DotnetProject]): Unit = buildDotnet(project)
      def test(project: Option[DotnetProject]): Unit = testDotnet(project, None)
      def browse(url: String): Unit = getHostServices.showDocument(url)
      def status(text: String): Unit = setStatus(text)
      def reload(): Unit = readNodes()
      def changed(): Unit =
        app.help.close()
        readNodes()
      def help: Option[(String, Boolean)] =
        sharpServer.map(found => found._1 -> project.exists(open => trust.trusted(open.root)))
      def setHelp(on: Boolean): Unit = trustProject(on)
      def newProject(): Unit = createProject()
  )
  private[forge] def startDotnet(project: DotnetProject): Unit =
    whenSaved:
      runs.runTool(
        "dotnet run  ·  " + project.name,
        project.folder,
        Vector(Vector("dotnet", "run", "--project", project.file.toString))
      )(_ => ())
  private[forge] def buildDotnet(only: Option[DotnetProject]): Unit = dotnet.foreach { all =>
    val target = only.map(_.file).orElse(all.whole)
    // Without a solution every project is built by itself.
    val targets = target.fold(all.projects.map(_.file))(Vector(_))
    runChecks(targets.map(file => ".NET" -> Vector("dotnet", "build", file.toString)), all.root, Dotnet.environment)(
      (_, result) => Dotnet.problems(all.root, result.all)
    )
  }
  private[forge] def testDotnet(only: Option[DotnetProject], file: Option[Path]): Unit = dotnet.foreach { all =>
    val target =
      only.orElse(file.flatMap(all.of)).map(_.file).orElse(all.whole).orElse(all.projects.find(_.tests).map(_.file))
    if !all.projects.exists(_.tests) then setStatus("No project with tests in this folder")
    else
      target.foreach { place =>
        whenSaved:
          showConsole("Tests")
          tests.run(() => Dotnet.tests(all, place, file, None))
      }
  }
  private[forge] def trustProject(on: Boolean): Unit = project.foreach { open =>
    trust.set(open.root, on)
    help.restart()
    if !on then
      exactProblems = None
      lintProblems = Vector.empty
      showProblems()
    showNotice()
  }

  /** Commands read the files on the disk, so open changes are saved first. */
  private[forge] def saveOpened(): Boolean = project.forall(_.modified.forall(saveFile(_)))

  /** A command started after a failed save would run other code than the editor shows. */
  private[forge] def whenSaved(work: => Unit): Unit = if saveOpened() then work

  private[forge] var checking = Option.empty[ToolRun]

  /** What a check of the whole project found. It stays until the next one. */
  private var shownCopy = Option.empty[AutoCloseable]
  private var watching = Option.empty[AutoCloseable]

  /** Set while a change that was heard of waits to be looked at, so that a build does not queue thousands. */
  private val heard = java.util.concurrent.atomic.AtomicBoolean()
  private lazy val outside =
    val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(700))
    pause.setOnFinished { _ =>
      heard.set(false)
      if project.nonEmpty then
        vcs.refresh()
        if search.getText.isEmpty then refreshFileTree()
    }
    pause

  /** Changes made by other programs are seen while the window is open, not only when it comes to the front. */
  private[forge] def watchFolder(folder: Option[Path]): Unit =
    watching.foreach(_.close())
    watching = folder.flatMap(Watcher.start(
      _,
      () => if heard.compareAndSet(false, true) then Platform.runLater(() => outside.playFromStart())
    ))
  private[forge] var projectProblems = Vector.empty[Diagnostic]

  /** What the compiler said in the last failed build, run or test run. The next one that ends well clears it. */
  private[forge] var buildProblems = Vector.empty[Diagnostic]

  /** A build, a run or a test run is over: what its compiler said goes to Problems (aivrelon-137). `tab` holds the
    * output. `quiet`: say nothing when no line was read, because the place of the output tells it already (tests).
    */
  /** The root of the open project, to tell later whether it is still the one open. */
  private[forge] def openRoot: Option[Path] = project.map(_.root)

  /** `from`: the project that started the build. When another one is open now, its Problems stay as they are (Codex on
    * aivrelon-137).
    */
  private[forge] def buildEnded(
    name: String,
    exit: Int,
    output: String,
    tab: String,
    quiet: Boolean = false,
    from: Option[Option[Path]] = None
  ): Unit =
    if from.forall(_ == openRoot) then built(name, exit, output, tab, quiet)

  private def built(name: String, exit: Int, output: String, tab: String, quiet: Boolean): Unit =
    val found = project.fold(Vector.empty[Diagnostic])(open => Checks.jvm(open.root, output))
    if exit == 0 then
      if buildProblems.nonEmpty then
        buildProblems = Vector.empty
        showProblems()
    else if found.nonEmpty then
      buildProblems = found
      showProblems()
      showConsole("Problems")
      val errors = found.count(!_.warning)
      setStatus(
        if errors == 0 then s"$name failed: see Problems"
        else s"Build failed: $errors error${if errors == 1 then "" else "s"}"
      )
    else if !quiet then
      showConsole(tab)
      setStatus(s"$name failed, the output is in $tab")

  /** What the code analyzer found. It stays until it looks again. */
  private[forge] var analyzerProblems = Vector.empty[Diagnostic]
  private[forge] def checkProject(node: NodeProject): Unit =
    runChecks(Checks.commands(node), node.folder)((name, result) =>
      if name == "ESLint" then Checks.eslint(node.folder, result.output)
      else Checks.compiler(project.fold(node.folder)(_.root), node.folder, result.all)
    )
  private[forge] def runChecks(
    commands: Vector[(String, Vector[String])],
    folder: Path,
    environment: Map[String, String] = Map.empty
  )(read: (String, ToolRun.Result) => Vector[Diagnostic]): Unit =
    if checking.nonEmpty then setStatus("A check is running already")
    else if commands.isEmpty then setStatus("This project has nothing to check with")
    else
      whenSaved:
        showConsole("Problems")
        setStatus("Checking with " + commands.map(_._1).mkString(" and ") + "…")
        val base = project.map(_.root)
        Try(commands.map((name, command) => name -> ToolRun(command, folder, environment = environment))).fold(
          error => setStatus(Problems.text(error)),
          tools =>
            checking = tools.headOption.map(_._2)
            InBackground(tools.map((name, tool) => (name, tool.result()))) { outcome =>
              checking = None
              if project.map(_.root) == base then
                outcome.fold(
                  error => setStatus("The check did not finish: " + error.getMessage),
                  results =>
                    projectProblems = results.flatMap(read(_, _)).distinct
                    showProblems()
                    val silent = results.filter((name, result) => result.exit != 0 && read(name, result).isEmpty)
                    silent.headOption match
                      case Some((name, result)) =>
                        appendTerminal(result.all.takeRight(8000))
                        showConsole("Output")
                        setStatus(name + " could not check the project")
                      case None => setStatus(if projectProblems.isEmpty then "The project has no problems"
                        else s"${projectProblems.size} problems in the project")
                )
            }
        )

  private[forge] lazy val tests: TestPanel = TestPanel(new TestPanel.Ide:
    def runAll(): Unit = runTests(None, None)
    def runFile(): Unit = runTests(None, project.flatMap(_.paths.get(currentFile)))
    def runCoverage(): Unit = runTests(None, None, coverage = true)
    override def tested(words: String): Unit = project.foreach(open => FlightRecorder.record(open.root, "tests", words))
    override def ran(exit: Int, output: String): Unit = buildEnded("Tests", exit, output, "Tests", quiet = true)
    def covered(files: Map[Path, FileCoverage]): Unit = project.foreach { open =>
      InBackground(Coverage.texts(open.root, files)) { read =>
        if project.exists(_.root == open.root) then
          coverage = read.getOrElse(Map.empty)
          drawGutter()
      }
    }
    def open(file: Path, line: Option[Int]): Unit = if !bridge.openAt(Try(file.toRealPath()).getOrElse(file), line) then
      setStatus("This file is outside of the project")
    def shown(file: Path): String =
      project.map(_.root).filter(file.startsWith).fold(file.getFileName.toString)(_.relativize(file).toString.replace(
        '\\',
        '/'
      ))
    def status(text: String): Unit = setStatus(text))
  private[forge] lazy val testsTab = Tab("Tests", tests.pane)

  /** What the last run with coverage found, with the text of each file as it was then. */
  private[forge] var coverage = Map.empty[Path, (FileCoverage, String)]
  private[forge] var coverageDrawn = Option.empty[FileCoverage]
  private[forge] def real(file: Path): Path = Try(file.toRealPath()).getOrElse(file)

  /** Nothing for a file that was changed after the run: its line numbers mean other lines now. */
  private[forge] def coverageHere: Option[FileCoverage] = if coverage.isEmpty then None
  else
    project.flatMap(
      _.paths.get(currentFile)
    ).flatMap(path => coverage.get(real(path))).filter(_._2 == editorText).map(_._1)

  /** pytest counts lines with coverage.py, which the project may not have yet. */
  private[forge] def withCoveragePy(folder: Path)(then_ : () => Unit): Unit =
    val python = PythonHome.of(folder)
    InBackground(ToolRun(Vector(python, "-c", "import coverage"), folder).result().exit == 0) {
      case scala.util.Success(true)                            => then_()
      case _ if !Files.isExecutable(PythonHome.inside(folder)) =>
        setStatus("Coverage needs the package coverage. Make .venv in the project and install it there")
      case _ =>
        // Through the questions of the window, so that it has the colours of the theme like every other one.
        if ui.confirm(
            "Install coverage?",
            "Coverage of Python needs the package coverage. Install it into .venv of this project (pip install coverage)?",
            "Install",
            root.getScene.getWindow
          )
        then
          runs.runTool("Install coverage", folder, Vector(Vector(python, "-m", "pip", "install", "coverage")))(ok =>
            if ok then
              // The installation showed Services; the tests show in their own tab.
              showConsole("Tests")
              then_()
            else setStatus("coverage was not installed. Services shows why")
          )
    }

  /** All tests of a project, or those of one file. */
  private[forge] def runTests(
    wanted: Option[NodeProject],
    file: Option[Path],
    name: Option[String] = None,
    coverage: Boolean = false
  ): Unit =
    val open = file.orElse(project.flatMap(_.paths.get(currentFile)))
    val node = wanted.orElse(open.flatMap(NodeProject.of(nodes, _))).orElse(nodes.headOption)
    // Java, Kotlin and Python: by the file in front, or when the project has no tests of another kind.
    val own = open.exists(path => Vector(".java", ".kt", ".py").exists(path.toString.endsWith))
    val other = Option.when(wanted.isEmpty && (own || node.isEmpty && dotnet.isEmpty))(project.flatMap(found =>
      ProjectTests.find(found.root, open).map(found.root -> _)
    )).flatten
    if other.nonEmpty then
      val (root, (kind, folder)) = other.get
      whenSaved:
        showConsole("Tests")
        def start() = tests.run(() => ProjectTests.plan(root, kind, folder, file, coverage))
        if coverage && kind == ProjectTests.Kind.Pytest then withCoveragePy(folder)(() => start()) else start()
      return
    if coverage then
      setStatus("Coverage works for Java and Kotlin (Maven, Gradle) and for Python (pytest)")
      return
    val sharp = wanted.isEmpty && dotnet.nonEmpty && (open.exists(_.toString.endsWith(".cs")) || nodes.isEmpty)
    if file.nonEmpty && !file.exists(path => Tests.file(path.toString.replace('\\', '/'))) then
      setStatus(if sharp then "This file has no tests. Their names end with Tests.cs"
      else "This file has no tests. Their names end with .test or .spec")
    else if sharp then testDotnet(None, file)
    else
      node match
        case None        => setStatus("Open a project with tests first")
        case Some(found) =>
          whenSaved:
            showConsole("Tests")
            tests.run(() => Tests.plan(found, file, name))

  /** The window for a new project; it opens as soon as it is ready. */
  private[forge] def createProject(): Unit =
    val folder = project.flatMap(open => Option(open.root.getParent)).getOrElse(Path.of(sys.props("user.home")))
    val programs = Vector(
      "dotnet" -> Need.dotnet,
      "npx" -> Need.node,
      "npm" -> Need.node,
      PythonHome.name -> Need.python,
      "gradle" -> Need.gradle,
      "scala-cli" -> Need.scala,
      "go" -> Need.go,
      "cargo" -> Need.rust,
      "cmake" -> Need.cmake,
      "swift" -> Need.swift
    )
    NewProject.open(
      ui,
      Starter.all,
      state.starter.get(),
      folder,
      programs.toMap.view.mapValues(need => need.title -> need.site).toMap.get,
      url => getHostServices.showDocument(url)
    ) { (starter, parent, made) =>
      val name = made.getFileName.toString
      runs.runTool("New project " + name, if starter.inside then made else parent, starter.commands(name))(ok =>
        if ok && Files.isDirectory(made) then openProject(made)
        else setStatus("The project was not created. Services shows why")
      )
    }

  /** Goes round the files that belong together: the class, its page, its styles, its tests. */
  private[forge] def openRelated(): Unit = RelatedFiles.of(currentFile.name, files.map(_.name)) match
    case Vector()    => setStatus("No related files beside this one")
    case Vector(one) => files.find(_.name == one).foreach(openFile)
    case many        =>
      imports.choose("Related files", many.map(_.split('/').last))(index =>
        files.find(_.name == many(index)).foreach(openFile)
      )
      imports.answer()

  private[forge] def switchProject(next: Option[Project], settled: Boolean = false): Unit =
    if !settled && !confirmChanges(project.toVector.flatMap(_.modified)) then return
    help.close()
    if next.map(_.root) != project.map(_.root) then
      nodes = Vector.empty
      dotnet = None
      projectProblems = Vector.empty
      buildProblems = Vector.empty
      analyzerProblems = Vector.empty
      if sideMode == "node" || sideMode == "dotnet" then sideMode = "project"
      tests.clear()
      debugger.stop()
    cancelAi()
    switching = true
    generation += 1
    closeSide()
    editorTabs.getTabs.clear()
    openedFiles.clear()
    selectedCode = None
    if next.map(_.root) != project.map(_.root) then imports.leaveProject()
    project = next
    // A copy that is shown here is not deleted from the journal window of another one.
    shownCopy.foreach(_.close())
    shownCopy = next.flatMap(open => Copies.hold(open.root))
    watchFolder(next.map(_.root))
    spring = None
    next.foreach(_.remember = LocalHistory.usual.keepLater(_, _))
    showDebugger()
    imports.readProject(next)
    readNodes()
    access.refresh()
    next.foreach(p => recent.touch(p.root))
    projectPathInput.setText(next.map(_.root.toString).getOrElse(sys.props("user.dir")))
    showProjectTool()
    projectButton.setText(projectName)
    projectButton.setTooltip(Tooltip(next.map(_.root.toString).getOrElse("Open a project")))
    root.getScene.getWindow.asInstanceOf[Stage].setTitle("aivrelon — " + projectName)
    currentFile = SourceFile("No file", Language.Text, "")
    codeArea.setEditable(false)
    updatingEditor = true
    codeArea.clear()
    codeArea.getUndoManager.forgetHistory()
    updatingEditor = false
    search.clear()
    // The tools of a project (Battle, Flight Recorder, the map, Workflows) stand on the rail only while one is open.
    refreshNavigation()
    showSide("project")
    refreshFileTree()
    switching = false
    rememberSession()
    vcs.refresh()
    refreshMenu()
    language.setText("")
    breadcrumb.setText("")
    updateRelated()
    scheduleDiagnostics()
    val enabled = files.filter(f => state.languageEnabled(f.language))
    // Settings and pages are rarely what somebody wants to see first.
    def rank(file: SourceFile) = file.language match
      case Language.Text                                => 3
      case Language.Json | Language.Html | Language.Css => 2
      case _ => if file.name.contains(".config.") then 1 else if file.name.endsWith("Program.cs") then -1 else 0
    // While the last session is restored, its own tabs are opened instead of one file.
    if restoring.isEmpty then enabled.minByOption(rank).foreach(openFile)
    if enabled.isEmpty then setStatus("No supported files in " + projectName)
    else if next.exists(_.truncated) then
      setStatus("The project is very large: search and analysis see the first 20,000 files")

  private[forge] def projectMenu(): Unit =
    val menu = projectButton.getItems
    menu.clear()
    def item(title: String)(doIt: => Unit): MenuItem =
      val it = MenuItem(title)
      it.setMnemonicParsing(false)
      it.setOnAction(_ => doIt)
      menu.add(it)
      it
    item(if PlatformTools.mac then "Open folder…    ⌘O" else "Open folder…    Ctrl+O")(chooseProject())
    item(if PlatformTools.mac then "Save file           ⌘S" else "Save file           Ctrl+S")(saveFile(
      currentFile,
      asked = true
    )).setDisable(project.isEmpty || editorTabs.getTabs.isEmpty)
    item("New project…")(createProject())
    item("Clone repository…")(vcs.cloneDialog())
    item("Reload folder")(project.foreach(p => openProject(p.root, true))).setDisable(project.isEmpty)
    menu.add(SeparatorMenuItem())
    item("Recent projects")(()).setDisable(true)
    val paths = recent.entries
    if paths.isEmpty then item("No recent folders")(()).setDisable(true)
    paths.foreach { dir =>
      val name = Option(dir.getFileName).fold("/ ")(_.toString)
      item((if project.exists(_.root == dir) then "✓  " else "") + name + "    ·    " +
        dir.toString.replace(sys.props("user.home"), "~"))(openProject(dir))
    }
    menu.add(SeparatorMenuItem())
    item("Clear recent projects") {
      recent.clear()
      refreshMenu()
    }.setDisable(paths.isEmpty)
    item("aivrelon-demo")(switchProject(None)).setDisable(project.isEmpty)

  private[forge] def chooseProject(): Unit =
    if !projectButton.isDisabled then
      val chooser = DirectoryChooser()
      chooser.setTitle("Open project folder")
      Option(chooser.showDialog(root.getScene.getWindow)).foreach(dir => openProject(dir.toPath))

  private[forge] var currentFile = DemoData.files.head
  private[forge] var updatingEditor = false
  private[forge] var generation = 0L
  private[forge] var diagnostics = Vector.empty[Diagnostic]
  private[forge] var selectedCode = Option.empty[String]
  private[forge] var sideMode = "project"
  private[forge] var activeAi: Option[AiRequest] = None

  /** What runs for the person now, shown in the Tasks panel. */
  private[forge] val taskQueue = TaskQueue()
  private[forge] var activeVoice: Option[CliExecution] = None
  private[forge] var debugTimeline: Timeline = scala.compiletime.uninitialized
  private[forge] lazy val docks = Docks(root, sideContent, rightPanel, bottomTabs, preferences)
  private[forge] lazy val runs = RunPanel(
    ui,
    preferences,
    () => showRuns(),
    setStatus,
    dir => recent.touch(dir),
    url => getHostServices.showDocument(url),
    (name, exit, output, told) => buildEnded(name, exit, output, "Services", quiet = told)
  )
  private[forge] lazy val servicesTab = Tab("Services", runs.pane)
  private[forge] lazy val vcs: GitPanel = GitPanel(ui, () => project.map(_.root), preferences.node("vcs"), bridge)
  private[forge] lazy val reviews = PullPanel(ui, vcs, bridge)
  private[forge] lazy val pullsTab = Tab("Pull requests", reviews.pane)
  private[forge] lazy val gitTab = Tab("Git", vcs.console)

  private[forge] def showRuns(): Unit =
    showConsole(servicesTab.getText)
    docks.reveal()

  private[forge] var settingsStage: Stage = scala.compiletime.uninitialized
  private[forge] var predicted = Option.empty[String]
  private[forge] var systemDark = false
  private[forge] val themeWatcher = Threads.scheduled("system-theme")

  private[forge] var root = BorderPane()
  private[forge] val search = TextField()
  private[forge] val cursor = Label()
  private[forge] val language = Label()
  private[forge] val welcome = VBox(14)
  private[forge] val related = VBox(6)
  private[forge] val diagnosticSummary = Button()
  private[forge] val workspace = BorderPane()
  private[forge] val outline = VBox(1)
  private[forge] val outlineToggle = Button("⌄   Outline")
  private[forge] val navRail = VBox()
  private[forge] val sideContent = VBox()
  private[forge] val fileTree = TreeView[String]()
  private[forge] val editorTabs = TabPane()
  private[forge] val codeArea = EditorArea()
  private[forge] val breadcrumb = Label()

  /** Find, Replace and Go to Line, above the editor. */
  private[forge] lazy val findBar: FindBar = FindBar(
    codeArea,
    new FindBar.Ide:
      def marked(places: Vector[(Int, Int)]): Unit =
        if places != findMarks then
          findMarks = places
          scheduleHighlight()
      def status(words: String): Unit = setStatus(words)
      def replaceAll(text: String): Unit = replaceEditorText(text)
      def goToLine(line: Int): Unit =
        // The words of an earlier search would stay in the status otherwise.
        if line >= 1 && line <= codeArea.getParagraphs.size then setStatus(s"Line $line")
        showLine(line)
  )

  /** The places of the find bar, marked in the code. */
  private[forge] var findMarks = Vector.empty[(Int, Int)]
  private[forge] val predictionLabel = Label()
  private[forge] val rightPanel = VBox()
  private[forge] val providerCombo = ComboBox[String]()
  private[forge] val cliStatus = Label("CLI not checked")
  private[forge] val chatMessages = VBox()
  private[forge] val chatScroll = ScrollPane()
  private[forge] val aiInput = TextArea()
  private[forge] val sendButton = Button("Send")
  private[forge] val stopAiButton = Button("Stop")
  private[forge] val appIcon = javafx.beans.property.SimpleObjectProperty[javafx.scene.image.Image]()
  private[forge] var iconLook: Option[AppIcon.Look] = None
  private[forge] val iconPause = javafx.animation.PauseTransition(javafx.util.Duration.millis(400))
  private[forge] val iconWorker = Threads.single("app-icon")
  private[forge] val aiInputHint = "Ask about your code…"
  private[forge] val voiceButton = Button("Voice")
  private[forge] val bottomTabs = TabPane()
  private[forge] var consoleTabs = Vector.empty[Tab]
  private[forge] var calledTabs = Set.empty[String]

  /** Shows the tabs of the setup and those that were called for. */
  private[forge] def refreshTabs(): Unit =
    val wanted = consoleTabs.filter(tab => state.tabs.get()(tab.getText) || calledTabs(tab.getText))
    val shown = bottomTabs.getTabs
    shown.removeIf(tab => !wanted.contains(tab))
    wanted.zipWithIndex.foreach((tab, index) => if !shown.contains(tab) then shown.add(index, tab))
  private[forge] val terminalOutput = TextArea()
  private[forge] val terminalInput = TextField()
  private[forge] val debugOutput = TextArea()
  private[forge] val debugStateLabel = Label("IDLE")
  private[forge] val debugPauseButton = Button("Pause")
  private[forge] val debugStepButton = Button("Step")
  private[forge] val debugStopButton = Button("Stop")
  private[forge] val variableRows = FXCollections.observableArrayList[VariableRow]()
  private[forge] val problemsList = ListView[Diagnostic]()

  /** Quick Fix of the Problems tab: it fixes the selected row and names it. */
  private[forge] lazy val problemsFix: Button = button("Quick Fix", "primary-button", () => fixSelected())

  /** What an empty list of problems says, and the line above the list while a code help is missing. */
  private[forge] val problemsEmpty = Label()
  private[forge] val checkerWords = Label()
  private[forge] val checkerNotice = HBox(8)

  /** Code helps the person put off with "Not now" until the next start. */
  private[forge] var helpLater = Set.empty[Language]

  /** Whether a code help is unpacked: looked up once beside the window, since it walks folders. Forgotten after an
    * install. Read and written on the window's thread; the check beside it only asks whether a language is known.
    */
  @volatile private[forge] var helpHere = Map.empty[Language, Boolean]
  private[forge] def helpKnown(language: Language): Boolean = helpHere.contains(language)
  private[forge] val logsOutput = TextArea()
  private[forge] val metricsLabel = Label()
  private[forge] val statusLabel = Label()
  private[forge] lazy val updates: UpdateNotice = UpdateNotice(
    preferences,
    Option(System.getProperty("jpackage.app-version")),
    SelfUpdate.bundle(Option(System.getProperty("jpackage.app-path")), PlatformTools.mac),
    () =>
      Option(root.getScene).map(_.getWindow).foreach(window =>
        window.fireEvent(javafx.stage.WindowEvent(window, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST))
      )
  )
  private[forge] val buildToolCombo = ComboBox[BuildTool]()
  private[forge] val buildTaskCombo = ComboBox[BuildTask]()
  private[forge] val pythonFrameworkCombo = ComboBox[PythonFramework]()
  private[forge] val projectPathInput = TextField(System.getProperty("user.dir"))
  private[forge] var customTheme: Option[ThemeDefinition] = None
  private[forge] var active = ActivePlugins.none
  private[forge] var installedPlugins = Vector.empty[InstalledPlugin]
  private[forge] val panelViews = mutable.Map.empty[String, PluginPanelView]

  /** Grows with every change of the text, so a script cannot overwrite newer typing. */
  private[forge] var textVersion = 0
  private[forge] var editingPlugin = Option.empty[String]
  private[forge] var changedBy = Option.empty[String]
  private[forge] val changePause = javafx.animation.PauseTransition(Duration.millis(400))
  private[forge] val selectionPause = javafx.animation.PauseTransition(Duration.millis(300))
  private[forge] var pluginKeys = Vector.empty[KeyCombination]
  private[forge] var pluginEntries = Vector.empty[MenuItem]
  private[forge] var refreshThemeList: () => Unit = () => ()
  private[forge] val pluginTools = HBox(5)
  private[forge] val moduleTools = HBox(5)
  private[forge] val moduleStatus = HBox(10)

  /** What Tab writes and how lines end, as `.editorconfig` and the file on disk say. */
  private[forge] def showFormat(file: SourceFile): Unit =
    val path = project.flatMap(_.paths.get(file))
    val config = path.fold(EditorConfig())(EditorConfig.of(_))
    val indent = config.indent.filter(_ != "\t").fold("Tab")(unit => "Spaces " + unit.length)
    val ends =
      config.endOfLine.getOrElse(if file.code.contains("\r\n") || path.exists(EditorConfig.windowsLines(_)) then "\r\n"
      else "\n")
    fileFormat.setText(s"    $indent      UTF-8      ${if ends == "\r\n" then "CRLF" else "LF"}   ")
  private[forge] val editorArea = StackPane()
  private[forge] val modulePanels =
    mutable.LinkedHashMap.empty[String, (PluginManifest, Path, String, javafx.scene.Node)]
  private[forge] var moduleSyntax = Map.empty[String, Vector[(java.util.regex.Pattern, String)]]
  private[forge] lazy val startGuard = StartGuard(PluginStore.defaultRoot.resolveSibling("starting"))
  private[forge] val startPause = javafx.animation.PauseTransition(Duration.seconds(10))

  /** The last start ended early, so plugins with full access wait for the user. */
  private[forge] var careful = false
  private[forge] val pluginChips = FlowPane(6, 6)
  private[forge] val commandResults = VBox(2)
  private[forge] var themeGeneration: Option[AiRequest] = None
  private[forge] var activeBuild: Option[CliExecution] = None
  private[forge] var activeDownload: Option[CliExecution] = None
  private[forge] var downloadRunning = false
  private[forge] var downloadCancelled = false

  /** True while a background operation changes files on disk: the editor and its commands wait. */
  private[forge] var editorLocked = false
  private[forge] val memoryHistory = MemoryHistory()
  private[forge] val diagnosticsWatcher = Threads.scheduled("memory-monitor")

  /** The first argument that is an existing folder, as another window of this program is started with one. */
  private[forge] def startFolder: Option[Path] =
    Option(
      getParameters
    ).toVector.flatMap(_.getRaw.asScala).flatMap(raw => Try(Path.of(raw)).toOption).find(Files.isDirectory(_))
