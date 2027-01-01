package forge
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import java.util.prefs.Preferences
import scala.util.Try

/** The launcher of programs: the open file, the program of the project, its scripts, a .NET project, a Scala worksheet,
  * a page in the browser, and the JVM tab. A component of the main window: it knows only what the window gives it
  * (`Launcher.Window`); the programs themselves run in the Run panel (`RunPanel`).
  *
  * @param preferences
  *   where the program chosen for a project is remembered
  */
private[forge] final class Launcher(window: Launcher.Window, runs: RunPanel, ui: Ui, preferences: Preferences):
  /** The JVM tab: the Java programs that run now. */
  lazy val jvm: JvmPanel = JvmPanel(new JvmPanel.Ide:
    def recording: Path = Downloads.userPath(window.folder).toAbsolutePath.normalize().resolve("aivrelon-analysis.jfr")
    def show(): Unit = window.console("JVM")
    def analyze(): Unit = window.analyzeJvm()
    def status(text: String): Unit = window.status(text))

  private lazy val mains = Tasks.Latest()
  private lazy val placing = Tasks.Latest()

  /** The open file when it is a program, else the program of the project. */
  def current(): Unit =
    if HttpRequests.isFile(window.file.name) then window.sendRequest() else window.whenClear(() => program())

  /** The open file when it runs by itself, else a program of the project, else its script. */
  def program(): Unit =
    val file = window.file
    if byBuild(file) then dotnet()
    else if EntryPoint.runnable(file) then run(file)
    else
      programs { found =>
        if found.nonEmpty then choose(found, ask = false)
        else if window.dotnet.exists(_.projects.exists(_.runs)) then dotnet()
        else if !script() then window.status("No main entry point in this project")
      }

  /** The programs of the project; the files are read beside the window. */
  def programs(done: Vector[SourceFile] => Unit): Unit =
    val (opened, first) = (window.project, Some(window.file.language))
    val read = window.files.filter(file => window.enabled(file.language))
    val text = window.texts
    mains(_ => FindMain.in(read, first, text))(found =>
      if window.project == opened then done(found.getOrElse(Vector.empty))
    )

  /** Runs a program of the project. With several the person chooses once, and it is remembered. */
  def withMain(ask: Boolean): Unit = window.project match
    case None    => window.status("Open a project folder first")
    case Some(_) => programs(choose(_, ask))

  /** `start` runs the program chosen: `run`, or the debugger, which looks for its program the same way. */
  def choose(
    found: Vector[SourceFile],
    ask: Boolean,
    start: SourceFile => Unit = run(_),
    word: String = "Run"
  ): Unit = window.project.foreach { open =>
    val chosen = Settings.main(open.root)
    val remembered = found.find(_.name == chosen(preferences))
    if found.isEmpty then window.status("No main entry point in this project")
    else if found.size == 1 then start(found.head)
    else if !ask && remembered.nonEmpty then start(remembered.get)
    else
      val list = ListView[String]()
      list.getItems.setAll(found.map(_.name)*)
      list.getSelectionModel.select(remembered.fold(0)(found.indexOf))
      list.setPrefHeight(260)
      val go = ButtonType(word, ButtonBar.ButtonData.OK_DONE)
      val dialog = ui.dialog(word, "Which program?", list, 460, null, go, ButtonType.CANCEL)
      list.setOnMouseClicked(event =>
        if event.getClickCount == 2 then
          dialog.setResult(go)
          dialog.close()
      )
      if dialog.showAndWait().filter(_ == go).isPresent then
        found.find(_.name == list.getSelectionModel.getSelectedItem).foreach { file =>
          chosen(preferences) = file.name
          start(file)
        }
  }

  /** A web project without a single main has its scripts: `dev`, else `start`, of the outermost package. */
  def script(): Boolean =
    window.nodes.sortBy(_.folder.getNameCount).iterator.flatMap(node =>
      Vector("dev", "start").find(name => node.scripts.exists(_._1 == name)).map(node -> _)
    ).nextOption().exists { (node, name) =>
      if window.saveOpened() then
        runs.runTool(
          node.manager.toString.toLowerCase + " run " + name,
          node.folder,
          Vector(Vector(node.manager.toString.toLowerCase, "run", name))
        )(_ => ())
      true
    }

  /** The .NET program of the open file, else the one chosen in the .NET panel. */
  def dotnet(): Unit = window.dotnet.foreach { all =>
    window.project.flatMap(_.paths.get(window.file)).flatMap(all.of).filter(_.runs)
      .orElse(window.dotnetChosen.filter(_.runs)).orElse(all.projects.find(_.runs)) match
      case Some(found) => window.startDotnet(found)
      case None        => window.status("No project here runs by itself. Libraries are started by their tests")
  }

  /** Runs one file: in its place in the project when its language knows how, else on its own. */
  def run(file: SourceFile): Unit =
    if !window.enabled(file.language) then
      window.status("Language module disabled: " + file.language.title)
      return
    if byBuild(file) then
      dotnet()
      return
    val opened = window.project
    val unreadable = Try(opened.foreach(_.load(file))).failed.toOption
    if unreadable.nonEmpty then
      window.status("Cannot read " + file.name + ": " + unreadable.get.getMessage)
      return
    val path = opened.flatMap(_.paths.get(file))
    val others = window.files.filter(_.language == file.language)
      .flatMap(other => opened.flatMap(_.paths.get(other)).map(other -> _))
    val text = window.texts
    val models = this.models
    path match
      case None     => runs.runFile(file)
      case Some(at) =>
        placing(_ =>
          InPlace.of(
            file,
            at,
            opened.get.root,
            others.map((other, path) => SourceFile(other.name, other.language, text(other)) -> path),
            models
          )
        ) { placed =>
          if window.project == opened then
            placed.toOption.flatten match
              case Some((folder, commands)) =>
                window.whenSaved:
                  runs.runTool(LanguageSupport.of(file.language).running.title(file), folder, commands)(_ => ())
              case None => runs.runFile(file)
        }

  /** The builds of the project that the window knows, for a language to choose how its file runs. */
  def models: ProjectModels = ProjectModels(window.nodes, window.dotnet)

  /** Whether a build of the project (a .NET project) starts the program instead of the file. */
  private def byBuild(file: SourceFile): Boolean =
    val path = window.project.flatMap(_.paths.get(file))
    path.nonEmpty && LanguageSupport.of(file.language).running.byBuild(path, models)

  /** A page of the project in Chrome, held at the breakpoints of its scripts. */
  def inBrowser(): Unit = window.project match
    case None       => window.status("Open a folder first")
    case Some(open) =>
      window.browser match
        case None          => window.status("Chrome, Edge or Chromium is needed to debug a page")
        case Some(browser) =>
          val here = open.paths.get(window.file).filter(_.toString.endsWith(".html")).map(_.toUri.toString)
          ui.prompt(
            "Debug a page in the browser",
            "http://localhost:3000",
            "Debug",
            here.getOrElse("http://localhost:3000"),
            "Start your server first. Breakpoints work in JavaScript files that the page loads as they are; built or TypeScript code is not mapped back."
          )
            .map(_.trim).filter(_.matches("(https?|file)://.+")).foreach { url =>
              window.whenSaved:
                window.console("Debug")
                window.debugPage(BrowserPage(url, browser), open.root)
            }

  /** Shows what every line of the open Scala file gives. */
  def worksheet(): Unit =
    val file = window.file
    val worksheet = LanguageSupport.of(file.language).running.worksheet
    window.project.flatMap(open => open.paths.get(file).map(open -> _)).zip(worksheet) match
      case Some(((open, path), show)) =>
        window.whenSaved:
          window.status("Running the worksheet…")
          InBackground(show(path, open.root)) { done =>
            val result = done.toEither.left.map(InBackground.message).flatten
            window.status(if result.isRight then "Worksheet finished" else "The worksheet did not run")
            val text = TextArea(result.fold(identity, identity))
            text.setEditable(false)
            text.getStyleClass.add("code-output")
            VBox.setVgrow(text, Priority.ALWAYS)
            ui.window("Worksheet · " + file.name, VBox(text), 640, 460).show()
          }
      case _ => window.status("Open a Scala file of a project, then run the worksheet")

  /** The JVM tab's work stops with the window. */
  def close(): Unit = jvm.cancel()

