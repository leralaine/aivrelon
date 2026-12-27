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

case class VariableRow(name: String, value: String)

object Main:
  def main(args: Array[String]): Unit =
    if args.headOption.contains("--check-plugin") then System.exit(PluginCheck.main(args.toVector.tail))
    else Application.launch(classOf[ForgeIde], args*)

final class ForgeIde extends Application:
  private val state = IdeState()
  private val preferences = Preferences.userNodeForPackage(classOf[ForgeIde])
  private val debugSession = DebugSession()
  private val openedFiles = mutable.LinkedHashSet.empty[SourceFile]
  private lazy val session = SessionMemory(preferences.node("session"))
  private lazy val places = Places(preferences.node("places"))
  /** The session of the last start, until its project is open. Nothing is remembered before that. */
  private var restoring = Option.empty[SavedSession]
  private def permissionScope: String = project.map(_.root.toString).getOrElse("aivrelon-demo")
  private def aiIdentity: String =
    val name = state.provider.get()
    localModels.find(_.name == name).map(m => m.name + " · " + m.base + " · " + m.model).getOrElse(name)
  private val ui = Ui(() => root)
  private var themeTokens = ""
  private lazy val access = AccessUI(preferences.node("aiPermissions"),ui,() => permissionScope,() => aiIdentity,
    msg => appendLog("ACCESS",msg))
  private def aiSnapshot = (permissionScope,aiIdentity,access.mode)
  private val projectButton = MenuButton("aivrelon-demo")
  private lazy val recent = ProjectHistory(preferences.node("projects"))
  private var project = Option.empty[Project]
  private var switching = false
  private val treeFiles = mutable.Map.empty[TreeItem[String],SourceFile]
  private val folderTree = FolderTree(Project.list, () => icon("folder"), FileIcons(_), fill => {
    val selecting = selectingFile
    selectingFile = true
    try fill()
    finally selectingFile = selecting
  })
  private def treePaths = folderTree.paths
  private def folderItems = folderTree.folders
  private def files = project.map(_.files).getOrElse(DemoData.files)
  private def shortName(file: SourceFile) = Path.of(file.name).getFileName.toString
  private def projectName = project.map(p => Option(p.root.getFileName).fold("/ ")(_.toString)).getOrElse("aivrelon-demo")
  private def onSave(action: String): Set[String] = preferences.get("onSave." + action, "").split(",").filter(_.nonEmpty).toSet
  /** What the person asked to happen to a file they save themselves. */
  private def actOnSave(file: SourceFile): Unit =
    val kind = file.language.title
    def put(text: String): Unit = if text != file.code then
      if file == currentFile then imports.edit(text) else file.code = text
    if onSave("imports")(kind) then put(Imports.removeUnused(file.language, file.code))
    if onSave("format")(kind) then
      val formatted = if file.language == Language.Kotlin then Reformat.kotlin(file.code) else Reformat.layout(file.code)
      formatted.foreach(put)

  private def saveFile(file: SourceFile, asked: Boolean = false): Boolean =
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
    catch case error: Exception =>
      ui.error("Cannot save " + shortName(file),Option(error.getMessage).getOrElse(error.toString))
      false

  private def markTabs(): Unit =
    editorTabs.getTabs.asScala.foreach { tab =>
      val f = tab.getUserData.asInstanceOf[SourceFile]
      tab.setText(shortName(f) + (if project.exists(_.dirty(f)) then " •" else ""))
    }

  private def confirmChanges(dirty: Vector[SourceFile]): Boolean =
    if dirty.isEmpty then true
    else
      val save = ButtonType("Save",ButtonBar.ButtonData.OK_DONE)
      val discard = ButtonType("Don't save",ButtonBar.ButtonData.OTHER)
      val choice = ui.choose("Save changes before continuing?",dirty.map(_.name).mkString("\n"),Vector(ButtonType.CANCEL,discard,save))
      choice == discard || (choice == save && dirty.forall(saveFile(_)))

  private def openProject(dir: Path, reload: Boolean = false): Unit =
    if !reload && project.exists(_.root == dir) then
      showSide("project")
      return
    // Another project is open: the user decides whether it is replaced here or opened in a new window.
    if !reload && project.exists(_.root != dir) then
      val here = ButtonType("This window", ButtonBar.ButtonData.OK_DONE)
      val newWindow = ButtonType("New window", ButtonBar.ButtonData.OTHER)
      val name = Option(dir.getFileName).fold(dir.toString)(_.toString)
      val choice = ui.choose("Open " + name + "?", "Open it in this window, or in a new window? " + projectName + " stays open where it is.",
        Vector(ButtonType.CANCEL, newWindow, here))
      if choice == newWindow then
        openInNewWindow(dir)
        return
      if choice != here then return
    projectButton.setDisable(true)
    setStatus("Opening " + dir)
    CompletableFuture.supplyAsync(() => Project.scan(dir)).whenComplete((loaded,error) => Platform.runLater(() =>
      projectButton.setDisable(false)
      if error != null then
        restoring = None
        setStatus("Unable to open " + dir)
        ui.error("Cannot open this folder",dir.toString + "\nCheck folder access or remove the missing entry from Recent projects.")
      else
        // Set before the switch, so that nothing is written over the memory of this project meanwhile.
        if restoring.forall(_.project != loaded.root) then restoring = session.of(loaded.root)
        switchProject(Some(loaded))
        restoreSession(loaded)
    ))

  /** Starts one more window of this program on the folder. The current window is not touched. */
  private def openInNewWindow(dir: Path): Unit =
    // The packaged app is started by its launcher. A run from the sources repeats the same java command with the folder added:
    // the JVM options, the class path and the main class of this run are all that is needed.
    val command: Option[Seq[String]] = Option(System.getProperty("jpackage.app-path")).map(app => Seq(app, dir.toString))
      .orElse {
        val javaExe = Paths.get(System.getProperty("java.home"), "bin", if PlatformTools.windows then "java.exe" else "java").toString
        for
          main <- NewWindow.mainClassOf(System.getProperty("sun.java.command", ""))
          classpath <- Option(System.getProperty("java.class.path")).filter(_.nonEmpty)
        yield NewWindow.command(javaExe, java.lang.management.ManagementFactory.getRuntimeMXBean.getInputArguments.asScala.toSeq,
          classpath, main, dir.toString)
      }
    command match
      case None => ui.error("Cannot open a new window", "This copy of aivrelon cannot start another window. Open the folder in this window instead.")
      case Some(args) =>
        Try(ProcessBuilder(args.asJava).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()) match
          case scala.util.Success(_) => setStatus("Opened " + dir + " in a new window")
          case scala.util.Failure(error) => ui.error("Cannot open a new window", InBackground.message(error))

  /** Opens the tabs that were open at the last start, in their order, with the one in front last. */
  private def restoreSession(loaded: Project): Unit =
    restoring.foreach { saved =>
      restoring = None
      if saved.project == loaded.root then
        saved.files.foreach(name => loaded.at(loaded.root.resolve(name)).foreach(openFile))
        saved.current.foreach(name => loaded.at(loaded.root.resolve(name)).foreach(openFile))
    }
    rememberSession()

  /** Writes what is open now, so the next start shows it again. Nothing is written while the last session is still being restored. */
  private def rememberSession(): Unit =
    if restoring.isEmpty then
      val tabs = editorTabs.getTabs.asScala.toVector.flatMap(tab => Option(tab.getUserData).collect { case file: SourceFile => file })
      val current = Option(currentFile).filter(openedFiles.contains)
      session.save(project.map(_.root), tabs.map(_.name), current.map(_.name))

  private lazy val bridge: IdeBridge = new IdeBridge:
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
    def showSide(): Unit = ForgeIde.this.showSide("vcs")
    private def source(path: Path): Option[SourceFile] = project.flatMap(p => p.paths.collectFirst { case (f,at) if at == path => f })
    def openAt(path: Path, line: Option[Int]): Boolean = source(path).exists { f =>
      openFile(f)
      val opened = currentFile == f
      if opened then line.foreach { n =>
        val row = (n - 1).max(0).min(codeArea.getParagraphs.size() - 1)
        imports.reveal(row)
        codeArea.moveTo(row,0)
        codeArea.showParagraphAtCenter(row)
      }
      opened
    }
    def buffer(path: Path): Option[String] = source(path).filter(_ == currentFile).map(_ => codeArea.getText)
    def replace(path: Path, before: String, after: String): Either[String,Unit] =
      if !openAt(path,None) then Left("The file is no longer available.")
      else
        val text = codeArea.getText
        val start = text.indexOf(before)
        if start < 0 then Left("The code changed since the answer was written. Ask again.")
        else if text.indexOf(before,start + 1) >= 0 then Left("The fragment appears more than once in this file. Ask again.")
        else
          codeArea.replaceText(start,start + before.length,after)
          codeArea.moveTo(start)
          codeArea.requestFollowCaret()
          Right(())
    def codeAllowed: Boolean = state.aiCodeAccess.get()
    def askAi(title: String, prompt: String)(done: String => Unit): Unit = askReviewAi(title,prompt)(done)

  private def askReviewAi(title: String, prompt: String)(done: String => Unit): Unit =
    if activeAi.nonEmpty then setStatus("Wait for a response or press Stop")
    else
      val provider = state.provider.get()
      showAi()
      providerAction(provider) match
        case None => appendChat("error",provider + " is not available. Choose another provider in the assistant.")
        case Some(request) =>
          appendChat("user",title)
          val pending = appendChat("pending",provider + " is reading the comment…")
          def finish(): Unit =
            activeAi = None
            sendButton.setDisable(false)
            stopAiButton.setDisable(true)
            chatMessages.getChildren.remove(pending)
          sendButton.setDisable(true)
          stopAiButton.setDisable(false)
          setStatus(provider + " · request running")
          try
            val running = request(prompt)
            activeAi = Some(running)
            running.result.whenComplete((result,error) => Platform.runLater(() =>
              finish()
              if error != null then appendChat("error",Option(error.getMessage).getOrElse(error.toString))
              else if result.cancelled then appendChat("system","Request cancelled.")
              else if result.timedOut then appendChat("error","No answer within the time limit.")
              else if result.exitCode != 0 || result.stdout.isBlank then appendChat("error",s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
              else
                setStatus(provider + " · response received")
                val (prose,edit) = ReviewAi.parse(result.stdout)
                appendChat("assistant",if prose.nonEmpty then prose else if edit.nonEmpty then "Suggested a change. Review it before applying." else result.stdout.trim)
                done(result.stdout)
            ))
          catch case error: Exception =>
            finish()
            appendChat("error",Option(error.getMessage).getOrElse(error.toString))

  /** Rereads the folder after Git changed it and restores the open tabs. */
  private def reloadProject(after: () => Unit = () => (), moved: String => String = identity): Unit = project.foreach { p =>
    val names = editorTabs.getTabs.asScala.map(tab => moved(tab.getUserData.asInstanceOf[SourceFile].name)).toVector
    val active = moved(currentFile.name)
    val line = codeArea.getCurrentParagraph
    val side = sideMode
    codeArea.setDisable(true)
    CompletableFuture.supplyAsync(() => Project.scan(p.root)).whenComplete((loaded,error) => Platform.runLater(() =>
      codeArea.setDisable(false)
      if error != null then setStatus("Unable to reload " + p.root)
      else if project.contains(p) then
        switchProject(Some(loaded),settled = true)
        showSide(side)
        val byName = files.map(f => f.name -> f).toMap
        // Also a file that is not code is opened again.
        def again(name: String) = byName.get(name).orElse(project.flatMap(open => open.at(open.root.resolve(name)).toOption))
        names.flatMap(again).foreach(openFile)
        again(active).foreach { f =>
          openFile(f)
          val row = line.min(codeArea.getParagraphs.size() - 1)
          codeArea.moveTo(row,0)
          codeArea.requestFollowCaret()
        }
        after()
    ))
  }

  /** Programs that know a language exactly. */
  private lazy val trust = ProjectTrust(preferences.node("trust"))
  private var nodes = Vector.empty[NodeProject]
  private lazy val sharedTypeScript = TypeScript.shared()
  private lazy val help: CodeHelp = CodeHelp(new CodeHelp.Ide:
    def root: Option[Path] = project.map(_.root)
    def path: Option[Path] = project.flatMap(_.paths.get(currentFile))
    def text: String = codeArea.getText
    def program(file: Path): Option[HelpProgram] =
      if state.mode == PerformanceMode.Notepad || !state.languageEnabled(currentFile.language) then None
      else if currentFile.language == Language.JavaScript || currentFile.language == Language.TypeScript then
        val choice = TypeScript.choose(NodeProject.of(nodes, file), sharedTypeScript)
        val at = root.getOrElse(file.getParent)
        choice match
          case TypeScript.Choice.Own(folder, version) => Some(HelpProgram(folder.toString, "TypeScript " + version, true, () => TypeScript.start(choice, at)))
          case TypeScript.Choice.Shared(program) => Some(HelpProgram(program, "TypeScript", false, () => TypeScript.start(choice, at)))
          case TypeScript.Choice.Missing => None
      else if currentFile.language == Language.Python && root.nonEmpty then PythonHelp.server(root.get, trust.trusted(root.get))
      else if (currentFile.language == Language.Java || currentFile.language == Language.Kotlin) && root.nonEmpty then JvmHelp.server(currentFile.language, root.get)
      else if currentFile.language == Language.CSharp && dotnet.exists(_.of(file).nonEmpty) then
        val at = root.getOrElse(file.getParent)
        sharpServer.map((title, command) => HelpProgram("csharp", title, true, () => Dotnet.startServer(at, command)))
      else None
    def problems(found: Vector[ServerProblem]): Unit =
      exactProblems = Some(found.filter(_.serious))
      showProblems()
      refreshHint()
    def status(text: String): Unit = setStatus(text), trust)
  private var dotnet = Option.empty[Dotnet]
  private var sharpServer = Option.empty[(String, Vector[String])]
  /** Reads package.json and the .NET projects again: another program may have changed them. */
  private def readNodes(after: () => Unit = () => ()): Unit = project.foreach { open =>
    CompletableFuture.supplyAsync(() => { sharedTypeScript; (NodeProject.find(open.root), Dotnet.find(open.root), Dotnet.server) }).thenAccept((found, sharp, server) => Platform.runLater(() => if project.contains(open) then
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
      showNotice()))
  }

  private lazy val nodePanel: NodePanel = NodePanel(ui, new NodePanel.Ide:
    private def inner(project: NodeProject): String = ForgeIde.this.project.fold("")(_.root.relativize(project.folder).toString.replace('\\', '/'))
    def shown(project: NodeProject): String = project.name + (if inner(project).isEmpty then "" else "  ·  " + inner(project))
    def shownFolder(project: NodeProject): String = if inner(project).isEmpty then "" else inner(project) + "/"
    def suffix(project: NodeProject): String = if inner(project).isEmpty then "" else "  ·  " + inner(project)
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
      saveOpened()
      runs.runTool(name, folder, Vector(command))(done)
    def browse(url: String): Unit = getHostServices.showDocument(url)
    def status(text: String): Unit = setStatus(text)
    def reload(): Unit = readNodes()
    def packagesChanged(): Unit =
      ForgeIde.this.help.close()
      readNodes()
    def filesChanged(open: Option[String]): Unit = reloadProject(() => open.flatMap(name => files.find(_.name == name)).foreach(openFile))
    def settle(work: () => Unit): Unit = if bridge.settleEdits() then work()
    def create(path: String, text: String): Unit = newFile(path, text)
    def help(project: NodeProject): (String, Boolean, Boolean) = TypeScript.choose(Some(project), sharedTypeScript) match
      case TypeScript.Choice.Own(_, version) => (s"TypeScript $version of this project" + (if Checks.linted(project.folder) then " and ESLint" else ""), ForgeIde.this.project.exists(open => trust.trusted(open.root)), false)
      case TypeScript.Choice.Shared(_) => ("TypeScript of this computer", true, true)
      case TypeScript.Choice.Missing => ("They need TypeScript, also for JavaScript", false, true)
    def setHelp(on: Boolean): Unit = trustProject(on)
    def check(project: NodeProject): Unit = checkProject(project)
    def debug(project: NodeProject, arguments: Vector[String]): Unit = debugProgram(arguments, project.folder)
    def test(project: NodeProject): Unit = runTests(Some(project), None)
    def newProject(): Unit = createProject())

  private lazy val dotnetPanel: DotnetPanel = DotnetPanel(ui, new DotnetPanel.Ide:
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
      saveOpened()
      runs.runTool(name, folder, Vector(command))(done)
    def start(project: DotnetProject): Unit = startDotnet(project)
    def build(project: Option[DotnetProject]): Unit = buildDotnet(project)
    def test(project: Option[DotnetProject]): Unit = testDotnet(project, None)
    def browse(url: String): Unit = getHostServices.showDocument(url)
    def status(text: String): Unit = setStatus(text)
    def reload(): Unit = readNodes()
    def changed(): Unit =
      ForgeIde.this.help.close()
      readNodes()
    def help: Option[(String, Boolean)] = sharpServer.map(found => found._1 -> project.exists(open => trust.trusted(open.root)))
    def setHelp(on: Boolean): Unit = trustProject(on)
    def newProject(): Unit = createProject())
  private def startDotnet(project: DotnetProject): Unit =
    saveOpened()
    runs.runTool("dotnet run  ·  " + project.name, project.folder, Vector(Vector("dotnet", "run", "--project", project.file.toString)))(_ => ())
  private def buildDotnet(only: Option[DotnetProject]): Unit = dotnet.foreach { all =>
    val target = only.map(_.file).orElse(all.whole)
    // Without a solution every project is built by itself.
    val targets = target.fold(all.projects.map(_.file))(Vector(_))
    runChecks(targets.map(file => ".NET" -> Vector("dotnet", "build", file.toString)), all.root, Dotnet.environment)((_, result) => Dotnet.problems(all.root, result.all))
  }
  private def testDotnet(only: Option[DotnetProject], file: Option[Path]): Unit = dotnet.foreach { all =>
    val target = only.orElse(file.flatMap(all.of)).map(_.file).orElse(all.whole).orElse(all.projects.find(_.tests).map(_.file))
    if !all.projects.exists(_.tests) then setStatus("No project with tests in this folder")
    else target.foreach { place =>
      saveOpened()
      showConsole("Tests")
      tests.run(() => Dotnet.tests(all, place, file, None))
    }
  }
  private def trustProject(on: Boolean): Unit = project.foreach { open =>
    trust.set(open.root, on)
    help.restart()
    if !on then
      exactProblems = None
      lintProblems = Vector.empty
      showProblems()
    showNotice()
  }

  /** Commands read the files on the disk, so open changes are saved first. */
  private def saveOpened(): Unit = project.foreach(_.modified.foreach(saveFile(_)))

  private var checking = Option.empty[ToolRun]
  /** What a check of the whole project found. It stays until the next one. */
  private var projectProblems = Vector.empty[Diagnostic]
  /** What the code analyzer found. It stays until it looks again. */
  private var analyzerProblems = Vector.empty[Diagnostic]
  private def checkProject(node: NodeProject): Unit =
    runChecks(Checks.commands(node), node.folder)((name, result) => if name == "ESLint" then Checks.eslint(node.folder, result.output) else Checks.compiler(project.fold(node.folder)(_.root), node.folder, result.all))
  private def runChecks(commands: Vector[(String, Vector[String])], folder: Path, environment: Map[String, String] = Map.empty)(read: (String, ToolRun.Result) => Vector[Diagnostic]): Unit =
    if checking.nonEmpty then setStatus("A check is running already")
    else if commands.isEmpty then setStatus("This project has nothing to check with")
    else
      saveOpened()
      showConsole("Problems")
      setStatus("Checking with " + commands.map(_._1).mkString(" and ") + "…")
      val base = project.map(_.root)
      Try(commands.map((name, command) => name -> ToolRun(command, folder, environment = environment))).fold(error => setStatus(Option(error.getMessage).getOrElse(error.toString)), tools =>
        checking = tools.headOption.map(_._2)
        InBackground(tools.map((name, tool) => (name, tool.result()))) { outcome =>
          checking = None
          if project.map(_.root) == base then outcome.fold(error => setStatus("The check did not finish: " + error.getMessage), results =>
            projectProblems = results.flatMap(read(_, _)).distinct
            showProblems()
            val silent = results.filter((name, result) => result.exit != 0 && read(name, result).isEmpty)
            silent.headOption match
              case Some((name, result)) =>
                appendTerminal(result.all.takeRight(8000))
                showConsole("Output")
                setStatus(name + " could not check the project")
              case None => setStatus(if projectProblems.isEmpty then "The project has no problems" else s"${projectProblems.size} problems in the project"))
        })

  private lazy val tests: TestPanel = TestPanel(new TestPanel.Ide:
    def runAll(): Unit = runTests(None, None)
    def runFile(): Unit = runTests(None, project.flatMap(_.paths.get(currentFile)))
    def runCoverage(): Unit = runTests(None, None, coverage = true)
    def covered(files: Map[Path, FileCoverage]): Unit =
      coverage = files.map((file, found) => real(file) -> (found, Try(Files.readString(file).replace("\r\n", "\n")).getOrElse("")))
      drawGutter()
    def open(file: Path, line: Option[Int]): Unit = if !bridge.openAt(Try(file.toRealPath()).getOrElse(file), line) then setStatus("This file is outside of the project")
    def shown(file: Path): String = project.map(_.root).filter(file.startsWith).fold(file.getFileName.toString)(_.relativize(file).toString.replace('\\', '/'))
    def status(text: String): Unit = setStatus(text))
  private lazy val testsTab = Tab("Tests", tests.pane)
  /** What the last run with coverage found, with the text of each file as it was then. */
  private var coverage = Map.empty[Path, (FileCoverage, String)]
  private var coverageDrawn = Option.empty[FileCoverage]
  private def real(file: Path): Path = Try(file.toRealPath()).getOrElse(file)
  /** Nothing for a file that was changed after the run: its line numbers mean other lines now. */
  private def coverageHere: Option[FileCoverage] = if coverage.isEmpty then None else
    project.flatMap(_.paths.get(currentFile)).flatMap(path => coverage.get(real(path))).filter(_._2 == codeArea.getText).map(_._1)
  /** pytest counts lines with coverage.py, which the project may not have yet. */
  private def withCoveragePy(folder: Path)(then_ : () => Unit): Unit =
    val python = PythonHome.of(folder)
    InBackground(ToolRun(Vector(python, "-c", "import coverage"), folder).result().exit == 0) {
      case scala.util.Success(true) => then_()
      case _ if !Files.isExecutable(PythonHome.inside(folder)) => setStatus("Coverage needs the package coverage. Make .venv in the project and install it there")
      case _ =>
        val ask = Alert(Alert.AlertType.CONFIRMATION, "Coverage of Python needs the package coverage. Install it into .venv of this project (pip install coverage)?", ButtonType.OK, ButtonType.CANCEL)
        ask.setHeaderText("Install coverage?")
        ask.initOwner(root.getScene.getWindow)
        if ask.showAndWait().filter(_ == ButtonType.OK).isPresent then
          runs.runTool("Install coverage", folder, Vector(Vector(python, "-m", "pip", "install", "coverage")))(ok => if ok then
            // The installation showed Services; the tests show in their own tab.
            showConsole("Tests")
            then_()
          else setStatus("coverage was not installed. Services shows why"))
    }
  /** All tests of a project, or those of one file. */
  private def runTests(wanted: Option[NodeProject], file: Option[Path], name: Option[String] = None, coverage: Boolean = false): Unit =
    val open = file.orElse(project.flatMap(_.paths.get(currentFile)))
    val node = wanted.orElse(open.flatMap(NodeProject.of(nodes, _))).orElse(nodes.headOption)
    // Java, Kotlin and Python: by the file in front, or when the project has no tests of another kind.
    val own = open.exists(path => Vector(".java", ".kt", ".py").exists(path.toString.endsWith))
    val other = Option.when(wanted.isEmpty && (own || node.isEmpty && dotnet.isEmpty))(project.flatMap(found => ProjectTests.find(found.root, open).map(found.root -> _))).flatten
    if other.nonEmpty then
      val (root, (kind, folder)) = other.get
      saveOpened()
      showConsole("Tests")
      def start() = tests.run(() => ProjectTests.plan(root, kind, folder, file, coverage))
      if coverage && kind == ProjectTests.Kind.Pytest then withCoveragePy(folder)(() => start()) else start()
      return
    if coverage then
      setStatus("Coverage works for Java and Kotlin (Maven, Gradle) and for Python (pytest)")
      return
    val sharp = wanted.isEmpty && dotnet.nonEmpty && (open.exists(_.toString.endsWith(".cs")) || nodes.isEmpty)
    if file.nonEmpty && !file.exists(path => Tests.file(path.toString.replace('\\', '/'))) then setStatus(if sharp then "This file has no tests. Their names end with Tests.cs" else "This file has no tests. Their names end with .test or .spec")
    else if sharp then testDotnet(None, file)
    else node match
      case None => setStatus("Open a project with tests first")
      case Some(found) =>
        saveOpened()
        showConsole("Tests")
        tests.run(() => Tests.plan(found, file, name))

  /** The window for a new project; it opens as soon as it is ready. */
  private def createProject(): Unit =
    val folder = project.flatMap(open => Option(open.root.getParent)).getOrElse(Path.of(sys.props("user.home")))
    val programs = Vector("dotnet" -> Need.dotnet, "npx" -> Need.node, "npm" -> Need.node, PythonHome.name -> Need.python, "gradle" -> Need.gradle, "scala-cli" -> Need.scala, "go" -> Need.go, "cargo" -> Need.rust, "cmake" -> Need.cmake, "swift" -> Need.swift)
    NewProject.open(ui, Starter.all, state.starter.get(), folder, programs.toMap.view.mapValues(need => need.title -> need.site).toMap.get, url => getHostServices.showDocument(url)) { (starter, parent, made) =>
      val name = made.getFileName.toString
      runs.runTool("New project " + name, if starter.inside then made else parent, starter.commands(name))(ok =>
        if ok && Files.isDirectory(made) then openProject(made) else setStatus("The project was not created. Services shows why"))
    }

  /** Goes round the files that belong together: the class, its page, its styles, its tests. */
  private def openRelated(): Unit = RelatedFiles.of(currentFile.name, files.map(_.name)) match
    case Vector() => setStatus("No related files beside this one")
    case Vector(one) => files.find(_.name == one).foreach(openFile)
    case many =>
      imports.choose("Related files", many.map(_.split('/').last))(index => files.find(_.name == many(index)).foreach(openFile))
      imports.answer()

  private def switchProject(next: Option[Project], settled: Boolean = false): Unit =
    if !settled && !confirmChanges(project.toVector.flatMap(_.modified)) then return
    help.close()
    if next.map(_.root) != project.map(_.root) then
      nodes = Vector.empty
      dotnet = None
      projectProblems = Vector.empty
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
    spring = None
    next.foreach(_.remember = LocalHistory.usual.keep(_, _))
    showDebugger()
    imports.readProject(next)
    readNodes()
    access.refresh()
    next.foreach(p => recent.touch(p.root))
    projectPathInput.setText(next.map(_.root.toString).getOrElse(sys.props("user.dir")))
    projectButton.setText(projectName)
    projectButton.setTooltip(Tooltip(next.map(_.root.toString).getOrElse("Open a project")))
    root.getScene.getWindow.asInstanceOf[Stage].setTitle("aivrelon — " + projectName)
    currentFile = SourceFile("No file",Language.Text,"")
    codeArea.setEditable(false)
    updatingEditor = true
    codeArea.clear()
    codeArea.getUndoManager.forgetHistory()
    updatingEditor = false
    search.clear()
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
      case Language.Text => 3
      case Language.Json | Language.Html | Language.Css => 2
      case _ => if file.name.contains(".config.") then 1 else if file.name.endsWith("Program.cs") then -1 else 0
    // While the last session is restored, its own tabs are opened instead of one file.
    if restoring.isEmpty then enabled.minByOption(rank).foreach(openFile)
    if enabled.isEmpty then setStatus("No supported files in " + projectName)
    else if next.exists(_.truncated) then setStatus("The project is very large: search and analysis see the first 20,000 files")

  private def projectMenu(): Unit =
    val menu = projectButton.getItems
    menu.clear()
    def item(title: String)(doIt: => Unit): MenuItem =
      val it = MenuItem(title)
      it.setMnemonicParsing(false)
      it.setOnAction(_ => doIt)
      menu.add(it)
      it
    item(if PlatformTools.mac then "Open folder…    ⌘O" else "Open folder…    Ctrl+O")(chooseProject())
    item(if PlatformTools.mac then "Save file           ⌘S" else "Save file           Ctrl+S")(saveFile(currentFile, asked = true)).setDisable(project.isEmpty || editorTabs.getTabs.isEmpty)
    item("New project…")(createProject())
    item("Clone repository…")(vcs.cloneDialog())
    item("Reload folder")(project.foreach(p => openProject(p.root,true))).setDisable(project.isEmpty)
    menu.add(SeparatorMenuItem())
    item("Recent projects")(()).setDisable(true)
    val paths = recent.entries
    if paths.isEmpty then item("No recent folders")(()).setDisable(true)
    paths.foreach { dir =>
      val name = Option(dir.getFileName).fold("/ ")(_.toString)
      item((if project.exists(_.root == dir) then "✓  " else "") + name + "    ·    " + dir.toString.replace(sys.props("user.home"),"~"))(openProject(dir))
    }
    menu.add(SeparatorMenuItem())
    item("Clear recent projects") {
      recent.clear()
      refreshMenu()
    }.setDisable(paths.isEmpty)
    item("aivrelon-demo")(switchProject(None)).setDisable(project.isEmpty)

  private def chooseProject(): Unit =
    if !projectButton.isDisabled then
      val chooser = DirectoryChooser()
      chooser.setTitle("Open project folder")
      Option(chooser.showDialog(root.getScene.getWindow)).foreach(dir => openProject(dir.toPath))

  private var currentFile = DemoData.files.head
  private var updatingEditor = false
  private var generation = 0L
  private var diagnostics = Vector.empty[Diagnostic]
  private var selectedCode = Option.empty[String]
  private var sideMode = "project"
  private var activeAi: Option[AiRequest] = None
  private var activeVoice: Option[CliExecution] = None
  private var debugTimeline: Timeline = scala.compiletime.uninitialized
  private lazy val docks = Docks(root, sideContent, rightPanel, bottomTabs, preferences)
  private lazy val runs = RunPanel(ui, preferences, () => showRuns(), setStatus, dir => recent.touch(dir), url => getHostServices.showDocument(url))
  private lazy val servicesTab = Tab("Services",runs.pane)
  private lazy val vcs: GitPanel = GitPanel(ui,() => project.map(_.root),preferences.node("vcs"),bridge)
  private lazy val reviews = PullPanel(ui,vcs,bridge)
  private lazy val pullsTab = Tab("Pull requests",reviews.pane)
  private lazy val gitTab = Tab("Git",vcs.console)

  private def showRuns(): Unit =
    showConsole(servicesTab.getText)
    docks.reveal()

  private var settingsStage: Stage = scala.compiletime.uninitialized
  private var predicted = Option.empty[String]
  private var systemDark = false
  private val themeWatcher = Executors.newSingleThreadScheduledExecutor(r =>
    val thread = new Thread(r, "forge-system-theme")
    thread.setDaemon(true)
    thread
  )

  private var root = BorderPane()
  private val search = TextField()
  private val cursor = Label()
  private val language = Label()
  private val welcome = VBox(14)
  private val related = VBox(6)
  private val diagnosticSummary = Button()
  private val workspace = BorderPane()
  private val outline = VBox(1)
  private val outlineToggle = Button("⌄   Outline")
  private val navRail = VBox()
  private val sideContent = VBox()
  private val fileTree = TreeView[String]()
  private val editorTabs = TabPane()
  private val codeArea = EditorArea()
  private val breadcrumb = Label()
  private val predictionLabel = Label()
  private val rightPanel = VBox()
  private val providerCombo = ComboBox[String]()
  private val cliStatus = Label("CLI not checked")
  private val chatMessages = VBox()
  private val chatScroll = ScrollPane()
  private val aiInput = TextArea()
  private val sendButton = Button("Send")
  private val stopAiButton = Button("Stop")
  private val appIcon = javafx.beans.property.SimpleObjectProperty[javafx.scene.image.Image]()
  private var iconLook: Option[AppIcon.Look] = None
  private val iconPause = javafx.animation.PauseTransition(javafx.util.Duration.millis(400))
  private val iconWorker = java.util.concurrent.Executors.newSingleThreadExecutor(r =>
    val thread = Thread(r, "app-icon")
    thread.setDaemon(true)
    thread)
  private val aiInputHint = "Ask about your code…"
  private val voiceButton = Button("Voice")
  private val bottomTabs = TabPane()
  private var consoleTabs = Vector.empty[Tab]
  private var calledTabs = Set.empty[String]
  /** Shows the tabs of the setup and those that were called for. */
  private def refreshTabs(): Unit =
    val wanted = consoleTabs.filter(tab => state.tabs.get()(tab.getText) || calledTabs(tab.getText))
    val shown = bottomTabs.getTabs
    shown.removeIf(tab => !wanted.contains(tab))
    wanted.zipWithIndex.foreach((tab, index) => if !shown.contains(tab) then shown.add(index, tab))
  private val terminalOutput = TextArea()
  private val terminalInput = TextField()
  private val debugOutput = TextArea()
  private val debugStateLabel = Label("IDLE")
  private val debugPauseButton = Button("Pause")
  private val debugStepButton = Button("Step")
  private val debugStopButton = Button("Stop")
  private val variableRows = FXCollections.observableArrayList[VariableRow]()
  private val problemsList = ListView[Diagnostic]()
  private val logsOutput = TextArea()
  private val metricsLabel = Label()
  private val statusLabel = Label()
  private val buildToolCombo = ComboBox[BuildTool]()
  private val buildTaskCombo = ComboBox[BuildTask]()
  private val pythonFrameworkCombo = ComboBox[PythonFramework]()
  private val projectPathInput = TextField(System.getProperty("user.dir"))
  private var customTheme: Option[ThemeDefinition] = None
  private var active = ActivePlugins.none
  private var installedPlugins = Vector.empty[InstalledPlugin]
  private val panelViews = mutable.Map.empty[String, PluginPanelView]
  /** Grows with every change of the text, so a script cannot overwrite newer typing. */
  private var textVersion = 0
  private var editingPlugin = Option.empty[String]
  private var changedBy = Option.empty[String]
  private val changePause = javafx.animation.PauseTransition(Duration.millis(400))
  private val selectionPause = javafx.animation.PauseTransition(Duration.millis(300))
  private var pluginKeys = Vector.empty[KeyCombination]
  private var pluginEntries = Vector.empty[MenuItem]
  private var refreshThemeList: () => Unit = () => ()
  private val pluginTools = HBox(5)
  private val moduleTools = HBox(5)
  private val moduleStatus = HBox(10)
  private val fileFormat = label("", "small")
  /** What Tab writes and how lines end, as `.editorconfig` and the file on disk say. */
  private def showFormat(file: SourceFile): Unit =
    val path = project.flatMap(_.paths.get(file))
    val config = path.fold(EditorConfig())(EditorConfig.of(_))
    val indent = config.indent.filter(_ != "\t").fold("Tab")(unit => "Spaces " + unit.length)
    val ends = config.endOfLine.getOrElse(if file.code.contains("\r\n") || path.exists(EditorConfig.windowsLines(_)) then "\r\n" else "\n")
    fileFormat.setText(s"    $indent      UTF-8      ${if ends == "\r\n" then "CRLF" else "LF"}   ")
  private val editorArea = StackPane()
  private val modulePanels = mutable.LinkedHashMap.empty[String, (PluginManifest, Path, String, javafx.scene.Node)]
  private var moduleSyntax = Map.empty[String, Vector[(java.util.regex.Pattern, String)]]
  private lazy val startGuard = StartGuard(PluginStore.defaultRoot.resolveSibling("starting"))
  private val startPause = javafx.animation.PauseTransition(Duration.seconds(10))
  /** The last start ended early, so plugins with full access wait for the user. */
  private var careful = false
  private val pluginChips = FlowPane(6, 6)
  private val commandResults = VBox(2)
  private var themeGeneration: Option[AiRequest] = None
  private var activeBuild: Option[CliExecution] = None
  private var activeJvmProbe: Option[CliExecution] = None
  private var activeDownload: Option[CliExecution] = None
  private var downloadRunning = false
  private var downloadCancelled = false
  /** True while a background operation changes files on disk: the editor and its commands wait. */
  private var editorLocked = false
  private val memoryHistory = MemoryHistory()
  private val targetPidInput = TextField()
  private val jvmList = ListView[JvmProgram]()
  private val jvmDiagnosticsOutput = TextArea()
  private val diagnosticsWatcher = Executors.newSingleThreadScheduledExecutor(r =>
    val thread = new Thread(r, "forge-memory-monitor")
    thread.setDaemon(true)
    thread
  )

  /** The first argument that is an existing folder, as another window of this program is started with one. */
  private def startFolder: Option[Path] =
    Option(getParameters).toVector.flatMap(_.getRaw.asScala).flatMap(raw => Try(Path.of(raw)).toOption).find(Files.isDirectory(_))

  override def start(stage: Stage): Unit =
    systemDark = SystemTheme.isDark()
    loadPreferences()
    val installed = Try { pluginStore.recover(); pluginStore.list }
    installed.foreach(found => active = ActivePlugins.from(found))
    root = BorderPane()
    root.getStyleClass.addAll("root","app-root")
    if PlatformTools.mac then
      // A preview of JavaFX, which it marks as deprecated until it is final.
      stage.initStyle(StageStyle.EXTENDED: @nowarn("cat=deprecation"))
      HeaderBar.setPrefButtonHeight(stage, 52)
    root.setTop(createTopBar())
    root.setLeft(createWorkspaceNavigation())
    root.setCenter(workspace)
    workspace.setCenter(createEditor())
    createAiPanel()
    workspace.setRight(docks.assistant)
    root.setBottom(createBottomPanel())
    val bounds = javafx.stage.Screen.getPrimary.getVisualBounds
    val scene = Scene(root, math.min(1450, bounds.getWidth - 40), math.min(920, bounds.getHeight - 38))
    scene.getStylesheets.add(getClass.getResource("/styles.css").toExternalForm)
    appIcon.addListener((_, _, image) => stage.getIcons.setAll(image))
    if appIcon.get() != null then stage.getIcons.setAll(appIcon.get())
    stage.setTitle("aivrelon — aivrelon-demo")
    // Tiling window managers give narrow windows.
    stage.setMinWidth(if PlatformTools.linux then 800 else 1100)
    stage.setMinHeight(700)
    stage.setScene(scene)
    // On a Mac the keys belong to the menu at the top of the screen. Elsewhere there is no such menu.
    if !PlatformTools.mac then scene.addEventFilter(KeyEvent.KEY_PRESSED, event =>
      if Keymap.run(menus.flatMap(_._2), event, menuKeys.allows, otherWindow.isEmpty) then event.consume())
    stage.setOnCloseRequest(e =>
      if confirmChanges(project.toVector.flatMap(_.modified)) then shutdown()
      else e.consume()
    )
    applyTheme()
    stage.show()
    docks.settle()
    ServerProcess.report = (program, words) => Platform.runLater(() => appendLog("SERVER", Path.of(program).getFileName.toString + " ended:\n" + words))
    // Files made or removed by other programs meanwhile are seen on coming back.
    stage.focusedProperty().addListener((_, _, focused) => if focused && project.nonEmpty then
      vcs.refresh()
      if search.getText.isEmpty then refreshFileTree())
    themeWatcher.scheduleWithFixedDelay(() =>
      val dark = SystemTheme.isDark()
      if dark != systemDark && state.theme.get() == "System" then Platform.runLater(() =>
        systemDark = dark
        applyAppearance()
      )
    , 15, 15, TimeUnit.SECONDS)
    diagnosticsWatcher.scheduleWithFixedDelay(() => memoryHistory.record(), 0, 2, TimeUnit.SECONDS)
    val fromStudio = PluginTry.default
    diagnosticsWatcher.execute(() => Option(System.getProperty("jpackage.app-path")).foreach(path => Try(fromStudio.installedAt(Path.of(path)))))
    diagnosticsWatcher.scheduleWithFixedDelay(() => Try(fromStudio.take()).foreach(_.foreach(folder =>
      Platform.runLater(() => plugins.tryOut(folder)))), 1, 1, TimeUnit.SECONDS)

    configureEditor()
    configureTerminal()
    refreshMenu()
    // Errors in the listeners and buttons of a plugin arrive here.
    val fallback = Thread.currentThread().getUncaughtExceptionHandler
    Thread.currentThread().setUncaughtExceptionHandler((thread, error) => modules.owner(error) match
      case Some(id) => modules.stumble(id, error)
      case None => fallback.uncaughtException(thread, error))
    careful = startGuard.failedBefore && installed.toOption.exists(_.exists(resting))
    startGuard.done()
    startPause.setOnFinished(_ => startGuard.done())
    // The window was closed by force while this plugin held it.
    Option(preferences.get("hungPlugin", null)).foreach { id =>
      preferences.remove("hungPlugin")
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
        val chosen = treeFiles.get(item).orElse(treePaths.get(item).flatMap(path => project.flatMap(_.at(path) match
          case Right(file) => Some(file)
          case Left(reason) =>
            setStatus(reason)
            None)))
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
          available.slice(1,3).foreach(openFile)
          available.headOption.foreach(openFile)
    renderDebug()
    updateMetrics()
    Platform.runLater(() =>
      appendTerminal("aivrelon shell · type 'help' · JVM " + System.getProperty("java.version"))
      appendLog("INFO", "aivrelon initialized · native JavaFX · JDK 25")
      setStatus("Ready · " + currentFile.name)
      if preferences.get("setup.asked", "yes") == "no" then setup.welcome()
      Option(getParameters).flatMap(_.getRaw.asScala.headOption).filter(_.toLowerCase.endsWith(".aivplugin")).map(Path.of(_))
        .filter(Files.isRegularFile(_)).foreach(plugins.offer)
      if careful && installedPlugins.exists(resting) then
        setStatus("aivrelon did not finish its last start, so plugins with full access are resting. See Settings → Plugins.")
    )

  override def stop(): Unit = shutdown()

  private def icon(key: String): SVGPath = Ui.icon(key)

  private def createTopBar(): Region =
    projectButton.setOnShowing(_ => projectMenu())
    projectButton.getStyleClass.add("project-switch")
    projectButton.setTooltip(Tooltip(if PlatformTools.mac then "Open a project · ⌘O" else "Open a project · Ctrl+O"))
    val logo = new javafx.scene.image.ImageView()
    logo.imageProperty().bind(appIcon)
    logo.setSmooth(true)
    logo.setFitWidth(36)
    logo.setFitHeight(36)
    val brand = HBox(4,logo,projectButton)
    brand.setAlignment(Pos.CENTER_LEFT)
    val performance = ComboBox[String](FXCollections.observableArrayList(PerformanceMode.values.map(_.title)*))
    performance.setValue(state.mode.title)
    performance.valueProperty().bindBidirectional(state.performance)
    performance.getStyleClass.add("mode-select")
    search.textProperty().addListener((_, _, _) => if sideMode != "project" then showSide("project"))
    search.setPromptText(if PlatformTools.mac then "Search files     ⌘ K" else "Search files     Ctrl K")
    search.getStyleClass.add("search-field")
    search.setOnAction(_ =>
      files.find(f => state.languageEnabled(f.language) && f.name.toLowerCase.contains(search.getText.toLowerCase)) match
        case Some(file) =>
          openFile(file)
          codeArea.requestFocus()
        case None => matchingSymbols.headOption.map(openSymbol).getOrElse(active.find(search.getText).headOption.foreach(runFound))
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
    val actions = HBox(5, performance, runs.target, tool("Run selected target", "run", () => runs.run(runCurrentFile())),
      tool("Debug", "debug", () => startDebug()),
      tool("Toggle console", "terminal", () =>
        bottomTabs.setVisible(!bottomTabs.isVisible)
      ), pluginTools, moduleTools, tool("Configure", "settings", () => openConstructor()))
    actions.setAlignment(Pos.CENTER_RIGHT)
    val top: Region =
      if PlatformTools.mac then HeaderBar(brand, search, actions): @nowarn("cat=deprecation")
      else
        val bar = HBox(10,brand,spacerHBox(),search,spacerHBox(),actions)
        bar.setAlignment(Pos.CENTER_LEFT)
        bar
    top.getStyleClass.add("topbar")
    top

  private def createWorkspaceNavigation(): HBox =
    navRail.getStyleClass.add("nav-rail")
    navRail.setAlignment(Pos.TOP_CENTER)
    sideContent.getStyleClass.addAll("side-content", "glass-panel")
    val container = HBox(navRail, sideContent, docks.projectGrip)
    container.getStyleClass.add("workspace-navigation")
    container

  private def refreshNavigation(): Unit =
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
    navRail.getChildren.addAll(spacer, navButton("Modules & Settings", "settings", false, () => openConstructor()))
    if (sideMode == "database" && !state.databaseEnabled.get()) || (sideMode == "docker" && !state.dockerEnabled.get()) then showSide("project")
    else if sideMode.startsWith(panelPrefix) && panelNode(sideMode).isEmpty then showSide("project")
    // Moving the panel out and back would take the cursor out of its fields.
    else if !sideMode.startsWith(panelPrefix) then showSide(sideMode)
    else sideButtons.get(sideMode).foreach(_.getStyleClass.add("selected"))

  private val sideButtons = mutable.Map.empty[String,Button]
  private def sideButton(tooltip: String, key: String): Unit =
    val b = navButton(tooltip, key, false, () => {
      // Asking for a panel while only the editor is shown brings the side panel back.
      showSidePanel(true)
      showSide(key)
    })
    sideButtons(key) = b
    navRail.getChildren.add(b)

  private def navButton(tooltip: String, glyph: String, selected: Boolean, action: () => Unit): Button =
    val result = button("", if selected then "nav-button selected" else "nav-button", action)
    result.setGraphic(icon(glyph))
    result.setTooltip(Tooltip(UiText(tooltip)))
    result.setAccessibleText(UiText(tooltip))
    result

  private def showSide(mode: String): Unit =
    sideMode = mode
    sideButtons.foreach((key,b) =>
      b.getStyleClass.remove("selected")
      if key == mode then b.getStyleClass.add("selected")
    )
    sideContent.getChildren.clear()
    mode match
      case "vcs" =>
        sideContent.getChildren.add(vcs.side)
        vcs.refresh()
      case "database" => sideContent.getChildren.add(databases.view())
      case "docker" => sideContent.getChildren.add(containers.view())
      case key if key.startsWith(panelPrefix) => panelNode(key).foreach(sideContent.getChildren.add(_))
      case "build" => sideContent.getChildren.add(buildView())
      case "node" =>
        nodePanel.show(nodes)
        sideContent.getChildren.add(nodePanel.pane)
      case "dotnet" =>
        dotnetPanel.show(dotnet)
        sideContent.getChildren.add(dotnetPanel.pane)
      case _ => sideContent.getChildren.add(projectView())

  private def projectView(): VBox =
    val header = Ui.paneHeader("Project",Ui.iconButton("Open folder","folder")(chooseProject()),
      Ui.iconButton("Reload folder","refresh")(project.foreach(p => openProject(p.root,true))))
    outlineToggle.getStyleClass.setAll("button", "outline-toggle")
    outlineToggle.setMaxWidth(Double.MaxValue)
    outlineToggle.setOnAction(_ =>
      outline.setVisible(!outline.isVisible)
      outline.setManaged(outline.isVisible)
      outlineToggle.setText(if outline.isVisible then "⌄   Outline" else "›   Outline")
    )
    // A class can have many methods; they must not push the tree away.
    val outlineScroll = ScrollPane(outline)
    outlineScroll.setFitToWidth(true)
    outlineScroll.setMaxHeight(220)
    outlineScroll.setMinHeight(Region.USE_PREF_SIZE)
    outlineScroll.getStyleClass.add("outline-scroll")
    outlineScroll.visibleProperty.bind(outline.visibleProperty)
    outlineScroll.managedProperty.bind(outline.managedProperty)
    val box = VBox(header, commandResults, fileTree, outlineToggle, outlineScroll)
    VBox.setVgrow(fileTree, Priority.ALWAYS)
    VBox.setVgrow(box, Priority.ALWAYS)
    box

  /** The folders that were open before the tree showed search results. */
  private var openBeforeFilter = Option.empty[Set[Path]]
  private val mostShown = 1000

  private def refreshFileTree(filter: String = search.getText): Unit =
    val open = openBeforeFilter.getOrElse(Option(fileTree.getRoot).fold(Set.empty[Path])(folderTree.openUnder))
    openBeforeFilter = Option.when(filter.nonEmpty)(open)
    treeFiles.clear()
    folderTree.clear()
    val rootItem = TreeItem(projectName, icon("folder"))
    rootItem.setExpanded(true)
    project match
      // Without a filter the tree is the folder on disk, everything in it.
      case Some(found) if filter.isEmpty => folderTree.fill(rootItem, found.root, open)
      case _ =>
        val folders = mutable.Map("" -> rootItem)
        def add(name: String): TreeItem[String] =
          val pieces = if project.isEmpty then List("src",name) else name.split("/").toList
          var parent = rootItem
          var key = ""
          pieces.init.foreach { folder =>
            key += "/" + folder
            parent = folders.getOrElseUpdate(key, {
              val node = TreeItem(folder,icon("folder"))
              node.setExpanded(true)
              parent.getChildren.add(node)
              node
            })
          }
          val leaf = TreeItem(pieces.last,FileIcons(pieces.last))
          parent.getChildren.add(leaf)
          leaf
        val wanted = filter.toLowerCase
        def matches(name: String) = name.toLowerCase.contains(wanted)
        val code = files.filter(file => matches(file.name))
        val others = project.fold(Vector.empty[String])(_.others.filter(matches))
        code.take(mostShown).foreach(file => treeFiles(add(file.name)) = file)
        project.foreach(found => others.take(mostShown - code.size).foreach(name => treePaths(add(name)) = found.root.resolve(name)))
        // Thousands of rows would stop the window, and nobody reads them.
        val more = code.size + others.size - mostShown
        if more > 0 then rootItem.getChildren.add(TreeItem(s"… $more more, type more letters"))
    fileTree.setRoot(rootItem)
    selectCurrent()

  /** Typing quickly makes the tree once, after a short pause. */
  private lazy val treePause =
    val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(150))
    pause.setOnFinished(_ => refreshFileTree())
    pause

  /** Opening the folders above a file moves the selection for a moment. That must not open other files. */
  private var selectingFile = false
  private def selectCurrent(): Unit =
    selectingFile = true
    try
      // In the tree of the disk, the folders above the file are opened one by one, which reads them.
      if search.getText.isEmpty then for found <- project; path <- found.paths.get(currentFile) do
        var item = fileTree.getRoot
        var folder = found.root
        found.root.relativize(path).iterator.asScala.toVector.dropRight(1).foreach { part =>
          folder = folder.resolve(part)
          if item != null then
            item = item.getChildren.asScala.find(child => folderItems.get(child).contains(folder)).orNull
            if item != null then item.setExpanded(true)
        }
      val wanted = project.flatMap(_.paths.get(currentFile))
      treeFiles.collectFirst { case (leaf,file) if file == currentFile => leaf }
        .orElse(treePaths.collectFirst { case (leaf,path) if wanted.contains(path) => leaf }).foreach { leaf =>
      var parent = leaf.getParent
      while parent != null do
        parent.setExpanded(true)
        parent = parent.getParent
      fileTree.getSelectionModel.select(leaf)
    }
    finally selectingFile = false

  private lazy val databases: DatabasePanel = DatabasePanel(new DatabasePanel.Ide:
    def root = project.map(_.root)
    def names = project.fold(Vector.empty[String])(open => open.others)
    def memory = preferences.node("databases")
    def ui = ForgeIde.this.ui
    def log(text: String) = appendLog("SQL", text))
  private lazy val containers: DockerPanel = DockerPanel(new DockerPanel.Ide:
    def root = project.map(_.root)
    def ui = ForgeIde.this.ui
    def log(text: String) = appendLog("DOCKER", text))

  private def buildView(): VBox =
    buildToolCombo.setItems(FXCollections.observableArrayList(BuildTool.values*))
    if buildToolCombo.getValue == null then buildToolCombo.setValue(state.tool.get().getOrElse(BuildTool.Maven))
    buildTaskCombo.setItems(FXCollections.observableArrayList(BuildTask.values*))
    if buildTaskCombo.getValue == null then buildTaskCombo.setValue(BuildTask.Build)
    pythonFrameworkCombo.setItems(FXCollections.observableArrayList(PythonFramework.values*))
    if pythonFrameworkCombo.getValue == null then pythonFrameworkCombo.setValue(state.framework.get().getOrElse(PythonFramework.FastAPI))
    pythonFrameworkCombo.visibleProperty().bind(buildToolCombo.valueProperty().isEqualTo(BuildTool.Python))
    pythonFrameworkCombo.managedProperty().bind(pythonFrameworkCombo.visibleProperty())
    val browse = button("Browse", "", () =>
      val chooser = DirectoryChooser()
      chooser.setTitle("Select project directory")
      val directory = chooser.showDialog(root.getScene.getWindow)
      if directory != null then projectPathInput.setText(directory.getAbsolutePath)
    )
    val pathRow = HBox(6, projectPathInput, browse)
    HBox.setHgrow(projectPathInput, Priority.ALWAYS)
    val run = button("Run task", "primary-button", () => runBuildTask())
    val stop = button("Stop", "", () =>
      activeBuild.foreach(_.cancel())
      activeBuild = None
    )
    val actions = HBox(6, run, stop)
    val descriptor = label("Real CLI execution. A matching project descriptor is required.\nPython Run uses the selected Django, Flask or FastAPI profile.", "muted small wrap")
    Seq(buildToolCombo,buildTaskCombo,pythonFrameworkCombo).foreach(_.setMaxWidth(Double.MaxValue))
    val framework = Ui.field("Framework",pythonFrameworkCombo)
    framework.visibleProperty().bind(pythonFrameworkCombo.visibleProperty())
    framework.managedProperty().bind(framework.visibleProperty())
    val body = VBox(Ui.field("Project directory", pathRow), Ui.field("Tool",buildToolCombo), Ui.field("Task",buildTaskCombo), framework, actions, descriptor)
    body.getStyleClass.add("side-view")
    val box = VBox(Ui.paneHeader("Build"), body)
    box

  private def runBuildTask(): Unit =
    if activeBuild.nonEmpty then
      setStatus("A build task is already running")
      return
    val tool = buildToolCombo.getValue
    val task = buildTaskCombo.getValue
    val project = Paths.get(projectPathInput.getText).toAbsolutePath.normalize()
    BuildService.locate(tool) match
      case None => appendTerminal(tool.displayName + " CLI not found in PATH or standard user directories")
      case Some(executable) =>
        if tool == BuildTool.Python && task == BuildTask.Clean then appendTerminal("Clean is not supported for Python; use Build or Test")
        else if !BuildService.descriptorExists(tool, project) then appendTerminal(s"Missing ${tool.descriptor} (or supported alternative) in $project")
        else
          val command = if tool == BuildTool.Python && task == BuildTask.Run then pythonFrameworkCombo.getValue.runCommand(executable)
            else BuildService.command(tool, task, executable)
          showConsole("Output")
          recent.touch(project)
          appendTerminal(s"$tool $task in $project")
          try
            val execution = CliRunner.start(command, project, 120.seconds)
            activeBuild = Some(execution)
            execution.result.whenComplete((result, error) => Platform.runLater(() =>
              activeBuild = None
              if error != null then appendTerminal(error.getMessage)
              else appendTerminal(result.combinedOutput + s"\n${tool.displayName} finished · exit ${result.exitCode}")
            ))
          catch case error: Exception => appendTerminal(error.getMessage)

  private def createEditor(): VBox =
    editorTabs.getStyleClass.add("editor-tabs")
    editorTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS)
    breadcrumb.getStyleClass.add("breadcrumb")
    predictionLabel.getStyleClass.add("prediction")
    predictionLabel.setVisible(false)
    val predictionBar = HBox(10, breadcrumb, spacerHBox(), predictionLabel)
    predictionBar.visibleProperty().bind(predictionLabel.visibleProperty())
    predictionBar.managedProperty().bind(predictionBar.visibleProperty())
    predictionBar.setAlignment(Pos.CENTER_LEFT)
    predictionBar.getStyleClass.add("prediction-bar")
    codeArea.getStyleClass.add("code-area")
    drawGutter()
    codeArea.textProperty().addListener((_, _, _) => if annotating then annotatePause.playFromStart())
    annotatePause.setOnFinished(_ => annotate())
    val scroller = new org.fxmisc.flowless.VirtualizedScrollPane[CodeArea](codeArea)
    notice.getStyleClass.add("editor-notice")
    notice.setAlignment(Pos.CENTER_LEFT)
    notice.setVisible(false)
    notice.setManaged(false)
    val editorShell = VBox(notice, predictionBar, scroller)
    editorShell.getStyleClass.add("editor-shell")
    VBox.setVgrow(scroller, Priority.ALWAYS)
    hintLabel.getStyleClass.add("line-hint")
    hintLabel.setManaged(false)
    hintLabel.setVisible(false)
    hintLayer.setMouseTransparent(true)
    editorArea.getChildren.setAll(editorShell, hintLayer)
    codeArea.currentParagraphProperty().addListener((_, _, _) => refreshHint())
    codeArea.textProperty().addListener((_, _, _) => refreshHint())
    codeArea.estimatedScrollYProperty().addListener((_, _, _) => refreshHint())
    codeArea.estimatedScrollXProperty().addListener((_, _, _) => refreshHint())
    hintPause.setOnFinished(_ => showHint())
    val box = VBox(editorTabs, editorArea)
    VBox.setVgrow(editorArea, Priority.ALWAYS)
    box.getStyleClass.add("editor-workspace")
    box

  private def configureEditor(): Unit =
    codeArea.pasted = cursors.paste
    editorTabs.getSelectionModel.selectedItemProperty().addListener((_, _, tab) =>
      if !switching && tab != null && tab.getUserData != currentFile then openFile(tab.getUserData.asInstanceOf[SourceFile])
    )
    codeArea.caretPositionProperty().addListener((_, _, _) => updateCursor())
    changePause.setOnFinished(_ => pluginEvent("changed", changedBy))
    selectionPause.setOnFinished(_ => pluginEvent("selection"))
    codeArea.selectedTextProperty().addListener((_, _, _) => if !updatingEditor && pluginWants("selection") then selectionPause.playFromStart())
    codeArea.textProperty().addListener((_, _, text) =>
      textVersion += 1
      if !updatingEditor then
        // A plugin does not hear about its own edit, otherwise it could answer itself forever.
        changedBy = editingPlugin
        if pluginWants("changed") then changePause.playFromStart()
      if !updatingEditor then currentFile.code = text
      if !updatingEditor && coverage.nonEmpty && coverageHere != coverageDrawn then drawGutter()
      if side.exists(_._1.file.contains(currentFile)) then sidePause.playFromStart()
      if !updatingEditor && project.nonEmpty then markTabs()
      if !updatingEditor then
        generation += 1
        updatePrediction()
        scheduleHighlight()
        scheduleDiagnostics()
    )
    codeArea.caretPositionProperty().addListener((_, _, _) => updatePrediction())
    codeArea.plainTextChanges().subscribe(change => if !updatingEditor then Platform.runLater(() => completeWhileTyping(change.getInserted)))
    codeArea.plainTextChanges().subscribe(change =>
      if !fillingSnippet && snippet.exists(session => !session.changed(change.getPosition, change.getRemoved.length, change.getInserted.length)) then snippet = None)
    codeArea.addEventFilter(KeyEvent.KEY_PRESSED, event =>
      val lines = menus.flatMap(_._2).collect { case MenuEntry.Sub(_, entries) => entries; case entry => Vector(entry) }.flatten
        .collect { case item @ MenuEntry.Item(title, _, _, _, _) if title.endsWith("Line") || title.startsWith("Move Line") => item }
      if Keymap.run(lines, event, menuKeys.allows, true) then event.consume())
    codeArea.addEventFilter(KeyEvent.KEY_PRESSED, event => snippet.foreach { session =>
      if event.getCode == KeyCode.TAB && !event.isShortcutDown && !event.isAltDown then
        nextField(session, forward = !event.isShiftDown)
        event.consume()
      else if event.getCode == KeyCode.ESCAPE then snippet = None
    })
    // Tab follows .editorconfig. Without it the key does what it always did.
    codeArea.addEventFilter(KeyEvent.KEY_PRESSED, event =>
      if event.getCode == KeyCode.TAB && !event.isConsumed && !event.isShortcutDown && !event.isAltDown && !event.isControlDown && predicted.isEmpty && !completionList.showing && codeArea.isEditable then
        project.flatMap(_.paths.get(currentFile)).flatMap(EditorConfig.of(_).indent).foreach { unit =>
          if oneLineSelection.isEmpty && codeArea.getSelectedText.contains('\n') || event.isShiftDown then
            onLines((code, from, to) => Some(LineEdit.indent(code, from, to, unit, back = event.isShiftDown)))
          else codeArea.replaceSelection(unit)
          event.consume()
        })
    codeArea.addEventHandler(KeyEvent.KEY_PRESSED, event =>
      if event.getCode == KeyCode.SPACE && event.isControlDown then
        showCompletions()
        event.consume()
      else if event.getCode == KeyCode.TAB && predicted.nonEmpty then
        codeArea.insertText(codeArea.getCaretPosition, predicted.get)
        predicted = None
        predictionLabel.setVisible(false)
        event.consume()
      else if event.getCode == KeyCode.ESCAPE then
        predicted = None
        predictionLabel.setVisible(false)
    )
    val menu = ContextMenu()
    val runEntry = MenuItem()
    val runSeparator = SeparatorMenuItem()
    runEntry.setOnAction(_ => runCurrentFile())
    menu.setOnShowing(_ =>
      val enabled = state.languageEnabled(currentFile.language) && (EntryPoint.runnable(currentFile) || currentFile.language == Language.CSharp && dotnet.nonEmpty)
      runEntry.setText("▶  Run " + currentFile.name)
      runEntry.setVisible(enabled)
      runSeparator.setVisible(enabled)
    )
    menu.getItems.addAll(runEntry,runSeparator)
    val sendSelection = MenuItem("Ask AI about selection")
    sendSelection.setOnAction(_ => sendSelectionToAi())
    val autoImport = MenuItem("Add Missing Imports")
    autoImport.setOnAction(_ => imports.addMissing())
    val organize = MenuItem("Organize Imports")
    organize.setOnAction(_ => imports.organize())
    val removeUnused = MenuItem("Remove Unused Imports")
    removeUnused.setOnAction(_ => imports.removeUnused())
    val quickFix = MenuItem("Quick Fix")
    quickFix.setOnAction(_ => applyQuickFix())
    val breakpoint = MenuItem("Toggle breakpoint on current line")
    breakpoint.setOnAction(_ => toggleBreakpoint())
    val condition = MenuItem("Breakpoint condition…")
    condition.setOnAction(_ => if project.nonEmpty then imports.editCondition(codeArea.getCurrentParagraph))
    menu.getItems.addAll(sendSelection, SeparatorMenuItem(), autoImport, organize, removeUnused, SeparatorMenuItem(), quickFix, breakpoint, condition)
    codeArea.setContextMenu(menu)

  /** No colours, checks or hints: in the Notepad profile, and for a file too large for them. */
  private def plain: Boolean = state.mode == PerformanceMode.Notepad || codeArea.getLength > Project.plainFrom

  private def openFile(file: SourceFile): Unit =
    try project.foreach(_.load(file))
    catch case e: Exception =>
      setStatus("Cannot open " + file.name + " · " + e.getMessage)
      selectCurrent()
      return
    if file == currentFile && openedFiles.contains(file) then return
    codeArea.setEditable(true)
    currentFile = file
    openedFiles += file
    places.opened(file.name)
    val tab = editorTabs.getTabs.asScala.find(_.getUserData == file).getOrElse {
      val created = Tab(shortName(file))
      created.setUserData(file)
      created.setTooltip(Tooltip(file.name))
      created.setOnCloseRequest(e =>
        if !confirmChanges(Vector(file).filter(f => project.exists(_.dirty(f)))) then e.consume()
      )
      created.setGraphic(FileIcons(file.name))
      created.setOnClosed(_ =>
        if side.exists(_._1.file.contains(file)) then closeSide()
        openedFiles -= file
        rememberSession()
        imports.fileClosed(file.name)
        project.flatMap(_.paths.get(file)).foreach(help.closed)
        project.foreach(_.release(file))
        editorTabs.getTabs.forEach(t => t.setClosable(editorTabs.getTabs.size > 1))
      )
      editorTabs.getTabs.add(created)
      editorTabs.getTabs.forEach(t => t.setClosable(editorTabs.getTabs.size > 1))
      created
    }
    editorTabs.getSelectionModel.select(tab)
    rememberSession()
    selectCurrent()
    generation += 1
    updatingEditor = true
    snippet = None
    codeArea.replaceText(file.code)
    updatingEditor = false
    codeArea.moveTo(0)
    imports.fileShown()
    if coverage.nonEmpty || coverageDrawn.nonEmpty then drawGutter()
    codeArea.requestFollowCaret()
    codeArea.getUndoManager.forgetHistory()
    language.setText(file.language.title)
    showFormat(file)
    updateCursor()
    updateRelated()
    breadcrumb.setText(s"$projectName  /  ${file.name}     ${file.language.title}")
    selectedCode = None
    exactProblems = None
    lintProblems = Vector.empty
    scheduleHighlight()
    scheduleDiagnostics()
    showNotice()
    setStatus("Opened " + file.name)
    changePause.stop()
    pluginEvent("opened")

  /** What the outline shows now; the list is made again only when this changes. */
  private var outlined = Vector.empty[(String, Int)]
  private val outlinePause = javafx.animation.PauseTransition(Duration.millis(250))
  outlinePause.setOnFinished(_ => readOutline())
  private def refreshOutline(): Unit =
    // Another file at once, typing after a pause.
    if currentFile != outlineOf then
      outlinePause.stop()
      readOutline()
    else outlinePause.playFromStart()
  private var outlineOf: SourceFile | Null = null
  private def readOutline(): Unit =
    val opened = currentFile
    if opened != outlineOf then
      outlineOf = opened
      showOutline(Vector.empty)
    if plain then showOutline(Vector.empty)
    else
      val (text, ticket) = (codeArea.getText, generation)
      InBackground(Outline.of(opened.name, text)) { found =>
        // An answer about an older text is dropped: the newer one is on its way.
        if ticket == generation && currentFile == opened then showOutline(found.getOrElse(Vector.empty))
      }
  private def showOutline(found: Vector[(String, Int)]): Unit =
    if found != outlined then
      outlined = found
      outline.getChildren.clear()
      found.foreach { case (name, index) =>
        val jump = button(name, "related-file", () =>
          codeArea.moveTo(index, 0)
          codeArea.requestFollowCaret()
          codeArea.requestFocus()
        )
        jump.setGraphic(label("ƒ", "symbol"))
        outline.getChildren.add(jump)
      }
    outlineToggle.setVisible(found.nonEmpty)
    outlineToggle.setManaged(found.nonEmpty)

  private def updateCursor(): Unit =
    cursor.setText(s"Ln ${codeArea.getCurrentParagraph + 1}, Col ${codeArea.getCaretColumn + 1}")

  private def updateRelated(): Unit =
    related.getChildren.clear()
    related.getChildren.add(label("Project files", "row-title"))
    files.filter(f => f != currentFile && state.languageEnabled(f.language)).take(3).foreach(f =>
      val item = button(shortName(f), "related-file", () => openFile(f))
      item.setGraphic(FileIcons(f.name))
      related.getChildren.add(item)
    )

  private lazy val imports: EditorImports = EditorImports(codeArea, state, new EditorImports.Ide:
    def file: SourceFile = currentFile
    def loading: Boolean = updatingEditor
    def filling: Boolean = snippet.nonEmpty
    def status(text: String): Unit = setStatus(text)
    override def canStop: Boolean = debuggable(currentFile)
    override def breakpoint(line: Int, on: Boolean): Unit = project.flatMap(_.paths.get(currentFile)).foreach(debugger.point(_, line, on))
    override def condition(line: Int, text: Option[String]): Unit = project.flatMap(_.paths.get(currentFile)).foreach(debugger.condition(_, line, text))
    override def askCondition(line: Int, now: String): Option[String] =
      val hint = if Set(Language.Java, Language.Kotlin, Language.Scala)(currentFile.language) then "count > 3, order.name == \"tea\", ready" else "any expression, like count > 3"
      ui.prompt(s"Stop at line ${line + 1} only when…", hint, "Set", now)
    override def exact(text: String, only: String => Boolean) = help.missing(text, only)
    override def tidy(removeOnly: Boolean)(done: Vector[TextEdit] => Unit): Boolean = help.organize(removeOnly)(done)
    def dress(box: javafx.scene.Parent): Unit =
      box.getStylesheets.setAll(root.getScene.getStylesheets)
      box.setStyle(themeTokens))

  private def scheduleHighlight(): Unit =
    val ticket = generation
    if plain then
      codeArea.clearStyle(0, codeArea.getLength)
    else
      val (text, name, kind) = (codeArea.getText, currentFile.name, currentFile.language)
      val warnings = Naming.withAnalyzer(Naming.hits(text, kind, name).map(hit => (hit.from, hit.to)), text, analyzerProblems.filter(_.file.contains(name)))
      SyntaxHighlighter.applyAsync(name, kind, text, ticket, () => generation, spans => codeArea.setStyleSpans(0, Naming.overlay(spans, warnings, text.length)),
        moduleSyntax.get(name.split('.').last.toLowerCase))

  private def scheduleDiagnostics(): Unit =
    refreshOutline()
    if !plain then help.changed()
    lintPause.playFromStart()
    val ticket = generation
    val text = codeArea.getText
    val (name, kind) = (currentFile.name, currentFile.language)
    if plain then
      plainProblems = Vector.empty
      showProblems()
    else
      CompletableFuture.supplyAsync(() =>
        // Plain words in a page may hold any bracket or quote.
        if kind == Language.Html then Vector.empty
        else if WebKind.of(name).nonEmpty then DiagnosticsEngine.analyze(text, CodeText.mask(name, kind, text))
        else DiagnosticsEngine.analyze(text) ++ Naming.hits(text, kind, name).map(_.diagnostic) ++ Naming.semicolons(text, kind, name)).thenAccept(found => Platform.runLater(() =>
        if ticket == generation then
          plainProblems = found
          showProblems()
      ))
  /** What aivrelon sees by itself: brackets and quotes. */
  private var plainProblems = Vector.empty[Diagnostic]
  /** What the program of the language says. It knows more, so then the others are not needed. */
  private var exactProblems = Option.empty[Vector[ServerProblem]]
  private var lintProblems = Vector.empty[Diagnostic]
  private var linting = Option.empty[ToolRun]
  private val lintPause = javafx.animation.PauseTransition(Duration.millis(900))
  lintPause.setOnFinished { _ =>
    lint()
    analyzeOpenFile()
  }
  /** The analyzer looks at the open Java or Kotlin file while it is written; the other files tell it what the names are. */
  private def analyzeOpenFile(): Unit =
    val jvm = Set(Language.Java, Language.Kotlin)
    val opened = currentFile
    if !plain && project.nonEmpty && jvm(opened.language) && state.languageEnabled(opened.language) then
      val text = codeArea.getText
      val others = files.filter(file => file != opened && (jvm(file.language) || OpenInView.isSettings(file.name)))
      // A very large project is read only when Analyze Code is asked for.
      if others.size <= 1500 then
        // What is in memory is taken here; the rest is read from the disk beside the window.
        val known = others.map(file => file -> project.flatMap(_.loaded(file)))
        val open = project
        InBackground {
          val sources = Analyzer.Source(opened.name, opened.language, text) +: known.map((file, code) =>
            Analyzer.Source(file.name, file.language, code.getOrElse(open.flatMap(found => Try(found.peek(file)).toOption).getOrElse(""))))
          Analyzer.find(sources).filter(_.file.contains(opened.name))
        } { found =>
          if currentFile == opened && codeArea.getText == text then
            val now = analyzerProblems.filterNot(_.file.contains(opened.name)) ++ found.getOrElse(Vector.empty)
            if now != analyzerProblems then
              analyzerProblems = now
              showProblems()
              scheduleHighlight()
        }
  /** ESLint of the project looks at the open text. Nothing is written to the disk. */
  private def lint(): Unit =
    val file = project.flatMap(_.paths.get(currentFile))
    val node = file.flatMap(NodeProject.of(nodes, _)).filter(found => Checks.linted(found.folder) && project.exists(open => trust.trusted(open.root)))
    val program = node.flatMap(_.tool("eslint", "eslint"))
    if !plain && currentFile.language == Language.Python && project.nonEmpty && PythonHelp.tool("ruff").nonEmpty && file.nonEmpty then
      val (text, opened, root) = (codeArea.getText, currentFile, project.get.root)
      InBackground(PythonHelp.lint(root, file.get, text)) { found =>
        // An answer about an older text is dropped: the newer one is on its way.
        if currentFile == opened && codeArea.getText == text then
          lintProblems = found.getOrElse(Vector.empty)
          showProblems()
      }
    else if !plain && program.nonEmpty && (currentFile.language == Language.JavaScript || currentFile.language == Language.TypeScript) then
      if linting.nonEmpty then lintPause.playFromStart()
      else
        val (text, opened) = (codeArea.getText, currentFile)
        Try(ToolRun(Vector("node", program.get.toString, "--stdin", "--stdin-filename", file.get.toString, "--format", "json", "--no-warn-ignored"), node.get.folder, Some(text), minutes = 1)).foreach { tool =>
          linting = Some(tool)
          InBackground(Checks.eslint(node.get.folder, tool.result().output)) { found =>
            linting = None
            if currentFile == opened then
              if codeArea.getText != text then lintPause.playFromStart()
              else
                lintProblems = found.getOrElse(Vector.empty).map(_.copy(file = None))
                showProblems()
          }
        }
  private def showProblems(): Unit =
    diagnostics = exactProblems match
      case Some(found) if state.mode != PerformanceMode.Notepad => found.sortBy(item => (item.severity, item.from.line)).map(item =>
        Diagnostic(item.from.line + 1, item.from.column + 1, item.message, "", None, Vector(if item.source == "ts" then "TS" else item.source, item.code).filter(_.nonEmpty).mkString(" "), item.severity > 1))
      case _ => plainProblems
    // A fresh look at the open file replaces what the check of the whole project said about it.
    val elsewhere = projectProblems.filter(item => !item.file.contains(currentFile.name) || exactProblems.isEmpty)
    val here = if state.mode == PerformanceMode.Notepad then diagnostics
      else if exactProblems.nonEmpty && currentFile.language == Language.Python then PythonHelp.merge(diagnostics, lintProblems)
      else diagnostics ++ lintProblems
    diagnostics = here
    // What the program of the language says about an unused name is not said twice.
    val named = if exactProblems.isEmpty then Set.empty[Int] else here.filter(found => found.message.contains("never used") || found.message.contains("not used")).map(_.line).toSet
    val fresh = analyzerProblems.filterNot(found => found.file.contains(currentFile.name) && named(found.line) && Inspections.of(found).exists(_.id.startsWith("unused")))
    val shown = inspections.apply(here ++ elsewhere ++ fresh)
    def many(count: Int, one: String) = s"$count $one${if count == 1 then "" else "s"}"
    val errors = shown.count(!_.warning)
    diagnosticSummary.setText(if shown.isEmpty then "✓    No issues detected"
      else "⚠    " + Vector(Option.when(errors > 0)(many(errors, "error")), Option.when(shown.size > errors)(many(shown.size - errors, "warning"))).flatten.mkString(", "))
    if problemsList.getItems.asScala.toVector != shown then problemsList.getItems.setAll(shown*)
    imports.showErrors(diagnostics.filterNot(_.warning).map(_.line - 1).toSet)
  private def showPlace(place: ServerPlace): Unit =
    if !bridge.openAt(place.file, Some(place.at.line + 1)) then setStatus("This place is outside of the project: " + place.file)
    else
      val row = place.at.line.min(codeArea.getParagraphs.size - 1)
      codeArea.moveTo(row, place.at.column.min(codeArea.getParagraphLength(row)))
      codeArea.requestFocus()
  private def noHelp(): Unit =
    if help.question.nonEmpty then setStatus("Turn on code help for this project first")
    else if !offerJvmHelp(currentFile.language) then setStatus("No program for this language knows the project")

  private var installingHelp = Set.empty[Language]
  /** True when the person was asked about the program for Java or Kotlin that is not there yet. */
  private def offerJvmHelp(language: Language): Boolean =
    (language == Language.Java || language == Language.Kotlin) && !JvmHelp.installed(language) && {
      val wanted = if language == Language.Java then JvmHelp.javaServer else JvmHelp.kotlin()
      if installingHelp(language) then setStatus(wanted.title + " is on its way")
      else
        val install = ButtonType("Download", ButtonBar.ButtonData.OK_DONE)
        val later = ButtonType("Not now", ButtonBar.ButtonData.CANCEL_CLOSE)
        val terms = if language == Language.Java then "It comes from download.eclipse.org under the Eclipse Public License."
          else "It comes from download.jetbrains.com. It is an alpha version, a part of it is closed source, and it takes about 1.1 GB on disk. No statistics are sent."
        if ui.choose(wanted.title + " is not installed", "Mistakes before the program runs, methods of objects, Go to Definition and Rename by meaning.\n" +
          s"$terms\nThe download is ${wanted.megabytes} MB, into ${JvmHelp.home}.", Vector(install, later)) == install then installJvmHelp(language, wanted)
      true
    }
  private def installJvmHelp(language: Language, wanted: JvmHelp.Package): Unit =
    installingHelp += language
    InBackground(JvmHelp.install(wanted, text => Platform.runLater(() => setStatus(text)))) { done =>
      installingHelp -= language
      done.failed.foreach(error => ui.error("Cannot install " + wanted.title, InBackground.message(error)))
      if done.isSuccess then
        help.restart()
        setStatus(wanted.title + " is installed. It reads the project now, the first time takes a while")
    }
  private def goToDefinition(): Unit = if currentFile.language == Language.Html then goToTag() else if !help.definition(codeArea.getCaretPosition)(found => found.distinct match
      case Vector() => setStatus("Nothing to go to from here")
      case Vector(one) => showPlace(one)
      case many => choosePlace("Where to?", many)) then noHelp()
  /** From a tag of an Angular page to the class that draws it. */
  private def goToTag(): Unit =
    val (text, at) = (codeArea.getText, codeArea.getCaretPosition)
    def part(char: Char) = char.isLetterOrDigit || char == '-'
    val tag = text.take(at).reverseIterator.takeWhile(part).mkString.reverse + text.drop(at).takeWhile(part)
    if !tag.contains('-') then setStatus("Put the cursor on the tag of a component")
    else project.foreach { open =>
      val sources = open.files.filter(_.language == Language.TypeScript)
      InBackground(sources.find(file => RelatedFiles.selector(tag, Try(open.peek(file)).getOrElse("")))) { found =>
        found.toOption.flatten.fold(setStatus(s"No component with the tag $tag in this project"))(openFile)
      }
    }
  private def findUses(): Unit = if !help.references(codeArea.getCaretPosition)(found => found.distinct match
      case Vector() => setStatus("No uses found")
      case many => choosePlace(s"${many.size} use${if many.size == 1 then "" else "s"}", many)) then noHelp()
  private def choosePlace(title: String, places: Vector[ServerPlace]): Unit =
    val base = project.map(_.root)
    imports.choose(title, places.map(place => base.filter(place.file.startsWith).fold(place.file.toString)(_.relativize(place.file).toString) + "  :" + (place.at.line + 1)))(index => showPlace(places(index)))
    imports.answer()
  private def showDescription(): Unit = if !help.describe(codeArea.getCaretPosition)(text =>
      if text.isEmpty then setStatus("Nothing is known about this place")
      else
        val words = label(text.take(3000), "wrap")
        words.setMaxWidth(520)
        words.setStyle("-fx-font-family: '" + (if PlatformTools.mac then "Menlo" else if PlatformTools.windows then "Consolas" else "Monospaced") + "'; -fx-font-size: 12px;")
        val box = VBox(words)
        box.getStyleClass.addAll("completion-popup", "description")
        box.getStylesheets.setAll(root.getScene.getStylesheets)
        box.setStyle(themeTokens)
        val popup = Popup()
        popup.getContent.add(box)
        popup.setAutoHide(true)
        popup.setHideOnEscape(true)
        val at = codeArea.getCaretBounds
        if at.isPresent then popup.show(codeArea, at.get.getMinX, at.get.getMaxY + 6)) then noHelp()

  /** A line above the code that offers something once. */
  private val notice = HBox(8)
  private def showNotice(): Unit =
    val asked = help.question
    notice.setVisible(asked.nonEmpty)
    notice.setManaged(asked.nonEmpty)
    asked.foreach { title =>
      val text = label(if currentFile.language == Language.CSharp then s"Exact hints and errors come from $title. It loads this project, and code of the project may run."
        else if currentFile.language == Language.Java || currentFile.language == Language.Kotlin then s"Exact hints and errors come from the $title. It reads the build of this project, and code of the build may run."
        else s"Exact hints and errors come from $title. It is a part of this project and runs on your computer.", "small wrap")
      HBox.setHgrow(text, Priority.ALWAYS)
      text.setMaxWidth(Double.MaxValue)
      def answer(yes: Boolean): Unit = project.foreach { open =>
        trust.set(open.root, yes)
        showNotice()
        if yes then help.changed()
      }
      notice.getChildren.setAll(text, button("Not now", "", () => answer(false)), button("Turn on", "primary-button", () => answer(true)))
    }

  private val hintLabel = Label()
  private val hintLayer = Pane(hintLabel)
  private val hintPause = javafx.animation.PauseTransition(Duration.millis(400))
  private var lineHints = preferences.getBoolean("lineHints", true)
  private def refreshHint(): Unit =
    hintLabel.setVisible(false)
    hintPause.playFromStart()
  /** Names of parameters and types of the current line, after its end. */
  private def showHint(): Unit =
    val (row, text) = (codeArea.getCurrentParagraph, codeArea.getText)
    if lineHints && row < codeArea.getParagraphs.size && codeArea.getParagraphLength(row) > 0 then help.hints(row) { found =>
      if codeArea.getText == text && codeArea.getCurrentParagraph == row then
        val words = LineHints.text(codeArea.getParagraph(row).getText, found.filter(_._1.line == row).map((at, hint) => at.column -> hint))
        val end = codeArea.getAbsolutePosition(row, codeArea.getParagraphLength(row))
        val bounds = codeArea.getCharacterBoundsOnScreen(end - 1, end)
        if words.nonEmpty && bounds.isPresent then
          val last = hintLayer.screenToLocal(bounds.get)
          if last != null && last.getMaxX + 40 < hintLayer.getWidth then
            hintLabel.setText(words)
            hintLabel.applyCss()
            hintLabel.resizeRelocate(last.getMaxX + 24, last.getMinY, hintLabel.prefWidth(-1).min(hintLayer.getWidth - last.getMaxX - 32), last.getHeight)
            hintLabel.setVisible(true)
    }
  private def toggleLineHints(): Unit =
    lineHints = !lineHints
    preferences.putBoolean("lineHints", lineHints)
    refreshHint()
    setStatus(if lineHints then "Line hints are on" else "Line hints are off")

  private def refactorThis(): Unit =
    val (text, selection) = (codeArea.getText, codeArea.getSelection)
    if !help.refactors(selection.getStart, selection.getEnd) { found =>
      if codeArea.getText == text then
        if found.isEmpty then setStatus("Nothing to rewrite here: select an expression or put the cursor on a name")
        else
          imports.choose("Refactor", found.map(_.title))(index => help.perform(found(index)) {
            case Some(edits) if codeArea.getText == text =>
              imports.edit(TextEdit(text, edits))
              setStatus(found(index).title)
            case _ => setStatus("This change could not be made")
          })
          imports.answer()
    } then noHelp()
  private def showCallers(): Unit = if !help.callers(codeArea.getCaretPosition)(showNamed("Called by", "Nothing calls it, or the cursor is not on a function", _)) then noHelp()
  private def showRelatives(): Unit = if !help.relatives(codeArea.getCaretPosition)(showNamed("Classes above and below", "No classes of this project above or below", _)) then noHelp()
  private def showNamed(title: String, none: String, found: Vector[(String, ServerPlace)]): Unit =
    if found.isEmpty then setStatus(none)
    else
      val base = project.map(_.root)
      imports.choose(title, found.map((name, place) => name + "  ·  " + base.filter(place.file.startsWith).fold(place.file.toString)(_.relativize(place.file).toString) + ":" + (place.at.line + 1)))(index => showPlace(found(index)._2))
      imports.answer()

  private def updatePrediction(): Unit =
    predicted = if plain then None else CompletionEngine.predict(currentFile.language, codeArea.getText.substring(0, codeArea.getCaretPosition))
    predictionLabel.setText(predicted.map(text => "TAB  " + text.replace("\n", "↵").take(46)).getOrElse(""))
    predictionLabel.setVisible(predicted.nonEmpty)

  private lazy val completionList = CompletionList(codeArea, box => {
    box.getStylesheets.setAll(root.getScene.getStylesheets)
    box.setStyle(themeTokens)
  }, insertCompletion)
  private def wordPart(char: Char): Boolean = char.isLetterOrDigit || char == '_' || char == '$'
  /** `typed` is true when nobody asked and the list came by itself. */
  private var spring = Option.empty[(Path, Vector[SpringSettings.Setting])]
  private var springReading = Option.empty[Path]
  private def springFile: Boolean = project.nonEmpty && SpringSettings.isFile(currentFile.name)

  /** Settings of Spring are read from its jars once for a project, away from the window. */
  private def completeSpring(typed: Boolean): Unit = project.foreach { open =>
    spring.filter(_._1 == open.root) match
      case Some((_, settings)) =>
        SpringSettings.complete(settings, currentFile.name, codeArea.getText, codeArea.getCaretPosition) match
          case Some((from, words)) if words.nonEmpty =>
            completionList.show(words, from, char => char.isLetterOrDigit || "_.-[]".contains(char))
          case _ =>
            completionList.hide()
            if !typed then setStatus(if settings.isEmpty then "No Spring Boot settings found. Build the project once, so that its libraries are downloaded" else "Nothing to suggest here")
      case None if !springReading.contains(open.root) =>
        springReading = Some(open.root)
        InBackground(SpringSettings.of(open.root)) { found =>
          springReading = None
          if project.exists(_.root == open.root) then
            spring = Some(open.root -> found.getOrElse(Vector.empty))
            if springFile then completeSpring(typed)
        }
      case None => ()
  }

  private def showCompletions(typed: Boolean = false): Unit = if codeArea.isEditable then if springFile then completeSpring(typed) else
    val text = codeArea.getText
    val caret = codeArea.getCaretPosition
    val word = text.substring(0, caret).reverseIterator.takeWhile(wordPart).mkString.reverse
    val member = caret > word.length && text(caret - word.length - 1) == '.'
    val whole = text.substring(0, caret).reverseIterator.takeWhile(ch => wordPart(ch) || ch == '.').mkString.reverse
    val known = if member then CompletionEngine.completions(currentFile.language, whole).filter(_.label.contains('.')) else
      active.completions(currentFile.language, word) ++ webSnippets(word) ++ Preset.pieces(state.kits.get(), currentFile.language, word) ++ CompletionEngine.completions(currentFile.language, word) ++ {
        val names = CompletionEngine.words(text, word, caret)
        val classes = imports.completions(word)
        names.filterNot(name => classes.exists(_.label == name.label)) ++ classes
      }
    val asked = help.complete(text, caret) { found =>
      if codeArea.getText == text && codeArea.getCaretPosition == caret then
        // Ready pieces of code stand above words only when their whole name is typed.
        val exact = found.map(item => Completion(item.label, item.insert, Vector(item.kind, item.detail).filter(_.nonEmpty).mkString("  "), exact = Some(item)))
        val (first, rest) = known.partition(_.label == word)
        offer(if member then exact else first ++ exact.filterNot(item => first.exists(_.label == item.label)) ++ rest, caret - word.length)
    }
    // Without a program that knows the language, the list is made of what aivrelon knows itself.
    if !asked then offer(known.distinctBy(c => (c.label, c.path)), caret - (if member then whole.length else word.length))
  /** Pieces for the libraries of the project. */
  private def webSnippets(word: String): Vector[Completion] =
    if currentFile.language != Language.JavaScript && currentFile.language != Language.TypeScript then Vector.empty
    else project.flatMap(_.paths.get(currentFile)).flatMap(NodeProject.of(nodes, _)).toVector.flatMap(node =>
      WebSnippets.of(node.libraries, node.tests, currentFile.name)).filter(item => item.label.toLowerCase.startsWith(word.toLowerCase) || CompletionEngine.rank(item.label, word).contains(CompletionEngine.guess))
  private def offer(words: Vector[Completion], from: Int): Unit =
    if words.isEmpty then completionList.hide() else completionList.show(words, from)
  private val completionPause = javafx.animation.PauseTransition(Duration.millis(90))
  completionPause.setOnFinished(_ => if codeArea.getScene.getFocusOwner == codeArea && !completionList.showing then showCompletions(typed = true))
  /** Opens the list while typing, where a program knows the language. */
  private def completeWhileTyping(inserted: String): Unit =
    val coded = currentFile.language != Language.Text && currentFile.language != Language.Json
    if state.autoComplete.get() && inserted.length == 1 && snippet.isEmpty && !cursors.active && !plain && (help.active || coded || springFile) then
      val before = codeArea.getText(0, codeArea.getCaretPosition.min(codeArea.getLength))
      val word = before.reverseIterator.takeWhile(wordPart).mkString
      val start = before.length - word.length
      if start != completionList.refused then completionList.refused = -1
      // A dot needs a program that knows the type before it.
      val wanted = inserted == "." && (help.active || springFile) || word.length >= 2 && !word.last.isDigit && start != completionList.refused
      if !completionList.showing && wanted && !CompletionEngine.inText(currentFile.language, before.substring(before.lastIndexOf('\n') + 1)) then completionPause.playFromStart()

  private def insertCompletion(completion: Completion, from: Int): Unit =
    val end = codeArea.getCaretPosition
    val text = codeArea.getText
    completion.exact match
      case Some(item) =>
        help.extra(text, end, item) { edits =>
          // What was typed since then stands below the imports, so the lines above are the same.
          if edits.nonEmpty then imports.edit(TextEdit(codeArea.getText, edits))
        }
        val start = item.replaces.map(place => TextEdit.offset(text, place._1)).filter(at => at <= end && end - at < 200).getOrElse(from)
        codeArea.replaceText(start, end, item.insert)
      case None if completion.fields.nonEmpty || completion.insert.contains("$END$") => insertSnippet(from, end, completion)
      case None => codeArea.replaceText(from, end, completion.insert)
    completion.path.foreach(imports.bring)
    codeArea.requestFocus()
    setStatus("Completion: " + completion.label)

  /** The fields of the snippet that is being filled in. */
  private var snippet = Option.empty[SnippetSession]
  private var fillingSnippet = false
  private def insertSnippet(start: Int, end: Int, completion: Completion): Unit =
    val line = codeArea.getText.substring(0, start).reverseIterator.takeWhile(_ != '\n').mkString.reverse
    val ready = SnippetText(completion.insert, completion.fields, line.takeWhile(_.isWhitespace))
    fillSnippet(codeArea.replaceText(start, end, ready.text))
    val session = SnippetSession(start, ready, completion.fields.map(_.name))
    snippet = Some(session)
    showField(session)
  private def fillSnippet(work: => Unit): Unit =
    fillingSnippet = true
    try work finally fillingSnippet = false
  private def showField(session: SnippetSession): Unit =
    session.current match
      case Some(place) => codeArea.selectRange(place.start, place.end)
      case None =>
        snippet = None
        codeArea.moveTo(session.finish.min(codeArea.getLength))
    codeArea.requestFollowCaret()
  /** Leaves a field: its text goes to every place with the same name. */
  private def nextField(session: SnippetSession, forward: Boolean): Unit =
    session.current.foreach { place =>
      val text = codeArea.getText(place.start, place.end)
      session.mirrors.foreach { mirror =>
        if codeArea.getText(mirror.start, mirror.end) != text then fillSnippet(codeArea.replaceText(mirror.start, mirror.end, text))
        session.mirrored(mirror, text.length)
      }
    }
    session.move(forward)
    showField(session)

  private def applyQuickFix(): Unit =
    if !imports.answer() && !imports.askAtCaret(() => fixProblem()) then fixProblem()
  private def fixProblem(): Unit =
    val line = codeArea.getCurrentParagraph
    val exact = exactProblems.toVector.flatten.filter(_.from.line == line).minByOption(item => (item.from.column - codeArea.getCaretColumn).abs)
    val mended = lintProblems.find(item => item.line - 1 == line && item.fixedCode.nonEmpty && !PythonHelp.repeats(item.source))
    if mended.nonEmpty then
      codeArea.replaceText(mended.get.fixedCode.get)
      appendLog("FIX", s"Line ${mended.get.line}: ${mended.get.suggestion}")
      setStatus(mended.get.suggestion)
    else if exact.nonEmpty && help.fixes(exact.get)(fixes => fixes match
        case Vector() => setStatus("There is no ready fix for this problem")
        case _ =>
          imports.choose("Fix", fixes.map(_.title)) { index =>
            imports.edit(TextEdit(codeArea.getText, fixes(index).edits.values.head))
            setStatus(fixes(index).title)
          }
          imports.answer()) then ()
    // The fix on the line of the caret first, then the first one in the file.
    else diagnostics.find(item => item.fixedCode.nonEmpty && item.line - 1 == line).orElse(diagnostics.find(_.fixedCode.nonEmpty)) match
      case Some(diagnostic) =>
        codeArea.replaceText(diagnostic.fixedCode.get)
        appendLog("FIX", s"Line ${diagnostic.line}: ${diagnostic.suggestion}")
        setStatus("Quick fix applied")
      case None => setStatus("No fixes needed")

  private def openProblem(item: Diagnostic): Unit =
    val here = item.file.forall { name =>
      files.find(_.name == name).foreach(openFile)
      currentFile.name == name
    }
    if here then
      val row = (item.line - 1).max(0).min(codeArea.getParagraphs.size - 1)
      imports.reveal(row)
      codeArea.moveTo(row, (item.column - 1).max(0).min(codeArea.getParagraphLength(row)))
      codeArea.requestFollowCaret()
      codeArea.requestFocus()

  private def sendSelectionToAi(): Unit =
    if !state.aiCodeAccess.get() then
      setStatus("Enable code access under Context permissions")
      return
    val selected = codeArea.getSelectedText
    if selected == null || selected.trim.isEmpty then
      setStatus("Select a code fragment first")
    else
      selectedCode = Some(selected)
      aiInput.setText("Analyze the selected code. What can be improved?")
      showAi()
      aiInput.requestFocus()
      setStatus(s"Selection added to context · ${selected.linesIterator.size} lines")

  private def askAiAboutError(): Unit =
    diagnostics.headOption match
      case None => setStatus("No errors found")
      case Some(error) =>
        selectedCode = Some(codeArea.getText)
        aiInput.setText(s"How can I fix the error on line ${error.line}: ${error.message}? Explain and provide a patch without changing unrelated code.")
        showAi()
        sendAiPrompt()

  private def runAiDebugAgent(inspectOnly: Boolean = false): Unit =
    if !state.aiDebugAccess.get() then
      setStatus("Enable debugger access under Context permissions")
      return
    if activeAi.nonEmpty then
      setStatus("Wait for the active AI request or press Stop")
      return
    val provider = state.provider.get()
    val snapshot = aiSnapshot
    providerAction(provider) match
      case None =>
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(requestModel) =>
        showAi()
        val request = if inspectOnly then "Analyze the live JVM evidence; inspection only" else "Inspect the debugger and choose one safe debug action"
        appendChat("user", request)
        val pending = appendChat("pending", provider + " is inspecting debug evidence…")
        sendButton.setDisable(true)
        stopAiButton.setDisable(false)
        setStatus("AI Debug Agent is running")
        val prompt = AiDebugAgent.prompt(formatDebugSnapshot(), memoryHistory.summary,
          if state.aiTerminalAccess.get() then terminalOutput.getText + "\n" + terminalView.text else "", jvmDiagnosticsOutput.getText, inspectOnly)
        try
          val execution = requestModel(prompt)
          activeAi = Some(execution)
          execution.result.whenComplete((result, error) => Platform.runLater(() =>
            activeAi = None
            sendButton.setDisable(false)
            stopAiButton.setDisable(true)
            chatMessages.getChildren.remove(pending)
            if error != null then appendChat("error", Option(error.getMessage).getOrElse(error.toString))
            else if result.cancelled then appendChat("system", "AI Debug Agent cancelled; CLI process stopped")
            else if result.timedOut then appendChat("error", "AI Debug Agent timed out after 120 seconds")
            else if result.exitCode != 0 || result.stdout.trim.isEmpty then appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
            else AiDebugAgent.parse(result.stdout) match
              case Left(reason) => appendChat("assistant", result.stdout.trim + "\n\nNo debug action applied: " + reason)
              case Right(action) if inspectOnly && action != DebugAgentAction.Inspect =>
                appendChat("assistant", result.stdout.trim + "\n\nNo debug action applied: JVM analysis is inspection-only")
              case Right(action) =>
                val outcome =
                  if snapshot != aiSnapshot || !state.aiDebugAccess.get() then "Permissions changed. Action skipped."
                  else if action == DebugAgentAction.Inspect || access.permit("Debug " + action, "Debugger · " + action) then applyDebugAgentAction(action)
                  else "Debugger action skipped."
                appendChat("assistant", result.stdout.trim + "\n\n" + outcome)
                setStatus(outcome)
          ))
        catch case error: Exception =>
          activeAi = None
          sendButton.setDisable(false)
          stopAiButton.setDisable(true)
          chatMessages.getChildren.remove(pending)
          appendChat("error", "Unable to start AI Debug Agent: " + Option(error.getMessage).getOrElse(error.toString))

  private def applyDebugAgentAction(action: DebugAgentAction): String =
    val outcome = action match
      case DebugAgentAction.Inspect => "Inspection completed; debugger state unchanged"
      case DebugAgentAction.SetBreakpoint(line) =>
        debugSession.setBreakpoint(line, enabled = true)
        s"AI set a demo breakpoint at line $line"
      case DebugAgentAction.RemoveBreakpoint(line) =>
        debugSession.setBreakpoint(line, enabled = false)
        s"AI removed the demo breakpoint at line $line"
      case DebugAgentAction.Pause =>
        debugSession.pause()
        "AI paused the demo debugger"
      case DebugAgentAction.Resume =>
        debugSession.resume()
        "AI resumed the demo debugger"
      case DebugAgentAction.Step =>
        debugSession.step()
        "AI stepped the demo debugger"
      case DebugAgentAction.Stop =>
        debugSession.stop()
        if debugTimeline != null then debugTimeline.stop()
        "AI stopped the demo debugger"
    renderDebug()
    outcome

  private lazy val localStore = preferences.node("localModels")
  private lazy val localModels = mutable.ArrayBuffer.from(LocalAI.load(localStore))
  private lazy val choices = FXCollections.observableArrayList((CliKind.values.map(_.displayName).toVector ++ localModels.map(_.name))*)
  private def providerAction(name: String): Option[String => AiRequest] =
    localModels.find(_.name == name).map(m => (text: String) => LocalAI.prompt(m,text): AiRequest).orElse {
      CliKind.values.find(_.displayName == name).flatMap(kind =>
        CliLocator.locate(kind,refresh = true).map(path => (text: String) => CliRunner.prompt(kind,path,text): AiRequest)
      )
    }

  private def localSettings(parent: javafx.stage.Window): Unit =
    if activeAi.nonEmpty || themeGeneration.nonEmpty then return
    var dialog: Stage = null
    val profiles = ComboBox[String]()
    profiles.getItems.setAll((Vector("+ New profile") ++ localModels.map(_.name))*)
    val name = TextField()
    name.setPromptText("Profile name")
    val base = TextField()
    val model = ComboBox[String]()
    model.setEditable(true)
    model.setMaxWidth(Double.MaxValue)
    model.setPromptText("Model ID")
    val message = label("Only loopback addresses are accepted. Start your server separately.", "muted small wrap")
    def refresh(selected: String): Unit =
      val profile = localModels.find(_.name == selected).getOrElse(LocalModel("","http://127.0.0.1:11434/v1",""))
      name.setText(profile.name)
      base.setText(profile.base)
      model.getItems.clear()
      model.setValue(profile.model)
      model.getEditor.setText(profile.model)
    profiles.setOnAction(_ => refresh(profiles.getValue))
    profiles.setValue(localModels.find(_.name == state.provider.get()).orElse(localModels.headOption).map(_.name).getOrElse("+ New profile"))
    refresh(profiles.getValue)
    val load = button("Load models","", () => ())
    load.setOnAction(_ =>
      val address = base.getText.trim
      message.setText("Connecting…")
      load.setDisable(true)
      CompletableFuture.supplyAsync(() => LocalAI.models(address)).whenComplete((ids,error) => Platform.runLater(() =>
        load.setDisable(false)
        if address == base.getText.trim then
          if error != null then message.setText(Option(error.getCause).getOrElse(error).getMessage)
          else
            val before = model.getEditor.getText
            model.getItems.setAll(ids*)
            model.setValue(ids.find(_ == before).orElse(ids.headOption).getOrElse(before))
            model.getEditor.setText(model.getValue)
            message.setText(if ids.isEmpty then "No models loaded" else "Connected · " + ids.size + " models")
      ))
    )
    def persist(updated: Vector[LocalModel], chosen: String): Unit =
      LocalAI.save(localStore,updated)
      localModels.clear()
      localModels ++= updated
      choices.setAll((CliKind.values.map(_.displayName).toVector ++ updated.map(_.name))*)
      state.provider.set(chosen)
      preferences.put("provider",chosen)
      preferences.putBoolean("codexAdapter",true)
      dialog.close()
    val save = button("Save & use", "primary-button", () =>
      try
        val m = LocalModel(name.getText.trim,base.getText.trim.stripSuffix("/"),model.getEditor.getText.trim)
        m.validate()
        val rest = localModels.toVector.filterNot(_.name == profiles.getValue)
        require(!rest.exists(_.name.equalsIgnoreCase(m.name)) && m.name != "+ New profile","Choose a unique profile name")
        persist(rest :+ m,m.name)
      catch case e: Exception => message.setText(e.getMessage)
    )
    val remove = button("Remove","",() =>
      if localModels.exists(_.name == profiles.getValue) then
        if ui.confirm("Remove this profile?",profiles.getValue,"Remove",dialog,danger = true) then
          val remaining = localModels.toVector.filterNot(_.name == profiles.getValue)
          persist(remaining,if profiles.getValue == state.provider.get() then "ChatGPT" else state.provider.get())
    )
    val buttons = HBox(8,remove,spacerHBox(),button("Cancel","",() => dialog.close()),save)
    val row = HBox(8,base,load)
    HBox.setHgrow(base,Priority.ALWAYS)
    profiles.setMaxWidth(Double.MaxValue)
    val space = Region()
    VBox.setVgrow(space,Priority.ALWAYS)
    val content = VBox(12,label("Local AI","window-title"),Ui.field("Profile",profiles),Ui.field("Name in AI Assistant",name),
      Ui.field("OpenAI-compatible base URL",row),Ui.field("Model ID",model),message,space,buttons)
    dialog = ui.window("Local AI",content,520,460,parent)
    dialog.show()

  private def createAiPanel(): VBox =
    if !choices.contains(state.provider.get()) then state.provider.set("ChatGPT")
    providerCombo.setItems(choices)
    providerCombo.setValue(state.provider.get())
    providerCombo.valueProperty().bindBidirectional(state.provider)
    state.provider.addListener((_, _, value) =>
      cliStatus.setText("")
      if value != null then preferences.put("provider", value)
    )
    providerCombo.setTooltip(Tooltip("Choose an AI provider · Configure models under Local AI"))
    providerCombo.getStyleClass.add("provider-select")
    providerCombo.setMaxWidth(120)
    val check = button("Local AI…", "link-button", () => localSettings(root.getScene.getWindow))
    check.disableProperty().bind(sendButton.disableProperty())
    val header = Ui.paneHeader("AI Assistant", providerCombo, Ui.iconButton("Hide assistant", "close")(toggleAi()))
    cliStatus.getStyleClass.addAll("muted", "tiny", "wrap")
    chatMessages.getStyleClass.add("chat-messages")
    chatScroll.setContent(chatMessages)
    chatScroll.setFitToWidth(true)
    chatScroll.getStyleClass.add("chat-scroll")
    VBox.setVgrow(chatScroll, Priority.ALWAYS)
    aiInput.setPromptText(aiInputHint)
    aiInput.setWrapText(true)
    aiInput.setPrefRowCount(2)
    aiInput.getStyleClass.add("ai-input")
    providerCombo.disableProperty().bind(sendButton.disableProperty())
    sendButton.getStyleClass.add("primary-button")
    sendButton.setOnAction(_ => sendAiPrompt())
    stopAiButton.setDisable(true)
    stopAiButton.setOnAction(_ => cancelAi())
    voiceButton.setOnAction(_ => if PlatformTools.mac then toggleVoice() else toggleWhisper())
    sendButton.setGraphic(icon("send"))
    sendButton.setText("")
    sendButton.setAccessibleText("Send")
    stopAiButton.visibleProperty().bind(stopAiButton.disableProperty().not())
    stopAiButton.managedProperty().bind(stopAiButton.visibleProperty())
    val actions = HBox(6, voiceButton, check, spacerHBox(), stopAiButton, sendButton)
    actions.setAlignment(Pos.CENTER_LEFT)
    val quick = VBox(9, HBox(7,
      button("Explain this code", "chip-button", () => setQuickPrompt("Explain the active file architecture and identify weaknesses.")),
      button("Find bugs", "chip-button", () => setQuickPrompt("Review the active file and find likely bugs."))), HBox(7,
      button("Fix error", "chip-button", () => askAiAboutError()),
      button("Analyze DB", "chip-button", () => setQuickPrompt("Analyze the database snapshot: anomalies, statuses and useful follow-up queries.")))
    )
    val star = icon("ai")
    star.setScaleX(1.7)
    star.setScaleY(1.7)
    VBox.setMargin(star, Insets(12, 0, 10, 10))
    welcome.getStyleClass.add("welcome")
    welcome.getChildren.addAll(star, label("How can I help you today?", "greeting"), quick)
    diagnosticSummary.setMaxWidth(Double.MaxValue)
    diagnosticSummary.getStyleClass.add("summary")
    diagnosticSummary.setOnAction(_ =>
      showConsole("Problems")
    )
    chatMessages.getChildren.addAll(welcome, diagnosticSummary, related)
    val composer = VBox(4, aiInput, actions)
    composer.getStyleClass.add("composer")
    cliStatus.setText("")
    cliStatus.managedProperty().bind(cliStatus.textProperty().isNotEmpty)
    rightPanel.getStyleClass.addAll("ai-panel", "glass-panel")
    val contextInfo = button("Context", "link-button", () => openConstructor())
    contextInfo.setTooltip(Tooltip("Review code, database, terminal and debug access before sending"))
    val permissions = HBox(5,access.badge,spacerHBox(),contextInfo)
    permissions.setAlignment(Pos.CENTER_LEFT)
    val body = VBox(chatScroll, cliStatus, permissions, pluginChips, composer)
    body.getStyleClass.add("ai-body")
    VBox.setVgrow(body, Priority.ALWAYS)
    rightPanel.getChildren.addAll(header, body)
    rightPanel

  private def setQuickPrompt(text: String): Unit =
    aiInput.setText(text)
    aiInput.requestFocus()

  private def toggleAi(): Unit =
    rightPanel.setVisible(!rightPanel.isVisible)
    rightPanel.setManaged(rightPanel.isVisible)
    refreshNavigation()

  private def showAi(): Unit =
    if !state.aiEnabled.get() then state.aiEnabled.set(true)
    if state.mode == PerformanceMode.Notepad then state.performance.set(PerformanceMode.Balanced.title)
    rightPanel.setVisible(true)
    rightPanel.setManaged(true)

  /** What the editor focus hid, so that the same comes back: the side panel, the assistant and the console. */
  private var beforeFocus = Option.empty[(Boolean, Boolean, Boolean)]
  private def showSidePanel(on: Boolean): Unit =
    Vector(sideContent, docks.projectGrip).foreach { part =>
      part.setVisible(on)
      part.setManaged(on)
    }
  /** Window → Editor Focus: only the code and the bar of tools; once more brings the panels back. */
  private def toggleEditorFocus(): Unit = beforeFocus match
    case Some((side, assistant, console)) =>
      beforeFocus = None
      showSidePanel(side)
      rightPanel.setVisible(assistant)
      rightPanel.setManaged(assistant)
      bottomTabs.setVisible(console)
    case None =>
      beforeFocus = Some((sideContent.isVisible, rightPanel.isVisible, bottomTabs.isVisible))
      showSidePanel(false)
      rightPanel.setVisible(false)
      rightPanel.setManaged(false)
      bottomTabs.setVisible(false)
      codeArea.requestFocus()

  private def refreshAiVisibility(): Unit =
    val visible = state.aiEnabled.get() && state.mode != PerformanceMode.Notepad
    rightPanel.setVisible(visible)
    rightPanel.setManaged(visible)
    if !visible then cancelAi()

  private def buildAiPrompt(userPrompt: String): String =
    val code = if state.aiCodeAccess.get() then selectedCode.orElse(Some(codeArea.getText)) else None
    val database = if state.aiDatabaseAccess.get() && state.databaseEnabled.get() then databases.described else None
    val terminal = if state.aiTerminalAccess.get() then Some((terminalOutput.getText + "\n" + terminalView.text).takeRight(12000)) else None
    val debug = if state.aiDebugAccess.get() then Some(formatDebugSnapshot()) else None
    AiContext.buildPrompt(userPrompt, AiContext.Parts(code, database, terminal, debug))

  private def sendAiPrompt(): Unit = sendPrompt(Option(aiInput.getText).getOrElse("").trim, typed = true)

  private def sendPrompt(userPrompt: String, typed: Boolean): Unit =
    if userPrompt.isEmpty then
      setStatus("Enter a prompt for AI")
      return
    if activeAi.nonEmpty then
      setStatus("Wait for a response or press Stop")
      return
    val provider = state.provider.get()
    val snapshot = aiSnapshot
    providerAction(provider) match
      case None =>
        showAi()
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(requestModel) =>
        appendChat("user", userPrompt)
        val originalFile = currentFile
        val originalText = currentFile.code
        val tasks = if access.mode == AccessMode.Plan then Vector.empty else project.toVector.flatMap(p => Proposals.tasks(p.root) ++ access.customTasks)
        val canEdit = state.aiCodeAccess.get() && codeArea.isEditable
        val fullPrompt = Proposals.instructions(access.mode,tasks,canEdit) + "\n\n" + buildAiPrompt(userPrompt)
        selectedCode = None
        if typed then aiInput.clear()
        val pending = appendChat("pending", provider + " is responding…")
        sendButton.setDisable(true)
        stopAiButton.setDisable(false)
        setStatus(provider + " · request running")
        appendLog("AI", provider + " · prompt started")
        try
          val execution = requestModel(fullPrompt)
          activeAi = Some(execution)
          execution.result.whenComplete((result, throwable) => Platform.runLater(() =>
            activeAi = None
            sendButton.setDisable(false)
            stopAiButton.setDisable(true)
            chatMessages.getChildren.remove(pending)
            if throwable != null then appendChat("error", throwable.getMessage)
            else if result.cancelled then appendChat("system", "Request cancelled.")
            else if result.timedOut then appendChat("error", "120-second timeout. CLI process stopped.")
            else if result.exitCode == 0 && result.stdout.trim.nonEmpty then
              setStatus(provider + " · response received")
              val proposal = Proposals.parse(result.stdout,tasks,canEdit)
              if snapshot != aiSnapshot || access.mode == AccessMode.Plan || proposal.isEmpty then
                appendChat("assistant",result.stdout.trim)
                if proposal.nonEmpty then appendChat("system","No action taken.")
              else proposal.get match
                case Proposal.Run(task) =>
                  appendChat("assistant","Requested command\n" + task.display)
                  if project.exists(p => (Proposals.tasks(p.root) ++ access.customTasks).contains(task)) && access.permit(task.identity,task.display + "\n\nArguments\n" + task.identity.stripPrefix("Run ")) then
                    runs.runAi(project.get.root,task)
                    appendChat("system","See Services for command status and output.")
                  else appendChat("system","Command denied.")
                case Proposal.Edit(before,after) =>
                  val start = originalText.indexOf(before)
                  if !state.aiCodeAccess.get() || originalFile != currentFile || currentFile.code != originalText ||
                     start < 0 || originalText.lastIndexOf(before) != start then
                    appendChat("system","Edit skipped. The selection changed or the match is not unique.")
                  else
                    val detail = "Edit " + currentFile.name + "\n\nBefore\n" + before + "\n\nAfter\n" + after
                    val fingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(detail.getBytes("UTF-8"))
                    val key = "Edit " + currentFile.name + " · " + java.util.HexFormat.of().formatHex(fingerprint)
                    if access.permit(key,detail) then
                      codeArea.replaceText(start,start + before.length,after)
                      appendChat("system","Edited " + currentFile.name + " in memory. Review before saving.")
                    else appendChat("system","Edit denied.")
            else
              appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
              if AiSetup.asksToSignIn(result.combinedOutput) then offerAiSetup()
            appendLog("AI", provider + " · request finished")
          ))
        catch case error: Exception =>
          activeAi = None
          sendButton.setDisable(false)
          stopAiButton.setDisable(true)
          chatMessages.getChildren.remove(pending)
          appendChat("error", "Unable to start CLI: " + error.getMessage)
          offerAiSetup()

  private def cancelAi(): Unit =
    activeAi.foreach(_.cancel())
    activeAi = None
    if sendButton != null then sendButton.setDisable(false)
    if stopAiButton != null then stopAiButton.setDisable(true)

  /** A button under an error that leads to where it is put right. */
  private def offerAiSetup(): Unit =
    chatMessages.getChildren.add(button("Set up AI…", "primary-button", () => openConstructor("AI Setup")))

  private def chosenAi(kind: CliKind): Option[String] = Option(preferences.get("ai.path." + kind.executableName, "")).filter(_.nonEmpty)

  private def constructorAiSetup(): ScrollPane =
    val rows = VBox(14)
    def card(kind: CliKind): VBox =
      val state_ = label("Looking…", "muted small wrap")
      val signIn = button("Sign in", "", () => ())
      signIn.setDisable(true)
      def look(): Unit =
        CliLocator.locate(kind, refresh = true) match
          case None =>
            state_.setText("Not on this computer yet. Press Install, or choose the file if it is already somewhere.")
            signIn.setDisable(true)
          case Some(executable) =>
            signIn.setDisable(false)
            signIn.setOnAction(_ => inTerminal(AiSetup.signIn(kind, executable)))
            state_.setText("Installed: " + executable)
            AiSetup.status(kind, executable).foreach { command =>
              Try(CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 20.seconds)).foreach(_.result.whenComplete((result, error) => Platform.runLater(() =>
                if error == null && !result.timedOut then
                  state_.setText((if result.exitCode == 0 then "Ready: installed and signed in." else "Installed. Press Sign in.") + "\n" + executable))))
            }
      def inTerminal(command: String): Unit = AiSetup.openTerminal(command) match
        case Left(reason) => ui.error("Cannot open a terminal", reason)
        case Right(_) => state_.setText("Follow the steps in the terminal window, then press Check again.")
      val install = button("Install", "", () =>
        val command = AiSetup.install(kind)
        val go = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
        if ui.choose("Install " + kind.displayName, "A terminal opens and runs the command of its maker:\n\n" + command, Vector(go, ButtonType.CANCEL), settingsStage) == go then inTerminal(command))
      val file = button("Choose file…", "", () =>
        val chooser = javafx.stage.FileChooser()
        chooser.setTitle("The program " + kind.executableName)
        Option(chooser.showOpenDialog(settingsStage)).foreach { found =>
          preferences.put("ai.path." + kind.executableName, found.getAbsolutePath)
          look()
        })
      val use = button("Use", "", () =>
        state.provider.set(kind.displayName)
        setStatus(kind.displayName + " answers now"))
      val again = button("Check again", "", () => look())
      look()
      VBox(4, label(kind.displayName, "section-title"), state_, FlowPane(6, 6, install, signIn, file, use, again))
    rows.getChildren.setAll(CliKind.values.toSeq.map(card)*)
    page(
      sectionHeader("Set up an AI", "Install a program, sign in, and it answers in the assistant"),
      rows,
      sectionHeader("A model on this computer", "Ollama, LM Studio and other local servers"),
      button("Add a local server…", "", () => localSettings(settingsStage))
    )

  private def checkCliVersions(): Unit =
    cliStatus.setText("Local AI providers")
    CliKind.values.toSeq.foreach(kind =>
      CliLocator.locate(kind, refresh = true) match
        case None =>
          appendLog("CLI", kind.displayName + " not found")
          cliStatus.setText(cliStatus.getText + s"\n${kind.displayName}: not found")
        case Some(executable) =>
          try
            val command = if kind == CliKind.ChatGPT then Seq(executable, "login", "status") else kind.versionCommand(executable)
            val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 10.seconds)
            execution.result.whenComplete((result, error) => Platform.runLater(() =>
              val text = if error != null then error.getMessage else result.combinedOutput
              cliStatus.setText(cliStatus.getText.linesIterator.filterNot(_.startsWith(kind.displayName + ":")).mkString("\n") + s"\n${kind.displayName}: $text")
              appendLog("CLI", kind.displayName + " · " + executable + " · " + text)
            ))
          catch case error: Exception => cliStatus.setText(kind.displayName + ": " + error.getMessage)
    )

  private def toggleVoice(): Unit =
    if activeVoice.nonEmpty then
      activeVoice.foreach(execution =>
        Try(execution.process.getOutputStream.write("\n".getBytes))
        Try(execution.process.getOutputStream.flush())
      )
      voiceButton.setText("Processing…")
      aiInput.setPromptText("Recognizing speech…")
      voiceButton.setDisable(true)
    else
      val helper = nativeHelper()
      if !Files.isExecutable(helper) then
        appendChat("error", "VoiceCapture is not built or not found. Run ./build.sh and check macOS microphone and speech permissions.")
      else
        try
          val written = aiInput.getText
          var heard = ""
          def show(text: String): Unit =
            heard = text
            aiInput.setText((written.stripTrailing + " " + text).trim)
            aiInput.positionCaret(aiInput.getLength)
          val execution = CliRunner.start(Seq(helper.toString), Paths.get(System.getProperty("user.dir")), 5.minutes,
            onLine = Some(line => Dictation.parse(line).foreach(event => Platform.runLater(() => event match
              case DictationEvent.Ready =>
                aiInput.setPromptText("Listening… Speak, then press Stop recording")
                setStatus("Listening · speak English or Russian for up to 2 minutes")
              case DictationEvent.Loading => setStatus("macOS is installing its speech model · this happens once")
              case DictationEvent.Heard(text, _) => show(text)
            ))))
          activeVoice = Some(execution)
          aiInput.setEditable(false)
          sendButton.setDisable(true)
          voiceButton.setText("Stop recording")
          aiInput.setPromptText("Starting the microphone…")
          execution.result.whenComplete((result, error) => Platform.runLater(() =>
            activeVoice = None
            voiceButton.setText("Voice")
            voiceButton.setDisable(false)
            sendButton.setDisable(activeAi.nonEmpty)
            aiInput.setEditable(true)
            aiInput.setPromptText(aiInputHint)
            if error != null then appendChat("error", error.getMessage)
            else if result.exitCode == 0 && heard.nonEmpty then setStatus("Speech recognized · review the text and press Send")
            else appendChat("error",
              if result.exitCode == 3 then "No speech heard. Check the microphone, then try again."
              else if result.stderr.trim.nonEmpty then result.stderr.trim
              else "macOS stopped voice input. Allow aivrelon under System Settings → Privacy & Security → Microphone.")
          ))
        catch case error: Exception => appendChat("error", "Voice helper: " + error.getMessage)

  private var recording = Option.empty[Voice.Recorder]
  private var fetchingVoice = false

  private def voiceError(text: String): Unit =
    appendChat("error", text)
    ()

  /** Voice on Windows and Linux: record, then let Whisper on this computer write it down. */
  private def toggleWhisper(): Unit = recording match
    case Some(recorder) => finishRecording(recorder)
    case None =>
      val folder = Voice.folder()
      (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
        case (Some(_), Some(_)) =>
          try
            recording = Some(Voice.Recorder(() => Platform.runLater(() => recording.foreach(finishRecording))))
            voiceButton.setText("Stop recording")
            sendButton.setDisable(true)
            setStatus("Listening · speak Russian or English for up to 2 minutes, then press Stop recording")
          catch case error: Exception => voiceError("The microphone did not start: " + InBackground.message(error))
        case (program, model) => setUpVoice(folder, program.isEmpty, model.isEmpty)

  private def finishRecording(recorder: Voice.Recorder): Unit =
    recording = None
    val samples = recorder.stop()
    val folder = Voice.folder()
    def rest(): Unit =
      voiceButton.setText("Voice")
      voiceButton.setDisable(false)
      sendButton.setDisable(activeAi.nonEmpty)
    (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
      case (Some(program), Some(model)) if !Voice.silent(samples) =>
        voiceButton.setText("Recognizing…")
        voiceButton.setDisable(true)
        setStatus("Whisper writes down what you said · this takes a while without a fast video card")
        val written = aiInput.getText
        try
          val sound = Files.createTempFile("aivrelon-voice", ".wav")
          Voice.wave(samples, sound)
          val execution = CliRunner.start(Voice.command(program, model, sound, Runtime.getRuntime.availableProcessors() - 1), folder, 5.minutes)
          activeVoice = Some(execution)
          execution.result.whenComplete((result, error) => Platform.runLater(() =>
            activeVoice = None
            Try(Files.deleteIfExists(sound))
            rest()
            val text = if error == null && result.exitCode == 0 then Voice.clean(result.stdout) else ""
            if text.nonEmpty then
              aiInput.setText((written.stripTrailing + " " + text).trim)
              aiInput.positionCaret(aiInput.getLength)
              setStatus("Speech recognized · review the text and press Send")
            else voiceError(if error != null then error.getMessage else if result.exitCode != 0 then "Whisper stopped: " + result.stderr.takeRight(600).trim else "No words were heard. Try again.")
          ))
        catch case error: Exception =>
          rest()
          voiceError("Voice input: " + InBackground.message(error))
      case _ =>
        rest()
        voiceError("No speech heard. Check the microphone, then try again.")

  /** Says what is missing, how large it is and where it comes from, and gets it after a yes. */
  private def setUpVoice(folder: Path, noProgram: Boolean, noModel: Boolean): Unit =
    val windows = AiSetup.here == AiSetup.System.Windows
    if fetchingVoice then setStatus("Voice input is still downloading")
    else if noProgram && !windows then
      if PlatformTools.program("pacman").isEmpty then voiceError("Voice input needs the program whisper.cpp. Install it so that the command whisper-cli works, then press Voice again.")
      else if ui.confirm("Install Whisper?", "Voice input needs the program whisper.cpp. A terminal opens and runs:\n\nsudo pacman -S --needed whisper-cpp\n\nWhen it is done, press Voice again.", "Install") then
        AiSetup.openTerminal("sudo pacman -S --needed whisper-cpp", "Done. Close this window and press Voice again.").left.foreach(voiceError)
    else
      val wanted = Vector(Option.when(noProgram)(Voice.windowsProgram), Option.when(noModel)(Voice.model)).flatten
      val list = wanted.map(file => s"• ${file.name}, ${file.megabytes} MB, from ${java.net.URI.create(file.url).getHost}").mkString("\n")
      if ui.confirm("Download voice input?", s"Speech is recognized on this computer, nothing you say is sent anywhere. To do that aivrelon downloads once:\n\n$list\n\nto $folder", "Download") then
        fetchingVoice = true
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        // What this download adds that was not there before: removed when it is stopped.
        val whisperWasThere = Files.exists(folder.resolve("whisper"))
        val bar = ProgressBar(0)
        bar.setPrefWidth(440)
        val name = Label(wanted.head.name)
        val percent = Label("0%")
        val cancel = Ui.button("Cancel")(stopped.set(true))
        val body = VBox(12, Ui.label("Downloading voice input", "window-title"), name, bar, percent, Ui.row(Ui.space(), cancel))
        // The window's cross stops the download too: nothing goes on in the background.
        val window = ui.window("Voice input", body, 480, 230)
        window.setOnCloseRequest(_ => stopped.set(true))
        window.show()
        def progress(file: String)(value: Int): Unit = Platform.runLater { () =>
          name.setText(file)
          bar.setProgress(value / 100.0)
          percent.setText(s"$value%")
          setStatus(s"Downloading $file · $value%")
        }
        InBackground(wanted.foreach { file =>
          val got = Voice.fetch(file, folder, progress(file.name), () => stopped.get)
          if file == Voice.windowsProgram then
            Voice.unpack(got, folder.resolve("whisper"))
            Files.delete(got)
        }) { outcome =>
          fetchingVoice = false
          window.close()
          outcome.fold(
            error =>
              if stopped.get then
                if !whisperWasThere then Try(TreeFiles.erase(folder.resolve("whisper")))
                setStatus("Voice download stopped. Nothing unfinished is kept.")
              else voiceError("The download did not finish: " + InBackground.message(error)),
            _ => setStatus("Voice input is ready · press Voice and speak"))
        }

  private def appendChat(role: String, text: String): VBox =
    chatMessages.getChildren.removeAll(welcome, diagnosticSummary, related)
    val title = label(role match
      case "user" => "YOU"
      case "assistant" => state.provider.get().toUpperCase
      case "error" => "ERROR"
      case "pending" => "CLI"
      case _ => "AIVRELON"
    , "chat-role")
    val content = Label(UiText(text))
    content.setWrapText(true)
    content.getStyleClass.add("chat-text")
    val bubble = VBox(4, title, content)
    bubble.getStyleClass.addAll("chat-bubble", role)
    chatMessages.getChildren.add(bubble)
    Platform.runLater(() => chatScroll.setVvalue(1.0))
    bubble

  private lazy val terminalView: TerminalView = TerminalView(() => project.map(_.root).getOrElse(Path.of(System.getProperty("user.home"))))
  private def createBottomPanel(): VBox =
    terminalOutput.setEditable(false)
    terminalOutput.getStyleClass.add("terminal-output")
    terminalInput.setPromptText("help · java -version · kimi --version · docker ps")
    terminalInput.getStyleClass.add("terminal-input")
    val terminalBox = VBox(terminalOutput, terminalInput)
    VBox.setVgrow(terminalOutput, Priority.ALWAYS)

    debugOutput.setEditable(false)
    debugOutput.getStyleClass.add("terminal-output")
    val debugToolbar = HBox(6, debugStateLabel, spacerHBox(), debugPauseButton, debugStepButton, debugStopButton, button("Breakpoint", "", () => toggleBreakpoint()), button("AI Debug Agent", "primary-button", () => runAiDebugAgent()))
    debugToolbar.setAlignment(Pos.CENTER_LEFT)
    debugPauseButton.setOnAction(_ => pauseOrResumeDebug())
    debugStepButton.setOnAction(_ => stepDebug())
    debugStopButton.setOnAction(_ => stopDebug())
    val variables = TableView[VariableRow](variableRows)
    variables.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN)
    variables.setPlaceholder(label("Variables appear while debugging", "muted"))
    variables.getColumns.add(stringColumn("Variable", _.name))
    variables.getColumns.add(stringColumn("Value", _.value))
    val debugSplit = SplitPane(debugOutput, variables)
    debugSplit.setOrientation(Orientation.HORIZONTAL)
    debugSplit.setDividerPositions(0.62)
    val debugBox = VBox(debugToolbar, debugSplit)
    debugBox.getStyleClass.add("tool-view")
    VBox.setVgrow(debugSplit, Priority.ALWAYS)

    debugArea.getChildren.setAll(debugBox, debugger.pane)
    showDebugger()

    problemsList.getStyleClass.add("problems-list")
    problemsList.setCellFactory(_ => new ListCell[Diagnostic]:
      override protected def updateItem(item: Diagnostic, empty: Boolean): Unit =
        super.updateItem(item, empty)
        getStyleClass.remove("warning")
        if empty || item == null then setText(null)
        else
          if item.warning then getStyleClass.add("warning")
          setText(item.file.fold("Line ")(_ + ":") + item.line + "   " + item.message + (if item.suggestion.isEmpty then "" else " — " + item.suggestion) + (if item.source.isEmpty then "" else "   " + item.source)))
    problemsList.setOnMouseClicked(event => if event.getButton == javafx.scene.input.MouseButton.PRIMARY then Option(problemsList.getSelectionModel.getSelectedItem).foreach(openProblem))
    val ruleSettings = MenuItem("Inspection settings…")
    ruleSettings.setOnAction(_ => showInspections(Option(problemsList.getSelectionModel.getSelectedItem).flatMap(Inspections.of).map(_.id)))
    problemsList.setContextMenu(ContextMenu(ruleSettings))
    val fix = button("Quick Fix", "primary-button", () => applyQuickFix())
    val ask = button("Ask AI", "", () => askAiAboutError())
    val problemToolbar = HBox(6, fix, ask)
    val problemBox = VBox(problemToolbar, problemsList)
    problemBox.getStyleClass.add("tool-view")
    problemsList.setPlaceholder(label("No problems found", "muted"))
    VBox.setVgrow(problemsList, Priority.ALWAYS)

    logsOutput.setEditable(false)
    logsOutput.getStyleClass.add("terminal-output")
    metricsLabel.getStyleClass.addAll("muted", "small", "wrap")
    metricsLabel.setPadding(Insets(12))

    consoleTabs = Vector(Tab("Terminal", terminalView).tap(tab => tab.setOnSelectionChanged(_ => if tab.isSelected then Platform.runLater(() => terminalView.open()))), Tab("Output", terminalBox), Tab("Debug", debugArea), Tab("Problems", problemBox), Tab("Logs", logsOutput), Tab("Metrics", metricsLabel), Tab("JVM", createJvmDiagnosticsView()).tap(tab => tab.setOnSelectionChanged(_ => if tab.isSelected then listJvms())),servicesTab,testsTab,gitTab,pullsTab)
    consoleTabs.foreach(_.setClosable(false))
    refreshTabs()
    bottomTabs.setVisible(state.consoleAtStart.get())
    bottomTabs.getStyleClass.add("bottom-tabs")
    bottomTabs.getSelectionModel.selectedItemProperty().addListener((_,_,tab) =>
      if tab == servicesTab || tab == gitTab then docks.reveal()
      if tab == pullsTab then docks.reveal(330)
      reviews.shown(tab == pullsTab)
    )
    statusLabel.textProperty().bind(state.status)
    statusLabel.getStyleClass.add("status-label")
    val status = HBox(10, vcs.badge, statusLabel, spacerHBox(), moduleStatus, cursor, fileFormat, language)
    status.setAlignment(Pos.CENTER_LEFT)
    status.getStyleClass.add("statusbar")
    bottomTabs.managedProperty().bind(bottomTabs.visibleProperty())
    if PlatformTools.mac then VBox(status, menuBar) else VBox(status)

  // Menu at the top of the screen

  private lazy val menuBar = AppMenu.bar()
  private def refreshMenu(): Unit = if PlatformTools.mac then menuBar.getMenus.setAll(AppMenu.build(menus, () => otherWindow.isEmpty, menuKeys, work => Platform.runLater(work))*)
  private lazy val menuKeys: KeyGate =
    // In the terminal Ctrl+R, Ctrl+D and the F keys belong to the shell. On a Mac the keys with ⌘ stay with the menu.
    val gate = KeyGate(() => focusedText.nonEmpty, work => Platform.runLater(work), event => terminalView.isFocused && !(PlatformTools.mac && event.isMetaDown))
    def watch(window: javafx.stage.Window): Unit = window.addEventFilter(KeyEvent.KEY_PRESSED, event => if event.getTarget != null then gate.pressed(event))
    javafx.stage.Window.getWindows.forEach(watch(_))
    javafx.stage.Window.getWindows.addListener((change: javafx.collections.ListChangeListener.Change[? <: javafx.stage.Window]) =>
      while change.next() do change.getAddedSubList.forEach(watch(_)))
    gate
  /** A window of aivrelon in front of the main one: settings, a dialog or a question. */
  private def otherWindow: Option[Stage] =
    javafx.stage.Window.getWindows.asScala.collect { case stage: Stage if stage.isShowing && (stage ne root.getScene.getWindow) => stage }.lastOption

  private def keymap: Keymap = Keymap.of(state.keymap.get())
  /** The menus with the keys of the chosen set. */
  private def menus: Vector[(String, Vector[MenuEntry])] = keymap.apply(usualMenus, PlatformTools.mac)
  /** Commands on the lines at the cursor. */
  private def onLines(change: (String, Int, Int) => Option[LineEdit.Change]): Unit = inEditor {
    val selection = codeArea.getSelection
    change(codeArea.getText, selection.getStart, selection.getEnd).foreach { edit =>
      codeArea.replaceText(edit.start, edit.end, edit.text)
      codeArea.selectRange(edit.from, edit.to)
      codeArea.requestFollowCaret()
    }
  }
  private def usualMenus: Vector[(String, Vector[MenuEntry])] =
    import AppMenu.{anywhere, item, typing}
    import MenuEntry.{Line, Sub}
    def console(tab: String) = item(tab)(showConsole(tab))
    def nothing(text: String) = Vector(item(text)(()))
    val folders = recent.entries.filter(Files.isDirectory(_)).map(dir => item(Option(dir.getFileName).fold("/")(_.toString) + "  —  " + dir.toString.replace(sys.props("user.home"), "~"))(openProject(dir)))
    val pluginItems = active.commands.map(command => item(command.title)(runPluginCommand(command)))
    Vector(
      "File" -> Vector(
        item("New File…", "Shortcut+N")(newFile()),
        item("New Project…")(createProject()),
        item("Open Folder…", "Shortcut+O")(chooseProject()),
        Sub("Open Recent", if folders.isEmpty then nothing("No Recent Folders") else folders ++ Vector(Line, item("Clear Menu") { recent.clear(); refreshMenu() })),
        item("Clone Repository…")(vcs.cloneDialog()), Line,
        item("Save", "Shortcut+S")(saveCurrent()),
        item("Save All", "Shortcut+Alt+S")(saveAll()),
        item("Reload Folder")(if project.isEmpty then setStatus("Open a project folder first") else project.foreach(p => openProject(p.root, true))),
        item("Local History…")(showHistory()), Line,
        anywhere("Close", "Shortcut+W")(closeFront()), Line,
        item("Settings…", "Shortcut+Comma")(openConstructor()),
        item("My Setup…")(setup.detailed()),
        item("Presets…")(setup.presets())),
      "Edit" -> Vector(
        typing("Undo", "Shortcut+Z")(editFocused(_.undo(), _.undo(), otherwise = true)),
        typing("Redo", "Shortcut+Shift+Z")(editFocused(_.redo(), _.redo(), otherwise = true)), Line,
        typing("Cut", "Shortcut+X")(if fileTree.isFocused then treeMenu.cut() else editFocused(_.cut(), _.cut())),
        typing("Copy", "Shortcut+C")(if fileTree.isFocused then treeMenu.copy() else if terminalView.isFocused then terminalView.copy() else editFocused(_.copy(), _.copy())),
        typing("Paste", "Shortcut+V")(if fileTree.isFocused then treeMenu.paste() else if terminalView.isFocused then terminalView.paste() else editFocused(_.paste(), _.paste())),
        typing("Select All", "Shortcut+A")(if terminalView.isFocused then terminalView.selectAll() else editFocused(_.selectAll(), _.selectAll())), Line,
        item("Find…", "Shortcut+F")(findInFile()),
        item("Find Next", "Shortcut+G")(findAgain(forward = true)),
        item("Find Previous", "Shortcut+Shift+G")(findAgain(forward = false)),
        item("Replace…", "Shortcut+R")(replaceInFile()), Line,
        item("Find in Files…", "Shortcut+Shift+F")(findInFiles()),
        item("Add Next Occurrence", "Shortcut+Alt+N")(inEditor(cursors.nextOccurrence())),
        item("Add Cursor Above", "Shortcut+Alt+Up")(inEditor(cursors.addLine(up = true))),
        item("Add Cursor Below", "Shortcut+Alt+Down")(inEditor(cursors.addLine(up = false))),
        item("Duplicate Line", "Shortcut+D")(onLines((code, from, to) => Some(LineEdit.duplicate(code, from, to)))),
        item("Delete Line", "Shortcut+Shift+K")(onLines((code, from, to) => Some(LineEdit.delete(code, from, to)))),
        item("Move Line Up", "Alt+Up")(onLines(LineEdit.move(_, _, _, up = true))),
        item("Move Line Down", "Alt+Down")(onLines(LineEdit.move(_, _, _, up = false)))),
      "View" -> Vector(
        item("Project", "Shortcut+1")(showSide("project")),
        item("Source Control", "Shortcut+2")(showSide("vcs")),
        item("Database")(if state.databaseEnabled.get() then showSide("database") else setStatus("Turn on Database in Settings → Modules")),
        item("Docker")(if state.dockerEnabled.get() then showSide("docker") else setStatus("Turn on Docker in Settings → Modules")), Line,
        item("AI Assistant", "Shortcut+3")(if !state.aiEnabled.get() || state.mode == PerformanceMode.Notepad then showAi() else toggleAi()),
        item("Console", "Shortcut+4")(bottomTabs.setVisible(!bottomTabs.isVisible)),
        Sub("Console Tab", consoleTabs.map(tab => console(tab.getText))), Line,
        Sub("Theme", (Vector("aivrelon", "System", "Graphite", "Light", "Ocean", "Rose", "Forest", "Contrast").map(name => name -> name) ++ active.themes.map(t => t.title -> t.key))
          .map((title, key) => item(title)(state.theme.set(key)))),
        item("Lighter Theme")(changeDarkness(-10)),
        item("Darker Theme")(changeDarkness(10)),
        Sub("Profile", PerformanceMode.values.toVector.map(mode => item(mode.title)(state.performance.set(mode.title)))), Line,
        item("Split Editor", "Shortcut+Back Slash")(toggleSplit()),
        item("Line Hints")(toggleLineHints()), Line,
        item("Larger Text", "Shortcut+Equals")(resizeText(1)),
        item("Smaller Text", "Shortcut+Minus")(resizeText(-1)),
        item("Normal Text Size", "Shortcut+0")(state.fontSize.set("13")), Line,
        item("Full Screen", "Ctrl+Shortcut+F") { val stage = root.getScene.getWindow.asInstanceOf[Stage]; stage.setFullScreen(!stage.isFullScreen) }),
      "Navigate" -> Vector(
        item("Search Files and Commands…", "Shortcut+K")(focusSearch()),
        item("Go to Line…", "Shortcut+L")(goToLine()),
        item("Go to Definition", "F12")(inEditor(goToDefinition())),
        item("Find Uses", "Shift+F12")(inEditor(findUses())),
        item("Who Calls This")(inEditor(showCallers())),
        item("Class Hierarchy")(inEditor(showRelatives())),
        item("Go to Related File", "Shortcut+Shift+R")(inEditor(openRelated())),
        item("About This Name", "F1")(inEditor(showDescription())), Line,
        item("Next File", "Shortcut+Alt+Right")(switchTab(1)),
        item("Previous File", "Shortcut+Alt+Left")(switchTab(-1)), Line,
        item("Next Problem", "F2")(nextProblem()), Line,
        item("Recent Files…", "Shortcut+E")(openRecent()),
        item("Toggle Bookmark", "Shortcut+Shift+M")(inEditor(toggleBookmark())),
        item("Bookmarks…", "Shortcut+Shift+J")(showBookmarks())),
      "Code" -> Vector(
        // Ctrl+Space stays with the editor: macOS may use it to switch the keyboard.
        item("Complete Code")(inEditor(showCompletions())),
        item("Quick Fix", "Alt+Enter")(inEditor(applyQuickFix())),
        item("Reformat Code", "Ctrl+Shortcut+L")(inEditor(reformat())), Line,
        item("Comment Lines", "Shortcut+Slash")(inEditor(commentLines())), Line,
        item("Organize Imports", "Shortcut+Alt+O")(inEditor(imports.organize())),
        item("Add Missing Imports")(inEditor(imports.addMissing())),
        item("Remove Unused Imports")(inEditor(imports.removeUnused())),
        item("Expand Star Imports")(inEditor(imports.expandStars())),
        item("Fold or Open Imports", "Shortcut+Period")(inEditor(imports.toggle())),
        item("Fold or Open Block", "Shortcut+Shift+Period")(inEditor(imports.toggleBlock())),
        item("Open All Blocks")(inEditor(imports.openBlocks())), Line,
        item("Analyze Code")(analyzeNow()), item("Inspections…")(showInspections()),
        item("Install Python Checks")(if project.isEmpty then setStatus("Open a project folder first") else installPythonChecks()), Line,
        item("Ask AI About Selection")(sendSelectionToAi())),
      "Refactor" -> Vector(
        item("Rename…", "Shift+F6")(if fileTree.isFocused then treeMenu.rename() else inEditor(renameInFile())),
        item("Refactor This…")(inEditor(refactorThis())),
        item("Safe Delete Method")(inEditor(safeDelete())),
        item("Ask AI to Refactor Selection") {
          sendSelectionToAi()
          if selectedCode.nonEmpty then aiInput.setText("Refactor the selected code: make it simpler and clearer without changing what it does. Explain the changes.")
        }),
      "Build" -> Vector(
        item("Build Project", "Shortcut+B")(buildWith(BuildTask.Build)),
        item("Run Tests")(buildWith(BuildTask.Test)),
        item("Clean")(buildWith(BuildTask.Clean)), Line,
        item("Stop Build") {
          if activeBuild.isEmpty then setStatus("No build is running")
          activeBuild.foreach(_.cancel())
          activeBuild = None
        },
        item("Build Settings")(showSide("build"))),
      "Run" -> Vector(
        item("Run", "Ctrl+R")(runs.run(runCurrentFile())),
        item("Send HTTP Request", "Shortcut+Enter")(sendHttpRequest()),
        item("Run Another Program…")(withMain(ask = true)),
        item("Edit Services…")(runs.edit()),
        item("Show Running Services")(showRuns()), Line,
        item("Run Tests", "Shortcut+Alt+T")(runTests(None, None)),
        item("Run Tests of This File")(runTests(None, project.flatMap(_.paths.get(currentFile)))),
        item("Run Tests with Coverage")(runTests(None, None, coverage = true)), Line,
        item("Run Scala Worksheet")(runWorksheet()),
        item("Debug", "Ctrl+D")(startDebug()),
        item("Debug in Browser…")(debugInBrowser()),
        item("Pause or Resume Debugging")(pauseOrResumeDebug()),
        item("Step Over", "F8")(stepDebug()),
        item("Step Into", "F7")(debugger.step(_.into())),
        item("Step Out", "Shift+F8")(debugger.step(_.out())),
        item("Stop Debugging")(stopDebug()),
        item("Toggle Breakpoint", "Shortcut+F8")(inEditor(toggleBreakpoint())),
        item("Breakpoint Condition…", "Shortcut+Shift+F8")(inEditor(if project.nonEmpty then imports.editCondition(codeArea.getCurrentParagraph)))),
      "Tools" -> Vector(
        item("Install Java Code Help…")(if !offerJvmHelp(Language.Java) then setStatus("Java code help is installed")),
        item("Install Kotlin Code Help…")(if !offerJvmHelp(Language.Kotlin) then setStatus("Kotlin code help is installed")),
        Sub("Plugin Commands", if pluginItems.isEmpty then nothing("No Plugin Commands") else pluginItems),
        item("Plugins…")(openConstructor("Plugins")), Line,
        item("AI Setup…")(openConstructor("AI Setup")),
        item("AI Access…")(openConstructor("AI Access")),
        item("Local AI…")(localSettings(root.getScene.getWindow)),
        item("Check AI Programs") { showAi(); checkCliVersions() }),
      "Git" -> Vector(
        item("Commit…")(vcs.writeCommit()),
        item("Resolve Conflicts…")(vcs.resolveNow()), Line,
        item("Pull")(vcs.pullNow()),
        item("Pull with Rebase")(vcs.pullRebaseNow()),
        item("Push")(vcs.pushNow()),
        item("Fetch")(vcs.fetchNow()), Line,
        item("New Branch…")(vcs.startBranch()),
        item("Cherry-Pick…")(vcs.cherryPickNow()),
        item("Stash Changes")(vcs.stashNow()),
        item("Unstash Latest Changes")(vcs.unstashNow()),
        item("Pull Requests")(showConsole("Pull requests")),
        item("Git Log")(showConsole("Git")),
        item("Annotate Lines")(toggleAnnotations()), Line,
        item("Clone Repository…")(vcs.cloneDialog())),
      "Window" -> Vector(
        item("Editor Focus", "Shortcut+Shift+F12")(toggleEditorFocus()), Line,
        anywhere("Minimize", "Shortcut+M")(root.getScene.getWindow.asInstanceOf[Stage].setIconified(true)),
        anywhere("Zoom") { val stage = root.getScene.getWindow.asInstanceOf[Stage]; stage.setMaximized(!stage.isMaximized) }),
      "Help" -> Vector(
        item("Keyboard Shortcuts")(showShortcuts()),
        item("About aivrelon")(showAbout())))

  /** Runs an editor command in the place of the cursor: the code, the AI request, the search or a field of another window.
    * With `otherwise` it reaches the code when the cursor is in no text at all.
    */
  private def editFocused(field: TextInputControl => Unit, code: org.fxmisc.richtext.GenericStyledArea[?, ?, ?] => Unit, otherwise: Boolean = false): Unit =
    focusedText match
      case Some(input: TextInputControl) => field(input)
      case Some(area: org.fxmisc.richtext.GenericStyledArea[?, ?, ?]) => code(area)
      case _ => if otherwise && otherWindow.isEmpty && codeArea.isEditable then code(codeArea)
  private def focusedText: Option[javafx.scene.Node] =
    Option(otherWindow.map(_.getScene).getOrElse(root.getScene).getFocusOwner).collect {
      case input: TextInputControl => input
      case area: org.fxmisc.richtext.GenericStyledArea[?, ?, ?] => area
      case box: ComboBox[?] if box.isEditable => box.getEditor
      case shell: TerminalView => shell
    }
  /** Commands like Duplicate Line change the text without typing: they wait too while files are changed on disk. */
  private def inEditor(work: => Unit): Unit =
    if editorLocked then setStatus("Wait: files are being changed on disk")
    else if codeArea.isEditable && openedFiles.contains(currentFile) then work
    else setStatus("Open a file first")

  private def focusSearch(): Unit =
    search.requestFocus()
    search.selectAll()
  private def saveCurrent(): Unit =
    if project.nonEmpty && !editorTabs.getTabs.isEmpty then saveFile(currentFile, asked = true)
    else setStatus("Open a project folder to save files")
  private def saveAll(): Unit = project match
    case None => setStatus("Open a project folder to save files")
    case Some(open) =>
      val changed = open.modified
      if changed.forall(saveFile(_, asked = true)) then setStatus(if changed.isEmpty then "Everything is saved" else s"Saved ${changed.size} file${if changed.size == 1 then "" else "s"}")

  private lazy val treeMenu: TreeMenu = TreeMenu(ui, fileTree, new TreeMenu.Ide:
    def root: Option[Path] = project.map(_.root)
    def demoFolder: Path =
      val home = Path.of(sys.props("user.home"))
      home.resolve(TreeFiles.freeName(home, "aivrelon-demo", isFolder = true))
    def saveDemo(): Option[Path] =
      val folder = demoFolder
      try
        Files.createDirectories(folder.resolve("src"))
        DemoData.files.foreach(file => Files.writeString(folder.resolve("src").resolve(file.name), file.code))
        switchProject(Some(Project.scan(folder)), settled = true)
        project.map(_.root)
      catch case error: Exception =>
        ui.error("Cannot save the demo project", InBackground.message(error))
        None
    def extensions: Set[String] = files.map(file => TreeFiles.extension(file.name)).toSet
    def settle(): Boolean = bridge.settleEdits()
    def lock(on: Boolean): Unit =
      editorLocked = on
      codeArea.setDisable(on)
      fileTree.setDisable(on)
    def refresh(moved: String => String, show: Option[String], open: Boolean): Unit =
      val wasOpen = project.fold(Set.empty[String])(_ => editorTabs.getTabs.asScala.map(tab => moved(tab.getUserData.asInstanceOf[SourceFile].name)).toSet)
      reloadProject(() =>
        show.foreach { name =>
          if open then project.foreach(found => found.at(found.root.resolve(name)) match
            case Right(file) =>
              openFile(file)
              codeArea.requestFocus()
            case Left(_) => ())
          // A file that stays closed, or a folder, is only chosen in the tree.
          if !open || !wasOpen(name) && currentFile.name != name then chooseInTree(name)
        }, moved)
    def quietly(work: => Unit): Unit =
      val before = selectingFile
      selectingFile = true
      try work finally selectingFile = before
    def outside(work: => Unit): Unit =
      try work catch case error: Exception => ui.error("This did not work", InBackground.message(error))
    def status(text: String): Unit = setStatus(text))

  /** Chooses a file or folder of the tree on disk, opening the folders above it. */
  private def chooseInTree(name: String): Unit =
    if search.getText.isEmpty then
      var item = fileTree.getRoot
      val parts = name.split('/')
      parts.foreach { part =>
        if item != null then
          item.setExpanded(true)
          item = item.getChildren.asScala.find(_.getValue == part).orNull
      }
      if item != null then
        selectingFile = true
        try
          fileTree.getSelectionModel.select(item)
          fileTree.scrollTo((fileTree.getRow(item) - 3).max(0))
        finally selectingFile = false

  private def newFile(): Unit = treeMenu.newFile()
  private def newFile(name: String, text: String): Unit = project.foreach { open =>
      Project.create(open.root, name) match
        case Left(reason) => ui.error("Cannot create this file", reason)
        case Right(path) =>
          if text.nonEmpty then Files.writeString(open.root.resolve(path), text)
          reloadProject(() => files.find(_.name == path) match
          case Some(file) =>
            openFile(file)
            codeArea.requestFocus()
          case None => setStatus(path + " was created, but aivrelon does not show this kind of file"))
    }

  /** Closes the window in front, or the open file when only the main window is there. */
  private def closeFront(): Unit = otherWindow match
    case Some(stage) =>
      val event = javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)
      javafx.event.Event.fireEvent(stage, event)
      if !event.isConsumed && stage.isShowing then stage.close()
    case None => Option(editorTabs.getSelectionModel.getSelectedItem).foreach { tab =>
      if editorTabs.getTabs.size < 2 then setStatus("The last file stays open")
      else
        val event = javafx.event.Event(Tab.TAB_CLOSE_REQUEST_EVENT)
        Option(tab.getOnCloseRequest).foreach(_.handle(event))
        if !event.isConsumed then
          editorTabs.getTabs.remove(tab)
          Option(tab.getOnClosed).foreach(_.handle(javafx.event.Event(Tab.CLOSED_EVENT)))
    }
  private def switchTab(by: Int): Unit =
    val count = editorTabs.getTabs.size
    if count > 1 then editorTabs.getSelectionModel.select(Math.floorMod(editorTabs.getSelectionModel.getSelectedIndex + by, count))

  private var searched = ""
  private def oneLineSelection: String = Option(codeArea.getSelectedText).filter(text => text.nonEmpty && !text.contains('\n')).getOrElse("")
  private def findInFile(): Unit =
    ui.prompt("Find in " + shortName(currentFile), "Text", "Find", Some(oneLineSelection).filter(_.nonEmpty).getOrElse(searched)).foreach { text =>
      searched = text
      jumpTo(codeArea.getSelection.getStart, forward = true)
    }
  private def findAgain(forward: Boolean): Unit =
    if searched.isEmpty then findInFile()
    else jumpTo(if forward then codeArea.getSelection.getEnd else codeArea.getSelection.getStart, forward)
  private def jumpTo(from: Int, forward: Boolean): Unit = TextTools.find(codeArea.getText, searched, from, forward) match
    case Some(at) =>
      codeArea.selectRange(at, at + searched.length)
      codeArea.requestFollowCaret()
      codeArea.requestFocus()
      setStatus("Found \"" + searched + "\"")
    case None => setStatus("\"" + searched + "\" is not in this file")
  private def replaceInFile(): Unit = inEditor {
    val from = TextField(Some(oneLineSelection).filter(_.nonEmpty).getOrElse(searched))
    val to = TextField()
    val ok = ButtonType("Replace all", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog("Replace", "Replace in " + shortName(currentFile), VBox(12, Ui.field("Find", from), Ui.field("Replace with", to)), 420, null, ButtonType.CANCEL, ok)
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(from.textProperty().isEmpty)
    dialog.setOnShown(_ => (if from.getText.isEmpty then from else to).requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
      searched = from.getText
      changed(TextTools.replaceAll(codeArea.getText, from.getText, to.getText), "Replaced")
  }
  private def renameInFile(): Unit =
    val word = Some(oneLineSelection).filter(TextTools.isName).getOrElse {
      val text = codeArea.getText
      val at = codeArea.getCaretPosition
      def part(char: Char) = char.isLetterOrDigit || char == '_' || char == '$'
      text.take(at).reverseIterator.takeWhile(part).mkString.reverse + text.drop(at).takeWhile(part)
    }
    if !TextTools.isName(word) then setStatus("Put the cursor on a name first")
    else if help.active then renameEverywhere(word)
    else ui.prompt(s"Rename $word in this file", word, "Rename", word, renameContext(word)).filter(_ != word).foreach { name =>
      if TextTools.isName(name) then changed(TextTools.rename(codeArea.getText, word, name), "Renamed")
      else setStatus(s"\"$name\" cannot be a name")
    }
  /** Takes a Java method away only when nothing in the project names it. */
  private def safeDelete(): Unit =
    val text = codeArea.getText
    val source = Analyzer.Source(currentFile.name, currentFile.language, text)
    JavaCode.method(source, codeArea.getCurrentParagraph) match
      case _ if currentFile.language != Language.Java => setStatus("Safe Delete works for Java methods")
      case None => setStatus("Put the cursor in the method to delete")
      case Some((name, from, to)) =>
        val word = ("(?<![\\w$])" + java.util.regex.Pattern.quote(name) + "(?![\\w$])").r
        val rest = text.substring(0, from) + text.substring(to)
        val places = files.map(file => file.name -> word.findAllIn(Analyzer.blank(if file == currentFile then rest else textOf(file))).size).filter(_._2 > 0)
        if places.nonEmpty then
          ui.error(s"$name is still used", places.take(12).map((file, count) => s"$file ($count)").mkString("\n"))
        else if ui.confirm(s"Delete the method $name?", "Nothing in the project names it. Undo brings it back.", "Delete", danger = true) && codeArea.getText == text then
          imports.edit(rest)
          setStatus("Deleted " + name)

  /** What is declared by this name and where the name stands, so the person sees it before deciding. */
  private def renameContext(word: String): String =
    val here = Analyzer.Source(currentFile.name, currentFile.language, codeArea.getText)
    val declared = if here.language == Language.Java then JavaCode.symbols(Vector(here)).filter(_.name == word).map(symbol => symbol.label + "  ·  line " + (symbol.line + 1)) else Vector.empty
    val pattern = ("(?<![\\w$])" + java.util.regex.Pattern.quote(word) + "(?![\\w$])").r
    val places = files.take(1000).map(file => file.name -> pattern.findAllIn(Analyzer.blank(if file == currentFile then here.text else textOf(file))).size).filter(_._2 > 0)
    val total = places.map(_._2).sum
    (declared.take(3) :+ s"The name stands $total time${if total == 1 then "" else "s"} in ${places.size} file${if places.size == 1 then "" else "s"}:") .mkString("\n") +
      "\n" + places.take(8).map((name, count) => s"  $name ($count)").mkString("\n") + (if places.size > 8 then s"\n  and ${places.size - 8} more" else "")
  /** The program of the language finds every place, also in other files. */
  private def renameEverywhere(word: String): Unit =
    val (file, text, at) = (currentFile, codeArea.getText, codeArea.getCaretPosition)
    ui.prompt(s"Rename $word", word, "Rename", word, renameContext(word)).filter(_ != word).foreach { name =>
      if !TextTools.isName(name) then setStatus(s"\"$name\" cannot be a name")
      else help.rename(at, name) {
        case Left(reason) => setStatus(reason)
        case Right(_) if currentFile != file || codeArea.getText != text => setStatus("The text changed meanwhile. Try again")
        case Right(edits) => project.foreach { open =>
          val places = open.paths.map(_.swap)
          val (known, unknown) = edits.toVector.partition((path, _) => places.contains(path))
          val others = known.filter((path, _) => places(path) != file)
          if unknown.nonEmpty then ui.error("Cannot rename " + word, "It is also used outside of this project: " + unknown.head._1)
          else if others.isEmpty || ui.confirm(s"Rename $word in ${known.size} files?", others.map((path, _) => places(path).name).sorted.take(12).mkString("\n") + (if others.size > 12 then s"\nand ${others.size - 12} more" else "") + "\n\nThese files are saved at once.", "Rename") then
            try
              others.foreach { (path, changes) =>
                val other = places(path)
                val opened = openedFiles.contains(other)
                open.load(other)
                other.code = TextEdit(other.code, changes)
                open.save(other)
                if !opened then open.release(other)
                help.closed(path)
              }
              known.find((path, _) => places(path) == file).foreach((_, changes) => imports.edit(TextEdit(text, changes)))
              markTabs()
              if others.nonEmpty then vcs.refresh()
              setStatus(s"Renamed in ${known.size} file${if known.size == 1 then "" else "s"}")
            catch case error: Exception => ui.error("Cannot rename in every file", Option(error.getMessage).getOrElse(error.toString))
        }
      }
    }
  private def changed(result: (String, Int), what: String): Unit =
    if result._2 > 0 then replaceEditorText(result._1)
    codeArea.requestFocus()
    setStatus(if result._2 == 0 then "Nothing to change" else s"$what ${result._2} place${if result._2 == 1 then "" else "s"}, Undo brings them back")
  /** Names, indents, line breaks and imports of the open file; a rename also changes the other files. */
  private def reformat(): Unit =
    val (opened, text) = (currentFile, codeArea.getText)
    val others = if project.isEmpty then Vector.empty else files.filter(file => file != opened && (file.language == Language.Java || file.language == Language.Kotlin))
    Reformat(Analyzer.Source(opened.name, opened.language, text), others.map(file => Analyzer.Source(file.name, file.language, textOf(file)))) match
      case Left(problem) => setStatus(problem)
      case Right(result) =>
        val changedOthers = others.filter(file => result.others.contains(file.name))
        if result.text == text && changedOthers.isEmpty then setStatus(if result.kept.isEmpty then "The code already follows the conventions" else "Left as it is: " + result.kept.head)
        else if changedOthers.isEmpty || ui.confirm(s"Rename in ${changedOthers.size + 1} files?",
            result.renamed.map(_ + " → " + _).mkString("\n") + "\n\nAlso changed and saved at once:\n" + changedOthers.map(_.name).sorted.take(12).mkString("\n"), "Reformat") then
          try
            project.foreach(open => changedOthers.foreach { other =>
              val wasOpen = openedFiles.contains(other)
              open.load(other)
              other.code = result.others(other.name)
              open.save(other)
              if !wasOpen then open.release(other)
              open.paths.get(other).foreach(help.closed)
            })
            imports.edit(result.text)
            markTabs()
            if changedOthers.nonEmpty then vcs.refresh()
            val names = if result.renamed.isEmpty then "" else s", renamed ${result.renamed.size}"
            val left = result.kept.headOption.fold("")(". Left as it is: " + _)
            setStatus(s"Reformatted$names$left")
          catch case error: Exception => ui.error("Cannot reformat every file", Option(error.getMessage).getOrElse(error.toString))
  private def commentLines(): Unit =
    val mark = TextTools.commentMark(currentFile.name, currentFile.language)
    val pair = TextTools.commentPair(currentFile.name)
    if mark.isEmpty && pair.isEmpty then setStatus("This kind of file has no line comments")
    else
      val selection = codeArea.getSelection
      val lines = codeArea.getText.split("\n", -1).toVector
      val first = codeArea.offsetToPosition(selection.getStart, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      // A selection that ends at the start of a line does not mean that line.
      val last = codeArea.offsetToPosition((selection.getEnd - (if selection.getLength > 0 then 1 else 0)).max(selection.getStart), org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      replaceEditorText((lines.take(first) ++ mark.fold(TextTools.toggleComment(lines.slice(first, last + 1), pair.get))(TextTools.toggleComment(lines.slice(first, last + 1), _)) ++ lines.drop(last + 1)).mkString("\n"))
      if selection.getLength > 0 then codeArea.selectRange(first, 0, last, codeArea.getParagraphLength(last))

  /** Only the part that differs is replaced, so the cursor stays and one Undo brings everything back. */
  private def replaceEditorText(after: String): Unit =
    val before = codeArea.getText
    if before != after then
      val start = before.lazyZip(after).takeWhile(_ == _).size
      val end = before.drop(start).reverseIterator.zip(after.drop(start).reverseIterator).takeWhile(_ == _).size
      codeArea.getUndoManager.preventMerge()
      codeArea.replaceText(start, before.length - end, after.substring(start, after.length - end))
      codeArea.getUndoManager.preventMerge()

  private def goToLine(): Unit = ui.prompt("Go to line", s"1–${codeArea.getParagraphs.size()}", "Go").foreach { text =>
    text.toIntOption match
      case Some(line) => showLine(line)
      case None => setStatus("Write the number of a line")
  }
  private def showLine(line: Int): Unit =
    imports.reveal(line - 1)
    codeArea.moveTo((line - 1).max(0).min(codeArea.getParagraphs.size() - 1), 0)
    codeArea.requestFollowCaret()
    codeArea.requestFocus()
  private var annotating = false
  private var authors = (Option.empty[SourceFile], Vector.empty[BlameLine])
  private val annotatePause = javafx.animation.PauseTransition(javafx.util.Duration.millis(500))

  private def drawGutter(): Unit =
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
        line.filter(_.committed).foreach(found => who.setTooltip(Tooltip(found.commit.take(8) + "  " + found.author + "\n" + found.title)))
        HBox(who, number)
    }

  /** Git → Annotate Lines: the date and author of every line beside its number. */
  private def toggleAnnotations(): Unit =
    annotating = !annotating
    if annotating then annotate()
    else
      authors = (None, Vector.empty)
      drawGutter()

  private def annotate(): Unit = if annotating then
    val opened = currentFile
    project.flatMap(_.paths.get(opened)) match
      case None => setStatus("Open a project folder first")
      case Some(path) =>
        val text = codeArea.getText
        InBackground(Blame.of(path, text)) {
          case scala.util.Success(lines) =>
            if annotating && currentFile == opened && codeArea.getText == text then
              authors = (Some(opened), lines)
              drawGutter()
          case scala.util.Failure(error) =>
            if currentFile == opened then setStatus("No authors of lines: " + InBackground.message(error))
        }

  private var finder = Option.empty[(Project, Stage)]

  /** Edit → Find in Files: every line of the project with the text, and Replace All. */
  private def findInFiles(): Unit = project match
    case None => setStatus("Open a project folder first")
    case Some(open) =>
      val selected = oneLineSelection
      finder.filter(_._1 eq open) match
        case Some((_, window)) if window.isShowing => window.toFront()
        case _ => finder = Some(open -> finderWindow(open, selected))

  private def finderWindow(open: Project, initial: String): Stage =
    val query = TextField(initial)
    query.setPromptText("Text to find")
    val replacement = TextField()
    replacement.setPromptText("Replace with")
    val matchCase = CheckBox("Match case")
    val shape = CheckBox("By code structure")
    shape.setTooltip(Tooltip("Spaces and line ends do not matter. $a$ stands for a part of an expression, $*a$ for several:\nassertEquals($a$, $b$)"))
    val summary = Label()
    summary.getStyleClass.add("soft")
    val results = ListView[Hit]()
    results.setCellFactory(_ => new ListCell[Hit]:
      override def updateItem(hit: Hit, empty: Boolean): Unit =
        super.updateItem(hit, empty)
        setText(if empty || hit == null then null else s"${hit.file}:${hit.line}   ${hit.text}")
    )
    var asked = 0
    def search(): Unit =
      asked += 1
      val (mine, wanted, exactly, structural) = (asked, query.getText, matchCase.isSelected, shape.isSelected)
      // What is open is searched as the editor has it, the rest as it is on disk.
      val all = files.map(file => (file, open.loaded(file)))
      summary.setText("Searching…")
      def texts = all.iterator.map((file, known) => file.name -> known.getOrElse(Try(open.peek(file)).getOrElse("")))
      InBackground(if structural then Structural.search(texts, wanted) else FindInFiles.search(texts, wanted, exactly)) { found =>
        if mine == asked then
          val hits = found.getOrElse(Vector.empty)
          results.getItems.setAll(hits*)
          summary.setText(if wanted.isEmpty then "" else if hits.size >= FindInFiles.limit then s"First ${FindInFiles.limit} lines" else s"${hits.size} line${if hits.size == 1 then "" else "s"}")
      }
    def show(): Unit = Option(results.getSelectionModel.getSelectedItem).filter(_ => project.contains(open)).foreach { hit =>
      files.find(_.name == hit.file).foreach { file =>
        openFile(file)
        showLine(hit.line)
      }
    }
    val apply = Button("Replace All")
    def plural(count: Int, one: String) = s"$count $one${if count == 1 then "" else "s"}"
    def change(plan: Replacement.Plan): Unit =
      // What the editor holds is changed here; the other files are written beside the window.
      val (held, away) = plan.changes.partition(found => open.loaded(found.file).nonEmpty)
      val refused = held.flatMap { found =>
        val file = found.file
        if !open.loaded(file).contains(found.before) then Some(file -> "Changed in the meantime")
        else if file == currentFile then
          imports.edit(found.after)
          None
        else
          file.code = found.after
          Try(open.save(file)).failed.toOption.map { error =>
            file.code = found.before
            file -> Option(error.getMessage).getOrElse(error.toString)
          }
      }
      InBackground(Replacement.write(open, away)) { written =>
        val skipped = refused ++ written.fold(error => away.map(found => found.file -> error.toString), identity)
        apply.setDisable(false)
        if project.contains(open) then
          val left = skipped.map(_._1).toSet
          plan.changes.filterNot(found => left(found.file)).foreach { found =>
            // A file that was opened while it was being written shows what is on the disk now.
            if away.contains(found) && open.loaded(found.file).nonEmpty && !open.dirty(found.file) then
              open.release(found.file)
              open.load(found.file)
              if found.file == currentFile then imports.edit(found.file.code)
            open.paths.get(found.file).foreach(help.closed)
          }
          markTabs()
          vcs.refresh()
          val places = plan.changes.filterNot(found => left(found.file)).map(_.places).sum
          setStatus("Replaced " + plural(places, "place"))
          if skipped.nonEmpty then
            ui.error(plural(skipped.size, "file") + " left as before", skipped.take(12).map((file, reason) => s"${file.name}: $reason").mkString("\n"))
          search()
      }
    def replaceAll(): Unit = if project.contains(open) && !apply.isDisabled then
      val (wanted, next, exactly, structural) = (query.getText, replacement.getText, matchCase.isSelected, shape.isSelected)
      val all = files.map(file => (file, open.loaded(file)))
      apply.setDisable(true)
      summary.setText("Counting…")
      InBackground(Replacement.plan(open, all, wanted, next, exactly, structural)) { result =>
        val confirmed = result.toOption.filter(_ => project.contains(open)).filter { plan =>
          if plan.changes.isEmpty then
            summary.setText("Nothing to replace")
            false
          else
            val names = plan.changes.map(_.file.name)
            ui.confirm(s"Replace ${plural(plan.places, "place")} in ${plural(names.size, "file")}?",
              names.take(12).mkString("\n") + (if names.size > 12 then s"\nand ${names.size - 12} more" else "") +
              (if plan.unread.isEmpty then "" else s"\n\n${plural(plan.unread.size, "file")} could not be read and will not change.") +
              "\n\nFiles other than the one in front are saved at once.", "Replace All")
        }
        result.failed.foreach(error => ui.error("Cannot replace", Option(error.getMessage).getOrElse(error.toString)))
        confirmed match
          case Some(plan) => change(plan)
          case None => apply.setDisable(false)
      }

    val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(300))
    pause.setOnFinished(_ => search())
    query.textProperty().addListener((_, _, _) => pause.playFromStart())
    matchCase.setOnAction(_ => search())
    shape.setOnAction(_ =>
      matchCase.setDisable(shape.isSelected)
      search()
    )
    results.getSelectionModel.selectedItemProperty().addListener((_, _, _) => show())
    apply.setOnAction(_ => replaceAll())
    val bottom = HBox(10, replacement, apply)
    HBox.setHgrow(replacement, Priority.ALWAYS)
    val box = VBox(8, query, bottom, HBox(12, matchCase, shape, summary), results)
    box.setPadding(Insets(14))
    VBox.setVgrow(results, Priority.ALWAYS)
    val window = ui.window("Find in Files", box, 720, 520)
    window.initModality(Modality.NONE)
    // The list and the fields keep Escape for themselves, so it is taken before them.
    box.addEventFilter(KeyEvent.KEY_PRESSED, event => if event.getCode == KeyCode.ESCAPE then
      event.consume()
      window.close())
    window.show()
    query.requestFocus()
    search()
    window

  /** File → Local History: what the file in front had before its saves. */
  private def showHistory(): Unit = project.flatMap(open => open.paths.get(currentFile).map(open -> _)) match
    case None => setStatus("Open a file of a project first")
    case Some((open, path)) =>
      val (file, versions) = (currentFile, LocalHistory.usual.versions(path))
      if versions.isEmpty then setStatus("No earlier versions yet. Every save keeps one")
      else
        val format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.systemDefault())
        val list = ListView[Version](FXCollections.observableArrayList(versions*))
        list.setPrefWidth(190)
        list.setMinWidth(190)
        list.setCellFactory(_ => new ListCell[Version]:
          override def updateItem(version: Version, empty: Boolean): Unit =
            super.updateItem(version, empty)
            setText(if empty || version == null then null else format.format(java.time.Instant.ofEpochMilli(version.time)))
        )
        val view = DiffView()
        def text(): Option[String] = Option(list.getSelectionModel.getSelectedItem).flatMap(version => Try(version.text).toOption)
          .map(_.stripPrefix("\ufeff").replace("\r\n", "\n"))
        list.getSelectionModel.selectedItemProperty().addListener((_, _, _) => text().foreach { old =>
          val changes = LocalHistory.diff(old, if openedFiles.contains(file) then file.code else textOf(file))
          view.show(if changes.isEmpty then "The same as now" else changes)
        })
        val note = Label("Green lines appeared after this version, red ones were removed.")
        note.getStyleClass.add("soft")
        val restore = Button("Restore This Version")
        val row = HBox(10, list, view.pane)
        HBox.setHgrow(view.pane, Priority.ALWAYS)
        val box = VBox(8, note, row, restore)
        box.setPadding(Insets(14))
        VBox.setVgrow(row, Priority.ALWAYS)
        val window = ui.window("History of " + shortName(file), box, 820, 540)
        restore.setOnAction(_ => text().filter(_ => project.contains(open) && open.paths.contains(file)).foreach { old =>
          openFile(file)
          if currentFile == file then
            imports.edit(old)
            window.close()
            setStatus("Restored in the editor. Undo takes it back, Save writes it")
        })
        list.getSelectionModel.select(0)
        window.show()

  private var answer = Option.empty[(Stage, TextArea)]
  private var sent = 0

  /** Run → Send HTTP Request: the request of a `.http` file around the cursor, and what the server answered. */
  private def sendHttpRequest(): Unit =
    if !HttpRequests.isFile(currentFile.name) then setStatus("Open a .http file and put the cursor on a request")
    else HttpRequests.at(codeArea.getText, codeArea.getCurrentParagraph) match
      case Left(problem) => setStatus(problem)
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
        view.setText(s"${request.method} ${request.url}\n\nSending…")
        window.show()
        window.toFront()
        InBackground(HttpRequests.send(request)) { result =>
          if mine == sent then view.setText(result match
            case scala.util.Success(text) => text
            case scala.util.Failure(error) => s"${request.method} ${request.url}\n\nNot sent: " + InBackground.message(error))
        }

  private var side = Option.empty[(SideEditor, javafx.scene.control.SplitPane)]
  private val sidePause = javafx.animation.PauseTransition(javafx.util.Duration.millis(250))
  sidePause.setOnFinished(_ => side.foreach((view, _) => view.file.filter(_ == currentFile).foreach(view.show(_))))

  /** View → Split Editor: the file in front also stands beside the editor, then another tab may be chosen on either side. */
  private def toggleSplit(): Unit = if side.nonEmpty then closeSide()
  else
    val shell = editorArea.getChildren.get(0).asInstanceOf[Region]
    val view = SideEditor(takeSide, () => closeSide())
    val split = javafx.scene.control.SplitPane()
    editorArea.getChildren.set(0, split)
    split.getItems.addAll(shell, view.pane)
    split.setDividerPositions(0.5)
    view.show(currentFile, Some(codeArea.firstVisibleParToAllParIndex()))
    side = Some(view -> split)

  private def closeSide(): Unit = side.foreach { (view, split) =>
    val shell = split.getItems.asScala.find(_ ne view.pane).get
    split.getItems.clear()
    editorArea.getChildren.set(0, shell)
    side = None
    codeArea.requestFocus()
  }

  /** A click in the other file: the editor goes to that side and the file it had stays where the editor was. */
  private def takeSide(file: SourceFile, at: Int): Unit = side.foreach { (view, split) =>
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

  private lazy val cursors = MultiCaret(codeArea,
    () => project.flatMap(_.paths.get(currentFile)).flatMap(EditorConfig.of(_).indent).getOrElse("\t"), setStatus)

  private def openRecent(): Unit =
    val names = places.recent(currentFile.name).filter(name => files.exists(_.name == name))
    if names.isEmpty then setStatus("No other file was open yet")
    else imports.choose("Recent files", names, now = true)(index => files.find(_.name == names(index)).foreach(openFile))
  private def toggleBookmark(): Unit = project match
    case None => setStatus("Open a project folder first")
    case Some(open) =>
      val mark = Bookmark(currentFile.name, codeArea.getCurrentParagraph + 1)
      setStatus((if places.toggle(open.root, mark) then "Bookmark set on line " else "Bookmark removed from line ") + mark.line)
  private def showBookmarks(): Unit = project match
    case None => setStatus("Open a project folder first")
    case Some(open) =>
      val marks = places.bookmarks(open.root).filter(mark => files.exists(_.name == mark.file))
      if marks.isEmpty then setStatus("No bookmarks yet. Navigate → Toggle Bookmark marks a line")
      else imports.choose("Bookmarks", marks.map(mark => mark.file + ":" + mark.line), now = true) { index =>
        files.find(_.name == marks(index).file).foreach { file =>
          openFile(file)
          showLine(marks(index).line)
        }
      }
  private def nextProblem(): Unit =
    val lines = diagnostics.map(_.line).sorted
    lines.find(_ > codeArea.getCurrentParagraph + 1).orElse(lines.headOption) match
      case Some(line) =>
        showLine(line)
        diagnostics.find(_.line == line).foreach(problem => setStatus(problem.message))
      case None => setStatus("No problems found")
  private def resizeText(by: Int): Unit = state.fontSize.set((state.fontSize.get().toInt + by).max(12).min(16).toString)
  private def showConsole(title: String): Unit =
    bottomTabs.setVisible(true)
    consoleTabs.find(_.getText == title).foreach { tab =>
      // A tab that the setup leaves out comes when it is needed and stays until the next start.
      if !bottomTabs.getTabs.contains(tab) then
        calledTabs += title
        refreshTabs()
      bottomTabs.getSelectionModel.select(tab)
    }
  private def buildWith(task: BuildTask): Unit = project match
    case None => setStatus("Open a project folder first")
    case Some(_) if dotnet.nonEmpty =>
      showSide("dotnet")
      task match
        case BuildTask.Build => buildDotnet(None)
        case BuildTask.Test => testDotnet(None, None)
        case BuildTask.Run => runDotnet()
        case _ => dotnet.foreach(all => runs.runTool("dotnet " + task.productPrefix.toLowerCase, all.root, Vector(Vector("dotnet", if task == BuildTask.Clean then "clean" else "restore") ++ all.whole.map(_.toString)))(_ => ()))
    case Some(open) =>
      showSide("build")
      BuildTool.values.find(BuildService.descriptorExists(_, open.root)) match
        case None => setStatus("No Maven, Gradle, CMake, Cargo, Python or .NET project file in this folder")
        case Some(tool) =>
          buildToolCombo.setValue(tool)
          buildTaskCombo.setValue(task)
          runBuildTask()

  private def showShortcuts(): Unit =
    val content = VBox(6)
    menus.foreach { (title, entries) =>
      val rows = AppMenu.shortcuts(entries)
      if rows.nonEmpty then
        content.getChildren.add(label(title, "section-title"))
        rows.foreach((name, keys) => content.getChildren.add(Ui.row(label(name, ""), Ui.space(), label(AppMenu.shown(keys), "muted"))))
    }
    val scroll = ScrollPane(content)
    content.setPadding(Insets(0, 14, 0, 0))
    scroll.setFitToWidth(true)
    scroll.setPrefHeight(440)
    ui.dialog("Help", "Keyboard shortcuts", scroll, 420, null, ButtonType.CLOSE).show()
  private def showAbout(): Unit =
    val version = Option(System.getProperty("jpackage.app-version")).fold("development build")("version " + _)
    val picture = javafx.scene.image.ImageView()
    picture.imageProperty().bind(appIcon)
    picture.setFitWidth(72)
    picture.setFitHeight(72)
    ui.dialog("About", "aivrelon", Ui.row(picture, VBox(4, label(version, ""), label("Java " + System.getProperty("java.version"), "muted small"))), 360, null, ButtonType.CLOSE).show()

  private def createJvmDiagnosticsView(): VBox =
    jvmDiagnosticsOutput.setEditable(false)
    jvmDiagnosticsOutput.getStyleClass.add("terminal-output")
    targetPidInput.setPromptText("or type a PID")
    targetPidInput.setPrefWidth(150)
    jvmList.setPrefWidth(250)
    jvmList.setMinWidth(180)
    jvmList.setPlaceholder(label("No Java program is running.\nStart one and press Refresh.", "muted small"))
    jvmList.setCellFactory(_ => new ListCell[JvmProgram]:
      override protected def updateItem(program: JvmProgram, empty: Boolean): Unit =
        super.updateItem(program, empty)
        setText(if empty || program == null then null else s"${program.name}   ·   PID ${program.pid}")
        setTooltip(if empty || program == null then null else Tooltip(program.start.take(600))))
    // A click shows at once what is inside.
    jvmList.getSelectionModel.selectedItemProperty.addListener((_, _, program) => if program != null then
      targetPidInput.setText(program.pid)
      runJvmProbe(JvmProbe.HeapInfo))
    val pidRow = HBox(8, label("Running Java programs", "small"), button("Refresh", "", () => listJvms()), targetPidInput)
    pidRow.setAlignment(Pos.CENTER_LEFT)
    val probes = FlowPane(6, 6, JvmProbe.values.map(probe => button(probe.title, "", () => runJvmProbe(probe)))*)
    val analyze = button("Analyze JVM output with AI", "primary-button", () => runAiDebugAgent(inspectOnly = true))
    val note = label("Real JCMD/JFR diagnostics for a JVM owned by your user. JFR records for 60 seconds into the Build project directory. Heap growth is a hint, not proof of a leak. Demo breakpoints are separate.", "muted tiny wrap")
    probes.getChildren.add(analyze)
    val inside = HBox(8, jvmList, jvmDiagnosticsOutput)
    inside.setMinHeight(60)
    HBox.setHgrow(jvmDiagnosticsOutput, Priority.ALWAYS)
    val toolbar = VBox(6, pidRow, probes)
    jvmList.setTooltip(Tooltip(note.getText))
    val box = VBox(6, toolbar, inside)
    box.getStyleClass.add("tool-view")
    VBox.setVgrow(inside, Priority.ALWAYS)
    box

  private def listJvms(): Unit =
    val jcmd = JvmDiagnostics.jcmdIn(Paths.get(System.getProperty("java.home")))
    Try(CliRunner.start(Seq(jcmd.toString, "-l"), Paths.get(System.getProperty("user.dir")), 20.seconds)).fold(
      error => jvmDiagnosticsOutput.setText("Cannot list Java programs: " + error.getMessage),
      execution => execution.result.whenComplete((result, error) => Platform.runLater { () =>
        if error != null then jvmDiagnosticsOutput.setText("Cannot list Java programs: " + error.getMessage)
        else jvmList.getItems.setAll(JvmDiagnostics.programs(result.combinedOutput, ProcessHandle.current.pid)*)
      }))

  private def runJvmProbe(probe: JvmProbe): Unit =
    if activeJvmProbe.nonEmpty then
      setStatus("Another JVM probe is already running")
      return
    val recording = resolveUserPath(projectPathInput.getText).toAbsolutePath.normalize().resolve("aivrelon-analysis.jfr")
    JvmDiagnostics.command(Paths.get(System.getProperty("java.home")), targetPidInput.getText, probe, recording) match
      case Left(reason) => setStatus(reason)
      case Right(command) =>
        try
          if probe == JvmProbe.JfrStart then Files.createDirectories(recording.getParent)
          showConsole("JVM")
          jvmDiagnosticsOutput.setText(s"Running ${probe.title} for PID ${targetPidInput.getText.trim}…\n")
          val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 30.seconds)
          activeJvmProbe = Some(execution)
          execution.result.whenComplete((result, error) => Platform.runLater(() =>
            activeJvmProbe = None
            if error != null then jvmDiagnosticsOutput.setText(Option(error.getMessage).getOrElse(error.toString))
            else
              val output = result.combinedOutput.linesIterator.toSeq.takeRight(400).mkString("\n")
              jvmDiagnosticsOutput.setText(output + s"\n\n${probe.title} · exit ${result.exitCode}" + (if result.timedOut then " · timed out" else ""))
          ))
        catch case error: Exception =>
          activeJvmProbe = None
          jvmDiagnosticsOutput.setText(Option(error.getMessage).getOrElse(error.toString))

  private def configureTerminal(): Unit =
    terminalInput.setOnAction(_ =>
      val command = terminalInput.getText.trim
      terminalInput.clear()
      if command.nonEmpty then
        appendTerminal("❯ " + command)
        executeTerminal(command)
    )

  private def executeTerminal(command: String): Unit = TerminalParser.parse(command) match
    case TerminalCommand.Help => appendTerminal("help clear pwd ls date java -version\nkimi --version claude --version docker ps db tables run debug ai status")
    case TerminalCommand.Clear => terminalOutput.clear()
    case TerminalCommand.Pwd => appendTerminal(System.getProperty("user.dir"))
    case TerminalCommand.Ls => appendTerminal(files.filter(f => state.languageEnabled(f.language)).map(_.name).mkString("  "))
    case TerminalCommand.Date => appendTerminal(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
    case TerminalCommand.JavaVersion =>
      val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString
      runTerminalProcess(Seq(java, "-version"))
    case TerminalCommand.CliVersion(kind) => CliLocator.locate(kind, refresh = true) match
      case Some(executable) => runTerminalProcess(kind.versionCommand(executable))
      case None => appendTerminal(kind.displayName + ": command not found")
    case TerminalCommand.DockerPs => InBackground(Docker.containers())(done => appendTerminal(done.toEither.left.map(InBackground.message).flatten.fold(identity, _.map(c => f"${c.name}%-20s ${c.image}%-28s ${c.status}").mkString("\n"))))
    case TerminalCommand.DbTables => appendTerminal(databases.described.getOrElse("Open the Database panel and choose a database."))
    case TerminalCommand.Run => runCurrentFile()
    case TerminalCommand.Debug => startDebug()
    case TerminalCommand.AiStatus => appendTerminal(CliKind.values.toSeq.map(k => k.displayName + ": " + CliLocator.locate(k).getOrElse("not found")).mkString("\n"))
    case TerminalCommand.Unknown(input) => appendTerminal(s"aivrelon: command not supported: $input\nType 'help' for available commands.")

  private def runTerminalProcess(command: Seq[String]): Unit =
    appendLog("PROCESS", command.head)
    try
      val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 10.seconds)
      execution.result.whenComplete((result, error) => Platform.runLater(() =>
        if error != null then appendTerminal(error.getMessage)
        else appendTerminal(result.combinedOutput)
      ))
    catch case error: Exception => appendTerminal(error.getMessage)

  /** The program of the open file, else the one chosen in the panel. */
  private def runDotnet(): Unit = dotnet.foreach { all =>
    project.flatMap(_.paths.get(currentFile)).flatMap(all.of).filter(_.runs).orElse(dotnetPanel.current.filter(_.runs)).orElse(all.projects.find(_.runs)) match
      case Some(found) => startDotnet(found)
      case None => setStatus("No project here runs by itself. Libraries are started by their tests")
  }
  /** Reads every file of the project for leaks, lazy loading and their kind. Python is also checked by its own programs, which
    * takes a moment: `done` gets everything.
    */
  private def analyze(done: Vector[Diagnostic] => Unit): Unit =
    val wanted = Set(Language.Java, Language.Kotlin, Language.Python, Language.JavaScript, Language.TypeScript)
    analyzerProblems = Analyzer.find(files.filter(file => wanted(file.language) && state.languageEnabled(file.language) || OpenInView.isSettings(file.name)).map(file => Analyzer.Source(file.name, file.language, textOf(file))))
    showProblems()
    val python = project.filter(_ => state.languageEnabled(Language.Python) && files.exists(_.language == Language.Python) && PythonHelp.installed)
    python match
      case None => done(inspections.apply(analyzerProblems))
      case Some(open) =>
        saveOpened()
        setStatus("Checking Python…")
        InBackground(PythonHelp.check(open.root, trust.trusted(open.root))) { found =>
          if project.contains(open) then
            found.failed.foreach(error => setStatus("Python was not checked: " + InBackground.message(error)))
            projectProblems = projectProblems.filterNot(item => item.source.startsWith("Ruff") || item.source.startsWith("basedpyright")) ++ found.getOrElse(Vector.empty)
            showProblems()
            done(inspections.apply(analyzerProblems ++ found.getOrElse(Vector.empty)))
        }

  /** True when Python checks were offered and the person took them. */
  private def offerPythonChecks(): Boolean =
    project.nonEmpty && files.exists(_.language == Language.Python) && !PythonHelp.installed && {
      val install = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
      val later = ButtonType("Not now", ButtonBar.ButtonData.CANCEL_CLOSE)
      val yes = ui.choose("Python checks are not installed", "Ruff and basedpyright find mistakes before the program runs and mend many of them.\n" +
        "They are downloaded from PyPI into " + PythonHelp.home + " (about 80 MB).", Vector(install, later)) == install
      if yes then installPythonChecks()
      yes
    }
  private def installPythonChecks(): Unit = project.foreach { open =>
    runs.runTool("Python checks", open.root, PythonHelp.install) { done =>
      if done then
        help.restart()
        scheduleDiagnostics()
        setStatus("Python checks are installed")
    }
  }

  private def analyzeNow(): Unit = if project.isEmpty then setStatus("Open a project folder first") else if !offerPythonChecks() then
    analyze { found =>
      showConsole("Problems")
      setStatus(if found.isEmpty then "The analyzer found nothing. It does not see every mistake" else s"The analyzer found ${found.size} likely problem${if found.size == 1 then "" else "s"}")
    }

  /** Runs `go` when the analyzer is off, found nothing, or the person says so. */
  private def whenClear(go: () => Unit): Unit =
    if !state.analyzeBeforeRun.get() || project.isEmpty then go()
    else analyze { all =>
      // An unused name is no reason to hold the start.
      val found = all.filter(Inspections.stopsRun)
      if found.isEmpty then go()
      else
        val run = ButtonType("Run anyway", ButtonBar.ButtonData.OK_DONE)
        val look = ButtonType("Show them", ButtonBar.ButtonData.CANCEL_CLOSE)
        val first = found.take(5).map(item => "• " + item.file.getOrElse("") + ":" + item.line + "  " + item.message).mkString("\n")
        val more = if found.size > 5 then s"\n… and ${found.size - 5} more" else ""
        val answer = ui.choose(s"${found.size} likely problem${if found.size == 1 then "" else "s"} before the start", first + more, Vector(run, look))
        if answer == run then go() else showConsole("Problems")
    }

  /** The open file when it is a program, else the program of the project. */
  private def runCurrentFile(): Unit = if HttpRequests.isFile(currentFile.name) then sendHttpRequest() else whenClear(() => runProgram())

  private def runProgram(): Unit =
    val dotnetHere = currentFile.language == Language.CSharp && dotnet.exists(all => project.flatMap(_.paths.get(currentFile)).flatMap(all.of).nonEmpty)
    if dotnetHere then runDotnet()
    else if EntryPoint.runnable(currentFile) then run(currentFile)
    else if programs.nonEmpty then withMain(ask = false)
    else if dotnet.exists(_.projects.exists(_.runs)) then runDotnet()
    else if !runScript() then setStatus("No main entry point in this project")

  private def programs: Vector[SourceFile] =
    FindMain.in(files.filter(file => state.languageEnabled(file.language)), Some(currentFile.language), textOf)
  /** The text of a file, also of one that was never opened. */
  private def textOf(file: SourceFile): String =
    project.fold(file.code)(open => open.loaded(file).orElse(Try(open.peek(file)).toOption).getOrElse(""))

  /** Runs a program of the project. With several the person chooses once, and it is remembered. */
  private def withMain(ask: Boolean): Unit = project match
    case None => setStatus("Open a project folder first")
    case Some(open) =>
      val found = programs
      val key = "main." + Integer.toHexString(open.root.toString.hashCode)
      val remembered = found.find(_.name == preferences.get(key, ""))
      if found.isEmpty then setStatus("No main entry point in this project")
      else if found.size == 1 then run(found.head)
      else if !ask && remembered.nonEmpty then run(remembered.get)
      else
        val list = ListView[String]()
        list.getItems.setAll(found.map(_.name)*)
        list.getSelectionModel.select(remembered.fold(0)(found.indexOf))
        list.setPrefHeight(260)
        val start = ButtonType("Run", ButtonBar.ButtonData.OK_DONE)
        val dialog = ui.dialog("Run", "Which program?", list, 460, null, start, ButtonType.CANCEL)
        list.setOnMouseClicked(event => if event.getClickCount == 2 then
          dialog.setResult(start)
          dialog.close())
        if dialog.showAndWait().filter(_ == start).isPresent then
          found.find(_.name == list.getSelectionModel.getSelectedItem).foreach { file =>
            preferences.put(key, file.name)
            run(file)
          }

  /** A web project without a single main has its scripts. */
  private def runScript(): Boolean =
    nodes.sortBy(_.folder.getNameCount).iterator.flatMap(node => Vector("dev", "start").find(name => node.scripts.exists(_._1 == name)).map(node -> _)).nextOption().exists { (node, name) =>
      saveOpened()
      runs.runTool(node.manager.toString.toLowerCase + " run " + name, node.folder, Vector(Vector(node.manager.toString.toLowerCase, "run", name)))(_ => ())
      true
    }

  private def run(file: SourceFile): Unit =
    if !state.languageEnabled(file.language) then
      setStatus("Language module disabled: " + file.language.title)
      return
    if file.language == Language.CSharp && dotnet.exists(all => project.flatMap(_.paths.get(file)).flatMap(all.of).nonEmpty) then
      runDotnet()
      return
    val unreadable = Try(project.foreach(_.load(file))).failed.toOption
    if unreadable.nonEmpty then
      setStatus("Cannot read " + file.name + ": " + unreadable.get.getMessage)
      return
    val path = project.flatMap(_.paths.get(file))
    if path.nonEmpty && (file.language == Language.JavaScript || file.language == Language.TypeScript) then
      // It may use its neighbours and packages, so it runs where it lies.
      saveOpened()
      val folder = path.flatMap(NodeProject.of(nodes, _)).map(_.folder).getOrElse(project.get.root)
      runs.runTool("node " + file.name, folder, Vector(Vector("node", folder.relativize(path.get).toString)))(_ => ())
    else
      def neighbours = files.filter(_.language == file.language).flatMap(other => project.flatMap(_.paths.get(other)).map(SourceFile(other.name, other.language, textOf(other)) -> _))
      path.flatMap(at => InPlace.of(file, at, project.get.root, neighbours)) match
        case Some((folder, commands)) =>
          saveOpened()
          runs.runTool(file.name, folder, commands)(_ => ())
        case None => runs.runFile(file)

  /** A page of the project in Chrome, held at the breakpoints of its scripts. */
  private def debugInBrowser(): Unit = project match
    case None => setStatus("Open a folder first")
    case Some(open) =>
      NodeDebug.browser match
        case None => setStatus("Chrome, Edge or Chromium is needed to debug a page")
        case Some(browser) =>
          val here = open.paths.get(currentFile).filter(_.toString.endsWith(".html")).map(_.toUri.toString)
          ui.prompt("Debug a page in the browser", "http://localhost:3000", "Debug", here.getOrElse("http://localhost:3000"),
            "Start your server first. Breakpoints work in JavaScript files that the page loads as they are; built or TypeScript code is not mapped back.")
            .map(_.trim).filter(_.matches("(https?|file)://.+")).foreach { url =>
              saveOpened()
              showConsole("Debug")
              debugger.startBrowser(BrowserPage(url, browser), open.root)
            }

  /** Shows what every line of the open Scala file gives. */
  private def runWorksheet(): Unit =
    project.flatMap(open => open.paths.get(currentFile).map(open -> _)) match
      case Some((open, path)) if currentFile.language == Language.Scala =>
        saveOpened()
        setStatus("Running the worksheet…")
        val name = currentFile.name
        InBackground(Worksheet.run(path, open.root)) { done =>
          val result = done.toEither.left.map(InBackground.message).flatten
          setStatus(if result.isRight then "Worksheet finished" else "The worksheet did not run")
          val text = TextArea(result.fold(identity, identity))
          text.setEditable(false)
          text.getStyleClass.add("code-output")
          VBox.setVgrow(text, Priority.ALWAYS)
          ui.window("Worksheet · " + name, VBox(text), 640, 460).show()
        }
      case _ => setStatus("Open a Scala file of a project, then run the worksheet")

  /** Node.js or Java can hold these files at a line. */
  private def debuggable(file: SourceFile): Boolean = project.nonEmpty && Set(Language.JavaScript, Language.TypeScript, Language.Java, Language.Kotlin, Language.Scala, Language.Python)(file.language)
  private val debugArea = StackPane()
  private lazy val debugger: DebugPanel = DebugPanel(new DebugPanel.Ide:
    def points: Map[Path, Set[Int]] = project.fold(Map.empty)(open => open.paths.collect { case (file, path) if imports.breakpoints.get(file.name).exists(_.nonEmpty) => path -> imports.breakpoints(file.name) })
    def conditions: Map[Path, Map[Int, String]] = project.fold(Map.empty)(open => open.paths.collect { case (file, path) if imports.conditions.get(file.name).exists(_.nonEmpty) => path -> imports.conditions(file.name) })
    def stand(place: Option[(Path, Int)]): Unit = place match
      case Some((path, line)) => if bridge.openAt(path, Some(line + 1)) then imports.stand(Some(line)) else imports.stand(None)
      case None => imports.stand(None)
    def status(text: String): Unit = setStatus(text))
  /** The demo has a debugger of its own, an open project the real one. */
  private def showDebugger(): Unit = debugArea.getChildren.forEach { node =>
    node.setVisible((node eq debugger.pane) == project.nonEmpty)
    node.setManaged(node.isVisible)
  }
  private def debugProgram(arguments: Vector[String], folder: Path): Unit =
    saveOpened()
    showConsole("Debug")
    debugger.start(arguments, folder)
  /** The open file, when Node.js can run it. */
  private def debugFile(): Unit =
    val path = project.flatMap(_.paths.get(currentFile))
    if debugger.active then showConsole("Debug")
    else if !debuggable(currentFile) then setStatus("Debugging works for Java, Kotlin, Scala, Python, JavaScript and TypeScript")
    else if currentFile.language == Language.Python then for open <- project; file <- path do
      saveOpened()
      showConsole("Debug")
      debugger.startPython(PythonProgram.of(file, codeArea.getText, open.root), open.root)
    else if Set(Language.Java, Language.Kotlin, Language.Scala)(currentFile.language) then
      if !EntryPoint.runnable(currentFile) then setStatus("Open the file that has main, then start the debugger")
      else for open <- project; file <- path do
        saveOpened()
        showConsole("Debug")
        val known = files.flatMap(other => open.paths.get(other).map(other -> _))
        val sources = known.map(_._2).filter(at => at.toString.endsWith(".java") || at.toString.endsWith(".kt"))
        Try(JavaProgram.of(currentFile, file, open.root, known)) match
          case scala.util.Success(program) => debugger.startJava(program, sources)
          case scala.util.Failure(error) => setStatus(Option(error.getMessage).getOrElse(error.toString))
    else if !EntryPoint.runnable(currentFile) then setStatus("This file runs in a browser. Debug a file or a command of Node.js")
    else path.foreach(file => debugProgram(Vector(file.toString), NodeProject.of(nodes, file).map(_.folder).getOrElse(project.get.root)))

  private def startDebug(): Unit = if project.nonEmpty then debugFile() else
    showConsole("Debug")
    debugSession.start()
    if debugTimeline != null then debugTimeline.stop()
    debugTimeline = Timeline(KeyFrame(Duration.millis(850), _ =>
      debugSession.tick()
      renderDebug()
      if debugSession.snapshot.state == DebugState.Finished then debugTimeline.stop()
    ))
    debugTimeline.setCycleCount(Timeline.INDEFINITE)
    debugTimeline.play()
    renderDebug()
    setStatus("Debug session running")

  private def pauseOrResumeDebug(): Unit = if project.nonEmpty then debugger.pauseOrResume() else
    debugSession.snapshot.state match
      case DebugState.Running => debugSession.pause()
      case DebugState.Paused => debugSession.resume()
      case _ => ()
    renderDebug()

  private def stepDebug(): Unit = if project.nonEmpty then debugger.step(_.over()) else
    debugSession.step()
    renderDebug()

  private def stopDebug(): Unit = if project.nonEmpty then debugger.stop() else
    debugSession.stop()
    if debugTimeline != null then debugTimeline.stop()
    renderDebug()

  private def toggleBreakpoint(): Unit = if project.nonEmpty then imports.toggleBreakpoint(codeArea.getCurrentParagraph) else
    debugSession.toggleBreakpoint(codeArea.getCurrentParagraph + 1)
    renderDebug()

  private def renderDebug(): Unit =
    val snapshot = debugSession.snapshot
    debugStateLabel.setText(snapshot.state.toString.toUpperCase + "  ·  main.swift:" + snapshot.line)
    debugOutput.setText(snapshot.logs.map(log => s"${log.time}  ${log.level.padTo(5, ' ')}  ${log.message}").mkString("\n"))
    debugOutput.positionCaret(debugOutput.getLength)
    variableRows.setAll(snapshot.variables.toSeq.sortBy(_._1).map(VariableRow(_, _))*)
    debugPauseButton.setText(if snapshot.state == DebugState.Paused then "Resume" else "Pause")
    debugPauseButton.setDisable(snapshot.state != DebugState.Running && snapshot.state != DebugState.Paused)
    debugStepButton.setDisable(snapshot.state != DebugState.Paused)
    debugStopButton.setDisable(snapshot.state != DebugState.Running && snapshot.state != DebugState.Paused)
    appendLog("DEBUG", snapshot.state.toString + " · line " + snapshot.line)

  private def formatDebugSnapshot(): String =
    val snapshot = debugSession.snapshot
    s"state=${snapshot.state}; line=${snapshot.line}; variables=${snapshot.variables}; breakpoints=${snapshot.breakpoints}\n" +
      snapshot.logs.takeRight(20).map(log => s"${log.time} ${log.level} ${log.message}").mkString("\n")

  // My setup: the first start, presets and every setting in simple words

  private lazy val setup: SetupWindow = SetupWindow(ui, new SetupWindow.Ide:
    def current: Setup = state.setup
    private def settle(next: Setup, words: String): Unit =
      state.setup = next
      if !sideShown(sideMode) then showSide("project")
      savePreferences()
      setStatus(words)
    def take(next: Setup): Unit =
      preferences.put("setup.before", state.setup.json)
      settle(next, "Your setup is ready. Undo is in Configure → My setup")
    def before: Option[Setup] = Setup.read(preferences.get("setup.before", ""))
    def undo(): Unit = before.foreach { old =>
      preferences.remove("setup.before")
      settle(old, "The setup is as it was before the preset")
    }
    def aiOn: Boolean = state.aiEnabled.get()
    def sections: Vector[SetupSection] = setupSections
    def watched: Vector[javafx.beans.value.ObservableValue[?]] = state.languages.values.toVector ++
      Vector(state.gitPanel, state.databaseEnabled, state.dockerEnabled, state.buildPanel, state.consoleAtStart, state.tabs, state.performance, state.aiEnabled)
    def browse(url: String): Unit = getHostServices.showDocument(url)
    def seen(): Unit = preferences.put("setup.asked", "yes"))
  private def sideShown(mode: String): Boolean = mode match
    case "vcs" => state.gitPanel.get()
    case "database" => state.databaseEnabled.get()
    case "docker" => state.dockerEnabled.get()
    case "build" => state.buildPanel.get()
    case _ => true

  private def setupSections: Vector[SetupSection] =
    def check(property: javafx.beans.property.SimpleBooleanProperty) = () => linkedCheck(property, "")
    def tab(name: String) = () =>
      val box = CheckBox()
      box.setSelected(state.tabs.get()(name))
      box.setOnAction(_ => state.tabs.set(if box.isSelected then state.tabs.get() + name else state.tabs.get() - name))
      box
    def action(title: String)(work: => Unit) = () => button(title, "", () => work)
    def choice[A](values: Vector[A], now: A)(take: A => Unit)(title: A => String): ComboBox[A] =
      val box = ComboBox[A](FXCollections.observableArrayList(values*))
      box.setConverter(new javafx.util.StringConverter[A]:
        override def toString(item: A): String = if item == null then "" else title(item)
        override def fromString(text: String): A = box.getValue)
      box.setValue(now)
      box.setOnAction(_ => take(box.getValue))
      box
    def directionCard(direction: Direction): javafx.scene.Node =
      val boxes = direction.languages.map { language =>
        val box = linkedCheck(state.languages(language), language.title)
        // The same language stands in several directions, so every box follows the one setting.
        state.languages(language).addListener(javafx.beans.value.WeakChangeListener[java.lang.Boolean]({
          val follow: javafx.beans.value.ChangeListener[java.lang.Boolean] = (_, _, on) => box.setSelected(on)
          box.getProperties.put("follow", follow)
          follow
        }))
        val line = HBox(2, box)
        line.setAlignment(Pos.CENTER_LEFT)
        Ecosystem.all.get(language).foreach { kit =>
          val more = button("Tools…", "link-button", () => setup.tools(kit))
          more.setAccessibleText("Tools for " + language.title)
          line.getChildren.add(more)
        }
        line
      }
      val card = VBox(6, label(direction.title, "row-title"), label(direction.hint, "muted small wrap"), FlowPane(14, 4, boxes*))
      card.getStyleClass.add("card")
      card
    val languages = Direction.all.map(direction => SetupEntry(direction.title, direction.hint, () => directionCard(direction), whole = true,
      words = "language " + direction.languages.map(language => language.title + " " + language.extension).mkString(" ")))
    val tabHints = Map("Terminal" -> "A shell in the folder of the project", "Output" -> "Messages of builds, downloads and aivrelon", "Debug" -> "Stop at a line and look at the values", "Problems" -> "Mistakes in the code", "Logs" -> "What aivrelon and plugins do", "Metrics" -> "How much memory aivrelon takes",
      "JVM" -> "A look into a running Java or Kotlin program", "Services" -> "Programs you started", "Tests" -> "Tests of the project and how much of the code they run", "Git" -> "History and output of Git", "Pull requests" -> "Changes that wait for a review")
    def permission(title: String, hint: String, property: javafx.beans.property.SimpleBooleanProperty, rare: Boolean = false) = SetupEntry(title, hint, check(property), rare, "ai access privacy")
    Vector(
      SetupSection("Languages", "project", "What do you make? Tick the languages, and Tools… brings what they need", languages :+
        SetupEntry("Not sure?", "A preset picks languages and tools for a kind of work", action("Presets…") { Option(otherWindow).flatten.foreach(_.close()); setup.presets() })),
      SetupSection("Look", "settings", "How should it look?", Vector(
        SetupEntry("Theme", "Light, dark or colourful", () => themeChoice(), words = "dark light colour color"),
        SetupEntry("Accent", "The colour of buttons and marks", () => accentChoice(), words = "colour color"),
        SetupEntry("Size of the text", "In menus and panels", () => sizeChoice(), words = "font interface"),
        SetupEntry("Darkness", "", () => level(state.darkness, "Light", "Dark", "Darkness"), rare = true),
        SetupEntry("Theme strength", "", () => level(state.strength, "Muted", "Vivid", "Theme strength"), rare = true),
        SetupEntry("Liquid Glass", "", () => level(state.glass, "Flat", "Glass", "Liquid Glass"), rare = true),
        SetupEntry("Icon colour", "", () => level(state.iconVivid, "Muted", "Vivid", "Icon colour"), rare = true, words = "app dock"),
        SetupEntry("Icon depth", "", () => level(state.iconDepth, "Flat", "Deep", "Icon depth"), rare = true, words = "app dock"),
        SetupEntry("The app icon follows the theme", "", check(state.iconMatchesTheme), rare = true, words = "dock"))),
      SetupSection("Editor", "more", "How much should the editor help?", Vector(
        SetupEntry("Keyboard shortcuts", "The keys you are used to", () => choice(Keymap.values.toVector, Keymap.of(state.keymap.get()))(set => state.keymap.set(set.title))(_.title), words = "keys hotkeys vscode vs code jetbrains intellij keymap"),
        SetupEntry("Check for mistakes before Run", "Leaks and lazy loading of Hibernate. Likely places, not all of them", check(state.analyzeBeforeRun), words = "analyzer memory leak lazy hibernate"),
        SetupEntry("Show hints while typing", "Otherwise the list opens with Ctrl+Space only", check(state.autoComplete), words = "completion suggestions"),
        SetupEntry("Add imports while typing", "Only when one class fits. Otherwise aivrelon asks", check(state.autoImports)),
        SetupEntry("Fold imports when a file opens", "One line instead of many", check(state.foldImports)),
        SetupEntry("How much runs", "Notepad is the lightest, Full IDE shows everything", () => choice(PerformanceMode.values.toVector, state.mode)(mode => state.performance.set(mode.title))(_.title), words = "profile performance speed"),
        SetupEntry("Star instead of many imports", "From this many classes of one package", () => numberField(state.starClasses, "Star instead of many imports"), rare = true),
        SetupEntry("Star instead of many static imports", "From this many names of one class", () => numberField(state.starStatics, "Star instead of many static imports"), rare = true))),
      SetupSection("Panels", "project", "What do you want to see around the code?", Vector(
        SetupEntry("Source control", "Changes, commits and branches", check(state.gitPanel), words = "git side"),
        SetupEntry("Database", "Tables and questions to them", check(state.databaseEnabled), words = "sql side"),
        SetupEntry("Docker", "Containers and their logs", check(state.dockerEnabled), words = "side"),
        SetupEntry("Build", "Maven, Gradle, CMake, Cargo, Python and .NET", check(state.buildPanel), words = "side"),
        SetupEntry("Console below the code", "Open at the start. The button at the top opens and closes it at any time", check(state.consoleAtStart), words = "terminal")) ++
        Setup.tabs.map(name => SetupEntry(name + " tab", tabHints(name), tab(name), rare = true, words = "console"))),
      SetupSection("Plugins", "more", "Would you like to add something?", Vector(SetupEntry("Plugins", "", () => plugins.build(() => otherWindow.orNull), whole = true, words = "extensions add install"))),
      SetupSection("AI", "ai", "Do you want help from an AI?", Vector(
        SetupEntry("AI assistant", "A panel on the right where you can ask", check(state.aiEnabled), words = "chat claude chatgpt kimi"),
        SetupEntry("Who answers", "The program of the AI must be on this computer", () => { val box = ComboBox[String](choices); box.disableProperty().bind(sendButton.disableProperty()); box.setValue(state.provider.get()); box.valueProperty().bindBidirectional(state.provider); box }, words = "claude chatgpt kimi local provider"),
        permission("The AI may see your code", "The open file goes along with your question", state.aiCodeAccess),
        SetupEntry("Install and sign in", "Claude, ChatGPT or Kimi", action("AI Setup…")(openConstructor("AI Setup")), words = "claude chatgpt codex kimi login"),
        SetupEntry("What the AI may do", "Commands and changes that need your yes", action("Permissions…")(access.settings(otherWindow.orNull)), words = "access"),
        permission("The AI may see the terminal", "The last lines of it", state.aiTerminalAccess, rare = true),
        permission("The AI may see the debugger", "Its state and messages", state.aiDebugAccess, rare = true),
        permission("The AI may see the tables", "Of the Database panel", state.aiDatabaseAccess, rare = true),
        SetupEntry("AI on this computer", "Works without the internet", action("Local AI…")(localSettings(otherWindow.orNull)), rare = true, words = "ollama local"))),
      SetupSection("Git and accounts", "vcs", "Where does your code live?", HostKind.values.toVector.map(kind =>
        SetupEntry(kind.title, vcs.accounts.session(kind.domain).fold(s"To send code there and answer ${kind.pullName}s")("You are " + _.login), () =>
          val box = StackPane()
          def show(): Unit = box.getChildren.setAll(if vcs.accounts.session(kind.domain).nonEmpty then label("Signed in", "accent-text") else button("Sign in…", "", () => vcs.accounts.signIn(kind.domain)(_ => show())))
          show()
          box, words = "account login")) ++ Vector(
        SetupEntry("Bring a project from a server", "", action("Clone…")(vcs.cloneDialog()), words = "clone download repository"),
        SetupEntry("Another server", "GitLab or GitHub of a company", action("Sign in…")(vcs.accounts.signIn("")(_ => ())), rare = true, words = "account login"))),
      SetupSection("Databases and Docker", "database", "Does your program need a database or containers?", Vector(
        SetupEntry("Database panel", "Tables and questions to them. Sample tables for now", check(state.databaseEnabled), words = "sql"),
        SetupEntry("Docker panel", if Need.docker.found() then "Docker is on this computer" else "Docker was not found on this computer", check(state.dockerEnabled), words = "containers"))),
      SetupSection("Build and run", "build", "How do your projects start?", Vector(
        SetupEntry("Build panel", "Build, run and test with one press", check(state.buildPanel)),
        SetupEntry("Usual tool", "An open project decides for itself when it can", () => choice(BuildTool.values.toVector, state.tool.get().getOrElse(BuildTool.Maven))(tool => state.tool.set(Some(tool)))(_.displayName), words = "maven gradle cmake cargo python dotnet"),
        SetupEntry("New projects start with", "Chosen first in the window for a new project", () => choice(Starter.all, state.starter.get().flatMap(title => Starter.all.find(_.title == title)).getOrElse(Starter.all.head))(starter => state.starter.set(Some(starter.title)))(_.title), words = "template"),
        SetupEntry("Your own services", "Several programs that start together", action("Services…")(runs.edit()), words = "launch"),
        SetupEntry("Framework of Python", "For the Run button of the Build panel", () => choice(PythonFramework.values.toVector, state.framework.get().getOrElse(PythonFramework.FastAPI))(framework => state.framework.set(Some(framework)))(_.title), rare = true, words = "django flask fastapi")) ++
        Preset.kits.toVector.sortBy(_._2.title).map((id, kit) => SetupEntry(kit.title + " code pieces", kit.pieces.map(_.label).mkString(", "), () =>
          val box = CheckBox()
          box.setSelected(state.kits.get().contains(id))
          box.setOnAction(_ => state.kits.set(state.kits.get().filter(_ != id) ++ Option.when(box.isSelected)(id)))
          box, rare = true, words = "snippets templates " + kit.language.title))),
      SetupSection("Keys", "terminal", "Keys worth knowing", menus.flatMap((title, entries) => AppMenu.shortcuts(entries).map((name, keys) =>
        SetupEntry(name, title, () => label(AppMenu.shown(keys), "muted"), rare = !Set("Open Folder…", "Save", "Run", "Find…", "Search Files", "AI Assistant", "Console", "Commit…", "Settings…").contains(name), words = "shortcut keyboard"))).toVector))

  private def openConstructor(chosen: String = ""): Unit =
    val body = BorderPane()
    val tabs = TabPane()
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE)
    tabs.getTabs.addAll(
      Tab("Modules", constructorModules()),
      Tab("Editor", constructorEditor()),
      Tab("Performance", constructorPerformance()),
      Tab("Appearance", constructorAppearance()),
      Tab("AI Setup", constructorAiSetup()),
      Tab("AI Access", constructorPermissions()),
      Tab("Plugins", page(plugins.build(() => settingsStage)))
    )
    if PlatformTools.mac then tabs.getTabs.add(Tab("Downloads", constructorDownloads()))
    tabs.getTabs.asScala.find(_.getText == chosen).foreach(tabs.getSelectionModel.select)
    val close = button("Done", "primary-button", () => settingsStage.close())
    val mine = button("My setup…", "link-button", () =>
      settingsStage.close()
      setup.detailed())
    val presets = button("Presets…", "link-button", () =>
      settingsStage.close()
      setup.presets())
    val footer = HBox(8, label("Changes apply instantly and are saved locally", "muted small"), spacerHBox(), presets, mine, close)
    footer.setAlignment(Pos.CENTER_LEFT)
    footer.getStyleClass.add("window-footer")
    body.setCenter(tabs)
    body.setBottom(footer)
    body.getStyleClass.add("flush")
    BorderPane.setMargin(tabs, Insets(8,16,0,16))
    settingsStage = ui.window("Configure",body,820,680,root.getScene.getWindow)
    settingsStage.show()

  private def page(nodes: javafx.scene.Node*): ScrollPane =
    val content = VBox(nodes*)
    content.getStyleClass.add("page")
    val scroll = ScrollPane(content)
    scroll.setFitToWidth(true)
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    scroll

  private lazy val pluginStore = PluginStore(PluginStore.defaultRoot, preferences)
  private lazy val plugins = PluginPage(ui, pluginStore, setStatus, showPlugins, id => scripts.trouble(id).orElse(modules.trouble(id)), id =>
    val found = CompletableFuture[Option[PluginScript]]()
    Platform.runLater(() =>
      modules.stop(id)
      found.complete(scripts.release(id)))
    found.get().foreach(_.stopNow()),
    () => Option.when(careful && installedPlugins.exists(resting))(() =>
      careful = false
      syncScripts()))
  private def resting(plugin: InstalledPlugin): Boolean = plugin.state == PluginState.On && plugin.manifest.exists(_.level == PluginLevel.FullAccess)
  private lazy val scripts: PluginScripts = PluginScripts(pluginHost, work => Platform.runLater(work))
  private val panelPrefix = "plugin-panel:"
  private def panelKey(id: String): String = panelPrefix + id
  private def panelView(id: String): PluginPanelView = panelViews.getOrElseUpdate(id,
    PluginPanelView((control, value, values) => scripts.panelUsed(id, control, value, values)))

  /** Scripts rest in the Notepad profile. */
  private def syncScripts(): Unit =
    scripts.sync(installedPlugins, state.mode != PerformanceMode.Notepad)
    modules.sync(installedPlugins, state.mode != PerformanceMode.Notepad && !careful)

  private def panelNode(key: String): Option[javafx.scene.Node] = modulePanels.get(key).map(_._4)
    .orElse(Option(key.stripPrefix(panelPrefix)).filter(id => scripts.panel(id).nonEmpty).map(panelView(_).node))
  private def pluginEvent(kind: String, except: Option[String] = None): Unit =
    scripts.notify(kind, except)
    modules.notify(kind, moduleState, except)
  private def pluginWants(kind: String): Boolean = scripts.wants(kind) || modules.wants(kind)

  private case class ModuleState(file: String, language: String, text: String, selection: String, line: Int, project: Path) extends aivrelon.plugin.EditorState
  private def moduleState: ModuleState =
    val now = pluginHost.editor
    ModuleState(now.file.getOrElse(""), now.language, now.text, now.selection, now.line, now.project.orNull)

  private lazy val modules: PluginModules = PluginModules(new ModuleHost:
    def context(life: PluginLifetime): aivrelon.plugin.PluginContext = ModuleContext(life)
    def starting(): Unit =
      startGuard.begin()
      startPause.playFromStart()
    def stumbled(plugin: PluginManifest, reason: String): Unit =
      pluginHost.log(plugin, reason)
      pluginHost.message(plugin, reason.linesIterator.nextOption().getOrElse("") + " · see Logs")
    def gaveUp(plugin: PluginManifest, reason: String): Unit = pluginHost.gaveUp(plugin, reason)
    override def slow(plugin: PluginManifest, millis: Long): Unit =
      val words = s"held the window for ${(millis + 500) / 1000} s"
      appendLog("PLUGIN", plugin.name + " · " + words)
      setStatus(plugin.name + " " + words)
    // Not on the thread of the window, which the plugin holds: only the preferences are touched.
    override def hung(plugin: PluginManifest, still: Boolean): Unit =
      if still then preferences.put("hungPlugin", plugin.id) else preferences.remove("hungPlugin")
      Try(preferences.flush()))

  /** What a plugin with full access gets. */
  private final class ModuleContext(life: PluginLifetime) extends aivrelon.plugin.PluginContext:
    private val plugin = life.plugin
    private def key(id: String) = panelKey(plugin.id) + "/" + id
    private def done[A](result: Either[String, A]): A = result.fold(reason => throw IllegalStateException(reason), identity)
    private def add[A](list: java.util.List[A], item: A): Runnable =
      list.add(item)
      life.keep { list.remove(item); () }
    def addPanel(id: String, title: String, content: javafx.scene.Node): Runnable =
      require(!modulePanels.contains(key(id)), s"There is a panel \"$id\" already.")
      VBox.setVgrow(content, Priority.ALWAYS)
      modulePanels(key(id)) = (plugin, life.dir, title, content)
      refreshNavigation()
      life.keep {
        modulePanels.remove(key(id))
        sideContent.getChildren.remove(content)
        refreshNavigation()
      }
    def showPanel(id: String): Unit = if modulePanels.contains(key(id)) then showSide(key(id))
    def showInEditor(content: javafx.scene.Node): Runnable = 
      val cover = StackPane(content)
      cover.getStyleClass.add("editor-shell")
      add(editorArea.getChildren, cover)
    def addToolbarItem(item: javafx.scene.Node): Runnable = add(moduleTools.getChildren, item)
    def addStatusItem(item: javafx.scene.Node): Runnable = add(moduleStatus.getChildren, item)
    def addMenuItem(item: MenuItem): Runnable = add(codeArea.getContextMenu.getItems, item)
    def addStyle(css: String): Runnable =
      add(ForgeIde.this.root.getScene.getStylesheets, "data:text/css;charset=UTF-8;base64," + java.util.Base64.getEncoder.encodeToString(css.getBytes("UTF-8")))
    def addSyntax(extension: String, rules: java.util.LinkedHashMap[String, String]): Runnable =
      val name = extension.stripPrefix(".").toLowerCase
      val compiled = rules.asScala.toVector.map((pattern, style) => java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.MULTILINE) -> style)
      moduleSyntax += name -> compiled
      Project.added += name
      scheduleHighlight()
      life.keep {
        if moduleSyntax.get(name).exists(_ eq compiled) then
          moduleSyntax -= name
          Project.added -= name
          scheduleHighlight()
      }
    def onCommand(id: String, action: Runnable): Runnable = life.onCommand(id, action)
    def onEvent(name: String, action: java.util.function.Consumer[aivrelon.plugin.EditorState]): Runnable = life.onEvent(name, action)
    def onStop(action: Runnable): Unit = life.keep(action.run())
    def current: aivrelon.plugin.EditorState = moduleState
    def files: java.util.List[String] = pluginHost.files.asJava
    def read(file: String): String = done(pluginHost.read(file))
    def open(file: String, line: Int): Unit = done(pluginHost.open(file, Some(line)))
    def replaceText(text: String): Unit = done(pluginHost.replaceText(plugin, text))
    def replaceSelection(text: String): Unit = done(pluginHost.replaceSelection(plugin, text))
    def saveAll(): Boolean = confirmChanges(project.toVector.flatMap(_.modified))
    def filesChanged(): Unit = reloadProject()
    def message(text: String): Unit = pluginHost.message(plugin, text)
    def log(text: String): Unit = pluginHost.log(plugin, text)
    def run(command: java.util.List[String]): Unit = done(pluginHost.run(plugin, command.asScala.toVector))
    def ask(text: String): CompletableFuture[String] =
      val answer = CompletableFuture[String]()
      val started = if !pluginHost.aiReadsCode then Left("The AI may not see code. Allow code access in AI Access first.")
        else pluginHost.ask(plugin, text)(result => life.guard { result.fold(reason => answer.completeExceptionally(IllegalStateException(reason)), answer.complete); () })
      started match
        case Left(reason) => answer.completeExceptionally(IllegalStateException(reason))
        case Right(request) => life.keep(request.cancel())
      answer
    def folder: Path = life.dir
    def stage: Stage = ForgeIde.this.root.getScene.getWindow.asInstanceOf[Stage]
    def root: BorderPane = ForgeIde.this.root
    def editor: CodeArea = codeArea

  private object pluginHost extends PluginHost:
    def editor: EditorState =
      val opened = openedFiles.contains(currentFile)
      EditorState(Option.when(opened)(currentFile.name), currentFile.language.title, textVersion, codeArea.getText,
        Option(codeArea.getSelectedText).getOrElse(""), codeArea.getCurrentParagraph + 1, project.map(_.root))
    def message(plugin: PluginManifest, text: String): Unit = setStatus(plugin.name + ": " + text.linesIterator.mkString(" "))
    def log(plugin: PluginManifest, line: String): Unit = appendLog("PLUGIN", plugin.name + " · " + line)
    private def visible: Vector[SourceFile] = ForgeIde.this.files.toVector.filter(file => state.languageEnabled(file.language))
    private def find(name: String): Either[String, SourceFile] =
      visible.find(_.name == name).toRight(s"The project has no file \"$name\".")
    def files: Vector[String] = visible.map(_.name)
    def read(name: String): Either[String, String] = find(name).flatMap(file =>
      project.filterNot(_ => openedFiles.contains(file)).fold(Right(file.code))(p => Try(p.peek(file)).toEither.left.map(InBackground.message)))
    def open(name: String, line: Option[Int]): Either[String, Unit] = find(name).flatMap { file =>
      openFile(file)
      if currentFile != file then Left(s"Cannot open \"$name\".")
      else
        line.foreach { number =>
          codeArea.moveTo((number - 1).max(0).min(codeArea.getParagraphs.size() - 1), 0)
          codeArea.requestFollowCaret()
        }
        codeArea.requestFocus()
        Right(())
    }
    private def edit(plugin: PluginManifest)(work: => Unit): Either[String, Unit] =
      if !codeArea.isEditable then Left("This file cannot be edited now.")
      else
        editingPlugin = Some(plugin.id)
        try work finally editingPlugin = None
        Right(())
    def replaceText(plugin: PluginManifest, text: String): Either[String, Unit] = edit(plugin)(replaceEditorText(text.replace("\r\n", "\n")))
    def replaceSelection(plugin: PluginManifest, text: String): Either[String, Unit] = edit(plugin) {
      codeArea.getUndoManager.preventMerge()
      codeArea.replaceSelection(text.replace("\r\n", "\n"))
      codeArea.getUndoManager.preventMerge()
    }
    def run(plugin: PluginManifest, command: Vector[String]): Either[String, Unit] =
      runs.runPlugin(plugin.name + " · " + command.head, project.map(_.root).getOrElse(Paths.get(sys.props("user.home"))), command)
      Right(())
    def aiReadsCode: Boolean = state.aiCodeAccess.get()
    def ask(plugin: PluginManifest, text: String)(done: Either[String, String] => Unit): Either[String, AiRequest] =
      val provider = state.provider.get()
      if !state.aiEnabled.get() then Left("Turn on AI Assistant in Modules & Settings first.")
      else providerAction(provider).toRight(provider + " was not found.").flatMap { requestModel =>
        setStatus(plugin.name + " · asking " + provider)
        appendLog("AI", plugin.name + " asks " + provider)
        Try(requestModel(Proposals.instructions(AccessMode.Plan, Vector.empty, false) + "\n\n" + text)).toEither.left.map(InBackground.message).map { request =>
          request.result.whenComplete((result, error) => Platform.runLater(() =>
            setStatus(plugin.name + " · " + provider + " finished")
            done(
              if error != null then Left(InBackground.message(error))
              else if result.cancelled then Left("Request cancelled.")
              else if result.timedOut then Left(provider + " did not answer in time.")
              else if result.exitCode == 0 && result.stdout.trim.nonEmpty then Right(result.stdout.trim)
              else Left(provider + " could not answer: " + result.combinedOutput.take(500)))
          ))
          request
        }
      }
    def panelChanged(plugin: PluginManifest, show: Boolean): Unit =
      val key = panelKey(plugin.id)
      val known = sideButtons.get(key).flatMap(b => Option(b.getAccessibleText))
      scripts.panel(plugin.id) match
        case None => panelViews.remove(plugin.id)
        case Some(panel) => panelView(plugin.id).show(panel)
      if scripts.panel(plugin.id).map(_.title) != known then
        sideButtons.remove(key)
        refreshNavigation()
      if show then showSide(key)
    def refused(plugin: PluginManifest, reason: String, answered: Boolean): Unit =
      log(plugin, reason)
      if !answered then message(plugin, reason)
    def restarted(plugin: PluginManifest, reason: String): Unit =
      log(plugin, reason)
      message(plugin, "it stopped and was started again")
    def gaveUp(plugin: PluginManifest, reason: String): Unit =
      pluginStore.turn(plugin.id, false)
      appendLog("PLUGIN", plugin.name + " · switched off · " + reason)
      setStatus(plugin.name + " was switched off after a problem. See Settings → Plugins.")
      // Later, because this can happen while the plugins are being started.
      Platform.runLater(() => plugins.reload())

  /** Puts the commands, keys and themes of the switched-on plugins in place and takes away the rest. */
  private def showPlugins(plugins: Vector[InstalledPlugin]): Unit =
    active = ActivePlugins.from(plugins)
    installedPlugins = plugins
    val keys = root.getScene.getAccelerators
    pluginKeys.foreach(keys.remove)
    // The chosen set of shortcuts wins over a plugin that asks for the same keys.
    val mine = AppMenu.shortcuts(menus.flatMap(_._2)).map((_, keys) => PluginShortcut.normal(KeyCombination.valueOf(keys))).toSet
    pluginKeys = active.commands.flatMap(command => command.keys.filterNot(keys => mine(PluginShortcut.normal(keys))).map { combination =>
      keys.put(combination, () => runPluginCommand(command))
      combination
    })
    val menu = codeArea.getContextMenu.getItems
    menu.removeAll(pluginEntries*)
    val entries = active.in("editor-menu").map(command => Ui.item(command.title)(runPluginCommand(command)))
    pluginEntries = if entries.isEmpty then Vector.empty else SeparatorMenuItem() +: entries
    menu.addAll(pluginEntries*)
    pluginTools.getChildren.setAll(pluginButtons("toolbar", 4)*)
    pluginTools.setManaged(!pluginTools.getChildren.isEmpty)
    pluginChips.getChildren.setAll(active.in("ai-panel").map { command =>
      val chip = button(command.title, "chip-button", () => runPluginCommand(command))
      chip.setMnemonicParsing(false)
      chip.setMinWidth(0)
      chip.setMaxWidth(260)
      chip.setTooltip(Tooltip(command.hint))
      chip
    }*)
    pluginChips.setManaged(!pluginChips.getChildren.isEmpty)
    refreshCommandResults()
    refreshMenu()
    refreshNavigation()
    if state.theme.get().startsWith(ActivePlugins.themePrefix) && !active.themes.exists(_.key == state.theme.get()) then state.theme.set("aivrelon")
    else applyTheme()
    refreshThemeList()
    syncScripts()

  /** The first commands as buttons, the rest behind one more button. */
  private def pluginButtons(place: String, limit: Int): Vector[Button] =
    val found = active.in(place)
    val shown = if found.size > limit then found.take(limit - 1) else found
    val buttons = shown.map { command =>
      val b = navButton(command.hint, "more", false, () => runPluginCommand(command))
      b.setAccessibleText(command.title)
      b.setGraphic(pluginMark(command.icon, command.title))
      b
    }
    val rest = found.drop(shown.size)
    if rest.isEmpty then buttons
    else
      val more: Button = navButton("More plugin commands", "more", false, () => ())
      val menu = ContextMenu(rest.map(command => Ui.item(command.title)(runPluginCommand(command)))*)
      more.setOnAction(_ => menu.show(more, javafx.geometry.Side.BOTTOM, 0, 4))
      buttons :+ more

  private def pluginMark(icon: Option[Path], title: String): javafx.scene.Node =
    val image = icon.flatMap(path => Try(scala.util.Using.resource(Files.newInputStream(path))(
      javafx.scene.image.Image(_, 40, 40, true, true))).toOption).filterNot(_.isError)
    image match
      case Some(picture) =>
        val view = javafx.scene.image.ImageView(picture)
        view.setFitWidth(20)
        view.setFitHeight(20)
        view.setPreserveRatio(true)
        view
      case None => label(title.split("\\s+").filter(_.nonEmpty).take(2).map(word => word.substring(0, word.offsetByCodePoints(0, 1))).mkString.toUpperCase, "plugin-mark")

  private def refreshCommandResults(): Unit =
    val found = active.find(search.getText).take(6)
    commandResults.getChildren.setAll((if found.isEmpty then Vector.empty else label("Commands", "field-label") +: found.map { command =>
      val b = button(command.title, "related-file", () => runFound(command))
      b.setMnemonicParsing(false)
      b.setMinWidth(0)
      b.setMaxWidth(Double.MaxValue)
      b.setTooltip(Tooltip(command.hint))
      b
    })*)
    val own = Vector("My setup" -> (() => setup.detailed()), "Presets" -> (() => setup.presets())).filter((title, _) => search.getText.trim.length > 2 && title.toLowerCase.contains(search.getText.trim.toLowerCase))
    own.foreach((title, open) => commandResults.getChildren.add(button(title + "…", "related-file", () => { search.clear(); open() })))
    commandResults.setManaged(found.nonEmpty || own.nonEmpty)
    showSymbols()

  /** Every class and method of the project, read beside the window; a file is parsed again only when it changed. */
  private val symbolIndex = SymbolIndex()
  private var symbols = Vector.empty[JavaCode.Symbol]
  private var symbolsOf = Option.empty[(Project, Long)]
  private var readingSymbols = false
  private def readSymbols(): Unit = project.foreach { open =>
    val fresh = symbolsOf.exists((known, at) => (known eq open) && System.nanoTime() - at < 15_000_000_000L)
    if !fresh && !readingSymbols then
      readingSymbols = true
      if !symbolsOf.exists(_._1 eq open) then symbols = Vector.empty
      val held = files.map(file => (file, open.loaded(file), open.paths.get(file)))
      InBackground(symbolIndex.read(held, open.peek)) { found =>
        readingSymbols = false
        if project.contains(open) then
          symbols = found.getOrElse(Vector.empty)
          symbolsOf = Some(open -> System.nanoTime())
          refreshCommandResults()
      }
  }
  private def matchingSymbols: Vector[JavaCode.Symbol] =
    val wanted = search.getText.trim.toLowerCase
    if wanted.length < 2 then Vector.empty
    else
      def rank(name: String) = if name == wanted then 0 else if name.startsWith(wanted) then 1 else 2
      symbols.filter(_.name.toLowerCase.contains(wanted)).sortBy(symbol => (rank(symbol.name.toLowerCase), symbol.label)).take(10)
  private def openSymbol(symbol: JavaCode.Symbol): Unit =
    search.clear()
    files.find(_.name == symbol.file).foreach { file =>
      openFile(file)
      if currentFile == file then
        val row = symbol.line.min(codeArea.getParagraphs.size - 1).max(0)
        imports.reveal(row)
        codeArea.moveTo(row, codeArea.getParagraph(row).getText.indexOf(symbol.name).max(0))
        codeArea.showParagraphAtCenter(row)
        codeArea.requestFocus()
    }
  private def showSymbols(): Unit =
    if search.getText.trim.length >= 2 then readSymbols()
    val found = matchingSymbols
    if found.nonEmpty then
      commandResults.getChildren.add(label("Symbols", "field-label"))
      found.foreach { symbol =>
        val b = button(s"${symbol.label}  ·  ${symbol.file}", "related-file", () => openSymbol(symbol))
        b.setMnemonicParsing(false)
        b.setMinWidth(0)
        b.setMaxWidth(Double.MaxValue)
        commandResults.getChildren.add(b)
      }
      commandResults.setManaged(true)

  private def runFound(command: ActiveCommand): Unit =
    search.clear()
    codeArea.requestFocus()
    runPluginCommand(command)

  private def runPluginCommand(command: ActiveCommand): Unit =
    val file = currentFile
    val opened = openedFiles.contains(file)
    val context = PluginContext(
      selection = Option(codeArea.getSelectedText).getOrElse(""),
      file = Option.when(opened)(file.name),
      path = project.filter(_ => opened).map(_.root.resolve(file.name)),
      saved = !project.exists(_.dirty(file)),
      editable = opened && codeArea.isEditable,
      language = file.language.title,
      project = project.map(_.root),
      aiOn = state.aiEnabled.get() && state.mode != PerformanceMode.Notepad,
      aiReadsCode = state.aiCodeAccess.get())
    val action = command.command.action
    PluginCall.blocked(action, context) match
      case Some(reason) => setStatus(command.title + ": " + reason)
      case None => pluginAnswers(command, PluginCall.questions(action)).foreach { answers =>
        PluginCall.fill(action, context, answers) match
          case PluginCall.Script =>
            if !scripts.command(command.plugin.id, command.command.id) && !modules.command(command.plugin.id, command.command.id) then
              setStatus(command.title + (if state.mode == PerformanceMode.Notepad then ": plugins rest in the Notepad profile" else ": the plugin is not running"))
          case PluginCall.Insert(text) =>
            if currentFile == file then
              codeArea.replaceSelection(text.replace("\r\n", "\n"))
              codeArea.requestFollowCaret()
              codeArea.requestFocus()
              setStatus(command.title + " · done")
          case PluginCall.Run(program, directory) =>
            runs.runPlugin(command.plugin.name + " · " + command.title, directory, program)
          case PluginCall.Ask(text) =>
            showAi()
            refreshNavigation()
            val draft = selectedCode
            // The AI gets the selected part instead of the whole file.
            if context.aiReadsCode && context.selection.nonEmpty then selectedCode = Some(context.selection)
            sendPrompt(text, typed = false)
            selectedCode = draft
      }

  private def pluginAnswers(command: ActiveCommand, questions: Vector[String]): Option[Map[String, String]] =
    if questions.isEmpty then Some(Map.empty)
    else
      val inputs = questions.map(_ -> TextField())
      val ok = ButtonType("Continue", ButtonBar.ButtonData.OK_DONE)
      val dialog = ui.dialog(command.plugin.name, command.title, VBox(12, inputs.map((question, input) => Ui.field(question, input))*),
        420, null, ButtonType.CANCEL, ok)
      dialog.setOnShown(_ => inputs.head._2.requestFocus())
      Option.when(dialog.showAndWait().orElse(ButtonType.CANCEL) == ok)(inputs.map((question, input) => question -> input.getText).toMap)

  private def constructorModules(): ScrollPane =
    val languages = VBox(8)
    Language.values.foreach(language =>
      val check = CheckBox()
      check.setAccessibleText(language.title)
      check.setSelected(state.languageEnabled(language))
      check.setOnAction(_ =>
        state.languages(language).set(check.isSelected)
        refreshFileTree()
      )
      val row = moduleRow(language.title, Abilities.of(language), check, language.color)
      row.setUserData((language.title + " " + Abilities.of(language)).toLowerCase)
      row.managedProperty().bind(row.visibleProperty())
      languages.getChildren.add(row)
    )
    val filter = TextField()
    filter.setPromptText("Find a language, for example java or debug")
    filter.setAccessibleText("Find a language")
    filter.textProperty().addListener((_, _, text) =>
      val words = text.toLowerCase.split("\\s+").filter(_.nonEmpty)
      languages.getChildren.forEach(row => row.setVisible(words.forall(row.getUserData.toString.contains))))
    val integrations = VBox(8,
      moduleRow("Database", "Demo tables · SQL console · AI context", linkedCheck(state.databaseEnabled, ""), "#68d5db"),
      moduleRow("Docker", "Containers · logs · lifecycle controls", linkedCheck(state.dockerEnabled, ""), "#72a7ff"),
      moduleRow("AI Assistant", "ChatGPT via Codex · Kimi · Claude · voice", linkedCheck(state.aiEnabled, ""), "#c6f45d")
    )
    page(
      sectionHeader("Languages", "Enable only what you need"), filter, languages, sectionHeader("Integrations", "Every module is independent"), integrations)

  private def numberField(property: javafx.beans.property.SimpleIntegerProperty, title: String): TextField =
    val field = TextField(property.get().toString)
    field.setAccessibleText(title)
    field.setMaxWidth(84)
    field.setAlignment(Pos.CENTER_RIGHT)
    field.setTextFormatter(TextFormatter[String]((change: TextFormatter.Change) => if change.getControlNewText.matches("\\d{0,4}") then change else null))
    field.textProperty().addListener((_, _, text) => text.toIntOption.filter(_ > 0).foreach(property.set))
    // An empty field or a zero goes back to the number that is in use.
    field.focusedProperty().addListener((_, _, focused) => if !focused then field.setText(property.get().toString))
    field

  private def constructorEditor(): ScrollPane =
    page(
      sectionHeader("Hints", "From the programs that know the language"),
      explainedRow("Show hints while typing", "Otherwise the list opens with Ctrl+Space only.", linkedCheck(state.autoComplete, "")),
      sectionHeader("Imports", "They appear while you type and stay out of the way"),
      explainedRow("Add imports while typing", "Only when one class fits. Otherwise aivrelon asks which one you mean.", linkedCheck(state.autoImports, "")),
      explainedRow("Fold imports when a file opens", "One line instead of many. Click it to see them all.", linkedCheck(state.foldImports, "")),
      sectionHeader("Star imports in Java and Kotlin", "import java.util.* instead of a line for every class"),
      explainedRow("Classes of one package", "A star appears from this many imports on", numberField(state.starClasses, "Classes of one package")),
      explainedRow("Static names of one class", "The same for import static in Java", numberField(state.starStatics, "Static names of one class")),
      sectionHeader("On save", "Only when you save yourself, not when aivrelon saves before a run"),
      explainedRow("Reformat the code", "Indents and spaces. Names stay as they are.", onSaveChoice("format", Vector(Language.Java, Language.Kotlin))),
      explainedRow("Remove unused imports", "Nothing else in the file changes.", onSaveChoice("imports", Vector(Language.Java, Language.Kotlin, Language.Go))),
      sectionHeader("Rules of the open file", "What .editorconfig says"),
      label(fileRules, "wrap soft"),
      sectionHeader("Inspections", "Which mistakes the analyzer tells about in this project"),
      button("Choose inspections…", "chip-button", () => showInspections()))

  private def onSaveChoice(action: String, languages: Vector[Language]): MenuButton =
    def title = if onSave(action).isEmpty then "Off" else onSave(action).toVector.sorted.mkString(", ")
    val choice = MenuButton(title)
    languages.foreach { language =>
      val item = CheckMenuItem(language.title)
      item.setSelected(onSave(action)(language.title))
      item.setOnAction(_ =>
        val next = if item.isSelected then onSave(action) + language.title else onSave(action) - language.title
        preferences.put("onSave." + action, next.mkString(","))
        choice.setText(title)
      )
      choice.getItems.add(item)
    }
    choice.setAccessibleText("Languages for " + action + " on save")
    choice

  private def fileRules: String =
    project.flatMap(_.paths.get(currentFile)) match
      case None => "Open a file of a project to see its rules."
      case Some(path) =>
        val config = EditorConfig.of(path)
        val indent = config.indent.fold("indent as the file has it")(unit => if unit == "\t" then "tabs" else s"${unit.length} spaces")
        val ends = config.endOfLine.fold(if EditorConfig.windowsLines(path) then "CRLF" else "LF")(value => if value == "\r\n" then "CRLF" else if value == "\r" then "CR" else "LF")
        val extra = Vector(Option.when(config.trimTrailing)("spaces at the ends of lines are removed"), config.finalNewline.map(on => if on then "a last empty line is added" else "no last empty line")).flatten
        val from = EditorConfig.sources(path)
        (Vector(currentFile.language.title, indent, ends) ++ extra).mkString(" · ") + "\n" +
          (if from.isEmpty then "No .editorconfig speaks about this file." else "From " + from.mkString(", then "))

  private lazy val inspectionProfiles = mutable.Map.empty[String, Inspections.Profile]
  private def inspections: Inspections.Profile =
    val key = project.fold("none")(open => Integer.toHexString(open.root.toString.hashCode))
    inspectionProfiles.getOrElseUpdate(key, Inspections.Profile(preferences.node("inspections").node(key)))

  private def showInspections(chosen: Option[String] = None): Unit =
    val profile = inspections
    val rows = Inspections.rules.map { rule =>
      val level = ComboBox[String](FXCollections.observableArrayList(Inspections.Level.values.map(_.title).toSeq*))
      level.setValue(profile.level(rule.id).title)
      level.setAccessibleText("Level of " + rule.title)
      level.setOnAction(_ =>
        Inspections.Level.values.find(_.title == level.getValue).foreach(profile.set(rule.id, _))
        showProblems()
      )
      val row = explainedRow(rule.title, rule.example, level)
      if chosen.contains(rule.id) then row.setStyle("-fx-border-color: -forge-accent; -fx-border-width: 2;")
      row -> chosen.contains(rule.id)
    }
    val note = label("For this project only. Errors of the compiler are always shown.", "muted small wrap")
    val box = VBox(8, note +: rows.map(_._1)*)
    box.setPadding(Insets(14))
    val scroll = ScrollPane(box)
    scroll.setFitToWidth(true)
    val window = ui.window("Inspections", scroll, 640, 620)
    window.show()
    rows.zipWithIndex.collectFirst { case ((_, true), index) => scroll.setVvalue(index.toDouble / (rows.size - 1)) }

  private def explainedRow(title: String, subtitle: String, control: Control): HBox =
    control match
      case check: CheckBox => check.setAccessibleText(title)
      case _ =>
    val text = VBox(2, label(title, "row-title"), label(subtitle, "muted small wrap"))
    HBox.setHgrow(text, Priority.ALWAYS)
    val box = HBox(16, text, control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  private def constructorPerformance(): ScrollPane =
    val group = ToggleGroup()
    val box = VBox(12)
    PerformanceMode.values.foreach(mode =>
      val radio = RadioButton(mode.title)
      radio.setToggleGroup(group)
      radio.setSelected(state.mode == mode)
      radio.setOnAction(_ => state.performance.set(mode.title))
      val detail = label(mode.subtitle, "muted small wrap")
      val extras = label(mode match
        case PerformanceMode.Notepad => "No highlighting, prediction, AI/DB/Docker or glass effects"
        case PerformanceMode.Balanced => "Async highlighting · completion · enabled modules"
        case PerformanceMode.Full => "Diagnostics · metrics · debug inspector · full Liquid Glass"
      , "small wrap")
      val row = VBox(6, radio, detail, extras)
      row.getStyleClass.add("card")
      box.getChildren.add(row)
    )
    page(
      sectionHeader("Runtime profile", "Switch without restarting"), box)

  private def themeChoice(): ComboBox[String] =
    val builtIn = Vector("aivrelon", "System", "Graphite", "Light", "Ocean", "Rose", "Forest", "Contrast", "Custom")
    val themes = ComboBox[String]()
    themes.setConverter(new javafx.util.StringConverter[String]:
      override def toString(key: String): String = active.themes.find(_.key == key).fold(key)(_.title)
      override def fromString(text: String): String = text
    )
    var filling = false
    refreshThemeList = () =>
      filling = true
      themes.getItems.setAll((builtIn ++ active.themes.map(_.key))*)
      themes.setValue(state.theme.get())
      filling = false
    refreshThemeList()
    themes.setOnAction(_ =>
      if filling || themes.getValue == null then ()
      else if themes.getValue == "Custom" && customTheme.isEmpty then
        themes.setValue(state.theme.get())
        setStatus("Generate a custom theme with AI first")
      else state.theme.set(themes.getValue)
    )
    themes
  private def accentChoice(): ComboBox[String] =
    val accents = ComboBox[String](FXCollections.observableArrayList(Theme.accents.map(_._1)*))
    accents.setValue(state.accent.get())
    accents.setOnAction(_ => state.accent.set(accents.getValue))
    accents
  private def sizeChoice(): Slider =
    val size = Slider(12, 16, state.fontSize.get().toDouble)
    size.setMajorTickUnit(1)
    size.setSnapToTicks(true)
    size.setShowTickLabels(true)
    size.valueProperty().addListener((_, _, value) => state.fontSize.set(value.intValue().toString))
    size
  private def level(property: javafx.beans.property.SimpleIntegerProperty, from: String, to: String, name: String): HBox =
    val slider = Slider(0, 100, property.get())
    slider.setPrefWidth(230)
    slider.setBlockIncrement(5)
    slider.setAccessibleText(name)
    val value = label(property.get().toString + "%", "small")
    value.setMinWidth(40)
    value.setAlignment(Pos.CENTER_RIGHT)
    slider.valueProperty().addListener((_, _, v) => property.set(v.doubleValue().round.toInt))
    val moved: javafx.beans.value.ChangeListener[Number] = (_, _, now) =>
      value.setText(now.toString + "%")
      if slider.getValue.round.toInt != now.intValue then slider.setValue(now.doubleValue)
    // The slider holds the listener, so it goes away together with the window.
    slider.getProperties.put("moved", moved)
    property.addListener(javafx.beans.value.WeakChangeListener(moved))
    val box = Ui.row(label(from, "muted small"), slider, label(to, "muted small"), value)
    val follow: Runnable = () =>
      box.setDisable(state.mode == PerformanceMode.Notepad && (property eq state.glass) ||
        state.theme.get() == "Contrast" && ((property eq state.glass) || (property eq state.strength) || (property eq state.darkness)))
    follow.run()
    state.theme.addListener((_, _, _) => follow.run())
    box

  private def constructorAppearance(): ScrollPane =
    val iconPreview = javafx.scene.image.ImageView()
    iconPreview.setFitWidth(72)
    iconPreview.setFitHeight(72)
    iconPreview.imageProperty().bind(appIcon)
    val mood = TextField()
    mood.setPromptText("e.g. calm light glass with blue accents")
    val generate = button("Generate theme with AI", "", () => generateTheme(mood.getText))
    page(
      sectionHeader("Theme", "Applied to every window"),
      settingRow("Theme", themeChoice()), settingRow("Accent", accentChoice()),
      settingRow("Darkness", Ui.row(button("Original", "link-button", () => state.darkness.set(Shade.original(shaded._2))), level(state.darkness, "Light", "Dark", "Darkness"))),
      settingRow("Theme strength", level(state.strength, "Muted", "Vivid", "Theme strength")),
      settingRow("Liquid Glass", level(state.glass, "Flat", "Glass", "Liquid Glass")),
      settingRow("Interface size", sizeChoice()),
      sectionHeader("Code colours", "Apart from the colours of the window"),
      settingRow("Colours", codeColourChoice()), codeSample(),
      sectionHeader("App icon", "Shown in the Dock, in Finder and in the window"),
      settingRow("Preview", HBox(iconPreview)),
      settingRow("Icon colour", level(state.iconVivid, "Muted", "Vivid", "Icon colour")),
      settingRow("Icon depth", level(state.iconDepth, "Flat", "Deep", "Icon depth")),
      settingRow("Match theme", linkedCheck(state.iconMatchesTheme, "Use the colours of the current theme")),
      sectionHeader("AI theme", "Validated JSON · contrast checked before applying"),
      mood, generate,
      label("Notepad always uses flat panels. Contrast ignores Darkness, Theme strength and Liquid Glass to keep text sharp. Every theme remembers its own Darkness.", "muted small wrap")
    )

  private def codeColourChoice(): ComboBox[String] =
    val choice = ComboBox[String](FXCollections.observableArrayList(CodeColours.names*))
    choice.setValue(Some(preferences.get("codeColours", "")).filter(CodeColours.names.contains).getOrElse(CodeColours.fromTheme))
    choice.setAccessibleText("Colours of the code")
    choice.setOnAction(_ =>
      preferences.put("codeColours", choice.getValue)
      applyTheme()
    )
    choice

  /** A line of code in the colours that are on now. */
  private def codeSample(): HBox =
    val parts = Vector("return " -> "keyword", "greet" -> "call", "(" -> "text", "\"Hello\"" -> "string", ", " -> "text", "42" -> "number", ") " -> "text", "// sample" -> "comment")
    val box = HBox(parts.map { (word, kind) =>
      val piece = Label(word)
      piece.setStyle("-fx-font-family: monospace; -fx-text-fill: " + (if kind == "text" then "-forge-code-text" else "-forge-syn-" + kind) + ";")
      piece.setMinWidth(Region.USE_PREF_SIZE)
      piece
    }*)
    box.setStyle("-fx-background-color: -forge-code-bg; -fx-background-radius: 8; -fx-padding: 12;")
    box

  private def constructorPermissions(): ScrollPane =
    val providers = ComboBox[String](choices)
    providers.disableProperty().bind(sendButton.disableProperty())
    providers.setValue(state.provider.get())
    providers.valueProperty().bindBidirectional(state.provider)
    page(
      sectionHeader("AI actions", "Per-project access and remembered approvals"),
      button("Action permissions…","primary-button",() => access.settings(settingsStage)),
      sectionHeader("Provider", "Local models and installed CLIs"), settingRow("Active adapter", providers),
      button("Local AI…", "", () => localSettings(settingsStage)),
      button("Check AI providers", "", () => checkCliVersions()),
      sectionHeader("Read-only context", "Every data type can be disabled"),
      linkedCheck(state.aiCodeAccess, "Active file and selected code"),
      linkedCheck(state.aiDatabaseAccess, "Database table and column names"),
      linkedCheck(state.aiTerminalAccess, "Recent terminal output"),
      linkedCheck(state.aiDebugAccess, "Debugger state and logs"),
      label("Context switches control what aivrelon sends. External providers also have their own settings. Commands run with your user permissions.", "muted small wrap")
    )

  private def constructorDownloads(): ScrollPane =
    val resources = ComboBox[InstallResource](FXCollections.observableArrayList(InstallResource.values*))
    resources.setValue(InstallResource.Jdk25)
    resources.setMaxWidth(Double.MaxValue)
    val target = TextField(Paths.get(System.getProperty("user.home"), "ForgeSDKs").toString)
    val browse = button("Browse", "", () =>
      val chooser = DirectoryChooser()
      chooser.setTitle("Select installation directory")
      val directory = chooser.showDialog(root.getScene.getWindow)
      if directory != null then target.setText(directory.getAbsolutePath)
    )
    val targetRow = HBox(6, target, browse)
    HBox.setHgrow(target, Priority.ALWAYS)
    val install = button("Install", "primary-button", () => startResourceInstall(resources.getValue, target.getText))
    val cancel = button("Cancel download", "", () => cancelDownload())
    val coordinates = TextField()
    coordinates.setPromptText("org.apache.commons:commons-lang3:3.20.0")
    val library = button("Resolve library", "", () => startLibraryDownload(coordinates.getText, target.getText))
    page(
      sectionHeader("Download center", "SDKs and libraries stay inside your chosen directory"),
      label("Language or SDK", "small"), resources,
      label("Installation directory", "small"), targetRow,
      HBox(8, install, cancel),
      label("JDK 25/21 · Go · Kotlin · Python via uv · Rust via rustup\nXcode opens Apple's official system installer when required.", "muted small wrap"),
      sectionHeader("Maven library", "group:artifact:version · transitive dependencies included"),
      coordinates, library,
      label("No system Java or shell PATH is changed. Maven artifacts use an isolated Coursier cache in the selected directory. Progress and exact CLI errors appear in Terminal.", "muted small wrap")
    )

  private def resolveUserPath(raw: String): Path =
    val value = Option(raw).getOrElse("").trim
    if value == "~" then Paths.get(System.getProperty("user.home"))
    else if value.startsWith("~/") then Paths.get(System.getProperty("user.home"), value.drop(2))
    else Paths.get(value)

  private def scalaCliPath(): Option[Path] =
    val sourcePath = Try(Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)).toOption
    val candidates = Seq(
      sys.env.get("AIVRELON_HOME").map(path => Paths.get(path, ".tools")),
      Some(Paths.get(System.getProperty("user.dir"), ".tools")),
      sourcePath.map(path => (if Files.isDirectory(path) then path else path.getParent).resolve("tools"))
    ).flatten.flatMap(folder => Seq("scala-cli", "scala-cli.exe").map(folder.resolve))
    candidates.find(Files.isExecutable(_))

  private def startResourceInstall(resource: InstallResource, rawTarget: String): Unit =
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
        catch case error: Exception => setStatus(Option(error.getMessage).getOrElse(error.toString))

  private def startLibraryDownload(value: String, rawTarget: String): Unit =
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

  private def runDownloadSteps(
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
          setStatus(Option(error.getMessage).getOrElse(error.toString))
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
      setStatus(Option(error.getMessage).getOrElse(error.toString))

  private def cancelDownload(): Unit =
    if downloadRunning then
      downloadCancelled = true
      activeDownload.foreach(_.cancel())
      setStatus("Cancelling download…")

  private def generateTheme(mood: String): Unit =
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

  private def linkedCheck(property: javafx.beans.property.SimpleBooleanProperty, title: String): CheckBox =
    val check = CheckBox(title)
    check.setSelected(property.get())
    check.setOnAction(_ => property.set(check.isSelected))
    check

  private def moduleRow(title: String, subtitle: String, control: Control, color: String): HBox =
    val icon = squircle(title.take(1), "module-squircle", "module-glyph")
    icon.setStyle("-forge-module-color: " + color)
    val text = VBox(2, label(title, "row-title"), label(subtitle, "muted small"))
    val box = HBox(12, icon, text, spacerHBox(), control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  private def settingRow(title: String, control: Region): HBox =
    val box = HBox(16, label(title, "row-title"), spacerHBox(), control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  private def applyAppearance(): Unit =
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
    applyTheme()
    updateMetrics()
    refreshAiVisibility()
    refreshNavigation()
    if codeArea != null then
      scheduleHighlight()
      scheduleDiagnostics()

  /** The preview follows at once, the Dock and the bundle when the sliders rest. */
  private def refreshIcon(tokens: Theme.Tokens, light: Boolean): Unit =
    val look = AppIcon.look(Option.when(state.iconMatchesTheme.get())(tokens), light, state.iconVivid.get() / 100.0, state.iconDepth.get() / 100.0)
    if !iconLook.contains(look) then
      val first = iconLook.isEmpty
      iconLook = Some(look)
      appIcon.set(AppIcon.fx(256, look))
      iconPause.setOnFinished(_ => iconWorker.execute(() => Try {
        AppIcon.showInDock(look)
        if PlatformTools.linux && System.getProperty("jpackage.app-path") != null then AppIcon.keepInMenu(look, !first)
        // An untouched app is left as it was installed. After an update the chosen icon is put back.
        AppIcon.bundle.foreach(app =>
          if !first || preferences.getBoolean("icon.kept", false) && !AppIcon.hasCustomIcon(app) then
            if AppIcon.keep(app, look) then preferences.putBoolean("icon.kept", true)
        )
      }))
      iconPause.playFromStart()

  /** The theme that the Darkness slider belongs to now: its name and its original colours. */
  private var shaded: (String, Palette) = ("", null)
  private def darknessKey: String = ("darkness." + shaded._1).take(Preferences.MAX_KEY_LENGTH)
  private def keepDarkness(): Unit = if shaded._2 != null then
    if state.darkness.get() == Shade.original(shaded._2) then preferences.remove(darknessKey) else preferences.putInt(darknessKey, state.darkness.get())
  private def changeDarkness(by: Int): Unit =
    if shaded._2.flat then setStatus("Contrast stays as it is, to keep text sharp") else state.darkness.set((state.darkness.get() + by).max(0).min(100))

  /** Colours only, cheap enough to run on every slider step. */
  private def applyTheme(): Unit =
    // The terminal draws itself, so it must be told that the colours changed.
    Platform.runLater(() => terminalView.requestLayout())
    val custom = if state.theme.get() == "Custom" then customTheme else active.themes.find(_.key == state.theme.get()).map(_.theme)
    val name = state.theme.get() match
      case "aivrelon" => if state.mode == PerformanceMode.Full then "Graphite" else "Light"
      case "System" => if systemDark then "Graphite" else "Light"
      case other => other
    val made = custom.map(Theme.custom).getOrElse(Theme.palettes.getOrElse(name,Theme.palettes("Graphite")))
    if shaded._1 != name || shaded._2 != made then
      shaded = (name, made)
      state.darkness.set(preferences.getInt(darknessKey, Shade.original(made)).max(0).min(100))
    val palette = Shade(made, state.darkness.get())
    val accent = custom.map(_.accent).getOrElse(Theme.accents.toMap.getOrElse(state.accent.get(),"#9b8afb"))
    val glass = if state.mode == PerformanceMode.Notepad then 0.0 else state.glass.get() / 100.0
    val colours = CodeColours.of(preferences.get("codeColours", ""), palette.light)
    val tokens = Theme.Tokens(palette.copy(syntax = palette.syntax ++ colours),accent,glass,state.strength.get() / 100.0)
    themeTokens = tokens.variables
    refreshIcon(tokens, palette.light)
    val style = tokens.style(state.fontSize.get())
    ui.roots.foreach { target =>
      target.getStyleClass.removeIf(c => c.startsWith("theme-") || c.startsWith("performance-"))
      target.getStyleClass.addAll(if palette.light then "theme-light" else "theme-dark",
        "performance-" + state.mode.title.toLowerCase.replace(" ", "-"))
      target.setStyle(style)
    }

  private def updateMetrics(): Unit =
    metricsLabel.setText(s"RUNTIME\nJDK ${System.getProperty("java.version")} · Scala 3 · JavaFX\n\n${memoryHistory.summary}\n\nPROFILE\n${state.mode.title}\n${state.mode.subtitle}\n\nMODULES\nLanguages: ${state.languages.count(_._2.get())}/${Language.values.length}\nDatabase: ${state.databaseEnabled.get()}\nDocker: ${state.dockerEnabled.get()}\nAI: ${state.aiEnabled.get()}\n\nEDITOR\nSyntax highlighting: ${state.mode != PerformanceMode.Notepad}\nDiagnostics: ${state.mode != PerformanceMode.Notepad}\nPrediction: ${state.mode != PerformanceMode.Notepad}")

  private def loadPreferences(): Unit =
    Language.values.foreach(language => state.languages(language).set(preferences.getBoolean("lang." + language.title, true)))
    state.databaseEnabled.set(preferences.getBoolean("database", true))
    state.dockerEnabled.set(preferences.getBoolean("docker", true))
    state.aiEnabled.set(preferences.getBoolean("ai", true))
    state.aiCodeAccess.set(preferences.getBoolean("ai.code", true))
    state.aiDatabaseAccess.set(preferences.getBoolean("ai.database", true))
    state.aiTerminalAccess.set(preferences.getBoolean("ai.terminal", true))
    state.aiDebugAccess.set(preferences.getBoolean("ai.debug", true))
    state.provider.set(if preferences.getBoolean("codexAdapter", false) then preferences.get("provider", "ChatGPT") else "ChatGPT")
    state.performance.set(preferences.get("performance", PerformanceMode.Balanced.title))
    state.theme.set(preferences.get("theme", "System"))
    customTheme = ThemeContract.parse(preferences.get("customTheme", "")).toOption
    if state.theme.get() == "Custom" && customTheme.isEmpty then state.theme.set("Graphite")
    if state.theme.get() == "Luma" then state.theme.set("aivrelon")
    if !preferences.getBoolean("aivrelonDesign", preferences.getBoolean("lumaDesign", false)) && state.theme.get() != "Custom" then state.theme.set("aivrelon")
    state.accent.set(preferences.get("accent", "Violet"))
    state.fontSize.set(preferences.get("fontSize", "13"))
    state.glass.set(preferences.getInt("glass", 75).max(0).min(100))
    state.strength.set(preferences.getInt("strength", 100).max(0).min(100))
    state.iconVivid.set(preferences.getInt("icon.vivid", 100).max(0).min(100))
    state.iconDepth.set(preferences.getInt("icon.depth", 0).max(0).min(100))
    state.iconMatchesTheme.set(preferences.getBoolean("icon.theme", true))
    state.autoComplete.set(preferences.getBoolean("complete.auto", true))
    state.analyzeBeforeRun.set(preferences.getBoolean("analyze.run", false))
    state.keymap.set(Keymap.of(preferences.get("keys.set", "")).title)
    state.autoImports.set(preferences.getBoolean("imports.auto", true))
    state.foldImports.set(preferences.getBoolean("imports.fold", true))
    state.starClasses.set(preferences.getInt("imports.star", StarLimits.usual).max(1))
    state.starStatics.set(preferences.getInt("imports.star.static", StarLimits.usual).max(1))
    // Only somebody who never used aivrelon gets the simple view. Everybody else keeps what they had.
    val fresh = Vector("performance", "aivrelonDesign", "lumaDesign", "setup.asked").forall(preferences.get(_, null) == null)
    if fresh then
      state.setup = Setup.simple
      Seq(state.aiEnabled, state.aiCodeAccess, state.aiDatabaseAccess, state.aiTerminalAccess, state.aiDebugAccess).foreach(_.set(false))
      preferences.put("setup.asked", "no")
    else Setup.read(preferences.get("setup", "")).foreach(state.kept)
    state.languages.values.foreach(_.addListener((_, _, _) => { refreshFileTree(); updateRelated() }))
    Seq(state.gitPanel, state.buildPanel).foreach(_.addListener((_, _, _) => refreshNavigation()))
    state.tabs.addListener((_, _, _) =>
      calledTabs = Set.empty
      refreshTabs())
    state.consoleAtStart.addListener((_, _, now) => bottomTabs.setVisible(now))
    state.tool.addListener((_, _, now) => now.foreach(buildToolCombo.setValue))
    state.framework.addListener((_, _, now) => now.foreach(pythonFrameworkCombo.setValue))
    Seq(state.databaseEnabled, state.dockerEnabled, state.aiEnabled).foreach(_.addListener((_, _, _) =>
      refreshNavigation()
      refreshAiVisibility()
      updateMetrics()
    ))
    state.performance.addListener((_, _, _) =>
      syncScripts()
      applyAppearance()
    )
    state.theme.addListener((_, _, _) => applyAppearance())
    CliLocator.chosen = chosenAi
    state.keymap.addListener((_, _, _) => showPlugins(installedPlugins))
    state.accent.addListener((_, _, _) => applyTheme())
    state.fontSize.addListener((_, _, _) => applyTheme())
    state.glass.addListener((_, _, _) => applyTheme())
    state.fontSize.addListener((_, _, size) => terminalView.resizeText(size.toDouble - 1))
    state.strength.addListener((_, _, _) => applyTheme())
    state.darkness.addListener((_, _, _) =>
      keepDarkness()
      applyTheme())
    state.iconVivid.addListener((_, _, _) => applyTheme())
    state.iconDepth.addListener((_, _, _) => applyTheme())
    state.iconMatchesTheme.addListener((_, _, _) => applyTheme())

  private def savePreferences(): Unit =
    preferences.put("setup", state.setup.json)
    Language.values.foreach(language => preferences.putBoolean("lang." + language.title, state.languageEnabled(language)))
    preferences.putBoolean("database", state.databaseEnabled.get())
    preferences.putBoolean("docker", state.dockerEnabled.get())
    preferences.putBoolean("ai", state.aiEnabled.get())
    preferences.putBoolean("ai.code", state.aiCodeAccess.get())
    preferences.putBoolean("ai.database", state.aiDatabaseAccess.get())
    preferences.putBoolean("ai.terminal", state.aiTerminalAccess.get())
    preferences.putBoolean("ai.debug", state.aiDebugAccess.get())
    preferences.putBoolean("codexAdapter", true)
    preferences.put("provider", state.provider.get())
    preferences.putBoolean("aivrelonDesign", true)
    preferences.put("performance", state.performance.get())
    preferences.put("theme", state.theme.get())
    customTheme.foreach(theme => preferences.put("customTheme", theme.serialized))
    preferences.put("accent", state.accent.get())
    preferences.put("fontSize", state.fontSize.get())
    preferences.putInt("glass", state.glass.get())
    preferences.putInt("strength", state.strength.get())
    preferences.putInt("icon.vivid", state.iconVivid.get())
    preferences.putInt("icon.depth", state.iconDepth.get())
    preferences.putBoolean("icon.theme", state.iconMatchesTheme.get())
    preferences.putBoolean("complete.auto", state.autoComplete.get())
    preferences.putBoolean("analyze.run", state.analyzeBeforeRun.get())
    preferences.put("keys.set", state.keymap.get())
    preferences.putBoolean("imports.auto", state.autoImports.get())
    preferences.putBoolean("imports.fold", state.foldImports.get())
    preferences.putInt("imports.star", state.starClasses.get())
    preferences.putInt("imports.star.static", state.starStatics.get())
    preferences.flush()

  private def shutdown(): Unit =
    rememberSession()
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
    activeJvmProbe.foreach(_.cancel())
    activeJvmProbe = None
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

  private def appendTerminal(text: String): Unit =
    val updated = (terminalOutput.getText + (if terminalOutput.getText.isEmpty then "" else "\n") + text).linesIterator.toSeq.takeRight(300).mkString("\n")
    terminalOutput.setText(updated)
    terminalOutput.positionCaret(updated.length)

  private def nativeHelper(): Path =
    val sourcePath = Try(Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)).toOption
    val candidates = Seq(
      sys.env.get("AIVRELON_HOME").map(Paths.get(_)),
      Some(Paths.get(System.getProperty("user.dir"))),
      sourcePath.map(path => if Files.isDirectory(path) then path else path.getParent)
    ).flatten.flatMap(base => Seq(base.resolve("native/VoiceCapture"), base.resolve("../native/VoiceCapture").normalize()))
    candidates.find(path => Files.isExecutable(path)).orElse(candidates.headOption).getOrElse(Paths.get("native/VoiceCapture"))

  private def appendLog(level: String, message: String): Unit =
    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    val updated = (logsOutput.getText + s"$time  $level  $message\n").linesIterator.toSeq.takeRight(300).mkString("\n")
    logsOutput.setText(updated)

  private def setStatus(text: String): Unit = state.status.set(UiText(text))

  private def sectionHeader(title: String, subtitle: String): VBox = VBox(2, label(title, "section-title"), label(subtitle, "muted small wrap"))
  private def label(text: String, classes: String): Label = Ui.label(text,classes)
  private def button(text: String, classes: String, action: () => Unit): Button = Ui.button(text,classes)(action())
  private def spacerHBox(): HBox =
    val result = HBox()
    HBox.setHgrow(result, Priority.ALWAYS)
    result
  private def stringColumn(title: String, value: VariableRow => String): TableColumn[VariableRow, String] =
    val column = TableColumn[VariableRow, String](title)
    column.setCellValueFactory(data => ReadOnlyStringWrapper(value(data.getValue)))
    column
  private def squircle(glyph: String, shapeClass: String, glyphClass: String): StackPane =
    val shape = SVGPath()
    shape.setContent("M14 0 C4 0 0 4 0 14 L0 30 C0 40 4 44 14 44 L30 44 C40 44 44 40 44 30 L44 14 C44 4 40 0 30 0 Z")
    shape.getStyleClass.add(shapeClass)
    val text = label(glyph, glyphClass)
    val pane = StackPane(shape, text)
    pane.setPrefSize(44, 44)
    pane.setMaxSize(44, 44)
    pane
