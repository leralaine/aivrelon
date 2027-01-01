package forge
import javafx.application.Platform
import java.nio.file.{Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import scala.concurrent.duration.*
import scala.util.Try

/** Running programs and the project's analysis (held here as the `Launcher` and `ProjectAnalysis` components) and the
  * commands of the terminal. A part of the main window.
  */
private[forge] trait IdeRunning:
  app: ForgeIde =>

  /** The launcher of programs (`Launcher`): Run, the programs of the project, the worksheet, a page in the browser, the
    * JVM tab.
    */
  private[forge] lazy val launcher: Launcher = Launcher(
    new Launcher.Window:
      def project: Option[Project] = app.project
      def file: SourceFile = currentFile
      def files: Vector[SourceFile] = app.files
      def enabled(language: Language): Boolean = state.languageEnabled(language)
      def texts: SourceFile => String = textsBeside
      def nodes: Vector[NodeProject] = app.nodes
      def dotnet: Option[Dotnet] = app.dotnet
      def dotnetChosen: Option[DotnetProject] = dotnetPanel.current
      def startDotnet(project: DotnetProject): Unit = app.startDotnet(project)
      def saveOpened(): Boolean = app.saveOpened()
      def whenSaved(work: => Unit): Unit = app.whenSaved(work)
      def whenClear(go: () => Unit): Unit = analysis.whenClear(go)
      def sendRequest(): Unit = sendHttpRequest()
      def browser: Option[String] = NodeDebug.browser
      def debugPage(page: BrowserPage, root: Path): Unit = debugger.startBrowser(page, root)
      def folder: String = projectPathInput.getText
      def analyzeJvm(): Unit = runAiDebugAgent(inspectOnly = true)
      def console(title: String): Unit = showConsole(title)
      def status(text: String): Unit = setStatus(text)
    ,
    runs,
    ui,
    preferences
  )

  /** The analysis of the project (`ProjectAnalysis`): Analyze Code, the project checks, the compiler's check of a
    * language and the analyzer before a start.
    */
  private[forge] lazy val analysis: ProjectAnalysis = ProjectAnalysis(
    new ProjectAnalysis.Window:
      def project: Option[Project] = app.project
      def files: Vector[SourceFile] = app.files
      def enabled(language: Language): Boolean = state.languageEnabled(language)
      def texts: SourceFile => String = textsBeside
      def analyzeBeforeRun: Boolean = state.analyzeBeforeRun.get()
      def trusted(root: Path): Boolean = trust.trusted(root)
      def analyzerProblems: Vector[Diagnostic] = app.analyzerProblems
      def analyzerProblems_=(found: Vector[Diagnostic]): Unit = app.analyzerProblems = found
      def projectProblems: Vector[Diagnostic] = app.projectProblems
      def projectProblems_=(found: Vector[Diagnostic]): Unit = app.projectProblems = found
      def showProblems(): Unit = app.showProblems()
      def inspected(found: Vector[Diagnostic]): Vector[Diagnostic] = inspections.apply(found)
      def whenSaved(work: => Unit): Unit = app.whenSaved(work)
      def checksInstalled(): Unit =
        help.restart()
        scheduleDiagnostics()
      def runChecks(commands: Vector[(String, Vector[String])], folder: Path)(
        read: (String, ToolRun.Result) => Vector[Diagnostic]
      ): Unit = app.runChecks(commands, folder)(read)
      def console(title: String): Unit = showConsole(title)
      def status(text: String): Unit = setStatus(text)
    ,
    runs,
    ui
  )

  private[forge] def configureTerminal(): Unit =
    terminalInput.setOnAction(_ =>
      val command = terminalInput.getText.trim
      terminalInput.clear()
      if command.nonEmpty then
        appendTerminal("❯ " + command)
        executeTerminal(command)
    )

  private[forge] def executeTerminal(command: String): Unit = TerminalParser.parse(command) match
    case TerminalCommand.Help => appendTerminal(
        "help clear pwd ls date java -version\nkimi --version claude --version docker ps db tables run debug ai status"
      )
    case TerminalCommand.Clear => terminalOutput.clear()
    case TerminalCommand.Pwd   => appendTerminal(System.getProperty("user.dir"))
    case TerminalCommand.Ls    =>
      appendTerminal(files.filter(f => state.languageEnabled(f.language)).map(_.name).mkString("  "))
    case TerminalCommand.Date => appendTerminal(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
    case TerminalCommand.JavaVersion =>
      val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString
      runTerminalProcess(Seq(java, "-version"))
    case TerminalCommand.CliVersion(kind) =>
      CliLocator.locate(kind, refresh = true) match
        case Some(executable) => runTerminalProcess(kind.versionCommand(executable))
        case None             => appendTerminal(kind.displayName + ": command not found")
    case TerminalCommand.DockerPs => InBackground(Docker.containers())(done =>
        appendTerminal(done.toEither.left.map(InBackground.message).flatten.fold(
          identity,
          _.map(c => f"${c.name}%-20s ${c.image}%-28s ${c.status}").mkString("\n")
        ))
      )
    case TerminalCommand.DbTables =>
      appendTerminal(databases.described.getOrElse("Open the Database panel and choose a database."))
    case TerminalCommand.Run      => launcher.current()
    case TerminalCommand.Debug    => debuggers.start()
    case TerminalCommand.AiStatus => appendTerminal(CliKind.values.toSeq.map(k =>
        k.displayName + ": " + CliLocator.locate(k).getOrElse("not found")
      ).mkString("\n"))
    case TerminalCommand.Unknown(input) =>
      appendTerminal(s"aivrelon: command not supported: $input\nType 'help' for available commands.")

  private[forge] def runTerminalProcess(command: Seq[String]): Unit =
    appendLog("PROCESS", command.head)
    try
      val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 10.seconds)
      execution.result.whenComplete((result, error) =>
        Platform.runLater(() =>
          if error != null then appendTerminal(error.getMessage)
          else appendTerminal(result.combinedOutput)
        )
      )
    catch case error: Exception => appendTerminal(error.getMessage)

  /** The text of a file, also of one that was never opened. */
  private[forge] def textOf(file: SourceFile): String = textOrNone(file).getOrElse("")

  /** Texts for work beside the window: what the editor holds is taken now, the rest is read from the disk when asked.
    */
  private[forge] def textsBeside: SourceFile => String =
    val opened = project
    val memory = files.map(file => file -> opened.fold(Some(file.code))(_.loaded(file))).toMap
    file => memory.getOrElse(file, None).orElse(opened.flatMap(open => Try(open.peek(file)).toOption)).getOrElse("")

  /** None when the file cannot be read: too large, not text or gone. */
  private[forge] def textOrNone(file: SourceFile): Option[String] =
    project.fold(Some(file.code))(open => open.loaded(file).orElse(Try(open.peek(file)).toOption))