private[forge] object Launcher:
  /** What the launcher asks of the window. */
  trait Window:
    def project: Option[Project]

    /** The file in the editor. */
    def file: SourceFile

    /** The files of the project, or of the demo, and whether the module of a language is on. */
    def files: Vector[SourceFile]
    def enabled(language: Language): Boolean

    /** Texts for work beside the window (`IdeRunning.textsBeside`). */
    def texts: SourceFile => String

    /** The packages of Node.js and the .NET projects of the project, with the one chosen in the .NET panel. */
    def nodes: Vector[NodeProject]
    def dotnet: Option[Dotnet]
    def dotnetChosen: Option[DotnetProject]
    def startDotnet(project: DotnetProject): Unit

    /** Saves the open files; false when one could not be saved. `whenSaved` runs `work` after a save that worked. */
    def saveOpened(): Boolean
    def whenSaved(work: => Unit): Unit

    /** Runs `go` when the analyzer is off, found nothing that stops a start, or the person says so. */
    def whenClear(go: () => Unit): Unit

    /** Sends the request of the open .http file. */
    def sendRequest(): Unit

    /** A browser that can be debugged, and the debugger holding a page of it. */
    def browser: Option[String]
    def debugPage(page: BrowserPage, root: Path): Unit

    /** The folder typed in the project's field, where a Flight Recorder file goes. */
    def folder: String

    /** The AI looks at the JVM, only looking. */
    def analyzeJvm(): Unit

    /** Brings a tab of the bottom panel forward. */
    def console(title: String): Unit
    def status(text: String): Unit
