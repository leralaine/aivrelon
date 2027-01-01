package forge
import javafx.application.Platform
import javafx.scene.control.*
import java.nio.file.{Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import scala.concurrent.duration.*
import scala.util.Try

/** Running programs (held here as the `Launcher` component), the project's analysis and the commands of the terminal. A
  * part of the main window.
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
      def whenClear(go: () => Unit): Unit = app.whenClear(go)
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

  /** Reads every file of the project for leaks, lazy loading and their kind. Languages with project checks (Python) are
    * also checked by their own programs, which takes a moment: `done` gets everything.
    */
  private[forge] def analyze(done: Vector[Diagnostic] => Unit): Unit =
    val (opened, shown) = (project, files)
    val read = shown.filter(file =>
      Analyzer.reads(file.language) && state.languageEnabled(file.language) || OpenInView.isSettings(file.name)
    )
    val text = textsBeside
    setStatus("Analyzing…")
    analysis { _ =>
      Analyzer.find(read.map(file => Analyzer.Source(file.name, file.language, text(file)))) ++
        opened.toVector.flatMap(open => Firewall.of(open.root, shown, text, open.truncated))
    } { found =>
      if project == opened then
        found.failed.foreach(error => setStatus("The project was not analyzed: " + InBackground.message(error)))
        found.foreach(analyzed(_, done))
    }
  private lazy val analysis = Tasks.Latest()

  /** The project checks that are installed, for the languages of the project that are turned on. */
  private def installedChecks: Vector[ProjectChecks] = LanguageSupport.all.filter(one =>
    state.languageEnabled(one.language) && files.exists(_.language == one.language)
  ).flatMap(_.diagnostics.projectChecks).filter(_.installed())

  private def analyzed(found: Vector[Diagnostic], done: Vector[Diagnostic] => Unit): Unit =
    analyzerProblems = found
    showProblems()
    val checks = installedChecks
    project match
      case Some(open) if checks.nonEmpty => whenSaved(projectChecks(open, checks, Vector.empty, done))
      case _                             => done(inspections.apply(analyzerProblems))

  /** Runs the project checks one after another; `done` gets the analyzer's problems and all of theirs. */
  private def projectChecks(
    open: Project,
    left: Vector[ProjectChecks],
    seen: Vector[Diagnostic],
    done: Vector[Diagnostic] => Unit
  ): Unit = left.headOption match
    case None         => done(inspections.apply(analyzerProblems ++ seen))
    case Some(checks) =>
      setStatus(s"Checking ${checks.name}…")
      InBackground(checks.check(open.root, trust.trusted(open.root))) { found =>
        if project.contains(open) then
          found.failed.foreach(error => setStatus(s"${checks.name} was not checked: " + InBackground.message(error)))
          projectProblems = projectProblems.filterNot(item => checks.sources.exists(item.source.startsWith)) ++
            found.getOrElse(Vector.empty)
          showProblems()
          projectChecks(open, left.tail, seen ++ found.getOrElse(Vector.empty), done)
      }

  /** True when project checks were offered and the person took them. */
  private[forge] def offerProjectChecks(): Boolean =
    project.nonEmpty && LanguageSupport.all.filter(one => files.exists(_.language == one.language))
      .flatMap(_.diagnostics.projectChecks).find(!_.installed()).exists { checks =>
        val install = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
        val later = ButtonType("Not now", ButtonBar.ButtonData.CANCEL_CLOSE)
        val yes = ui.choose(s"${checks.name} checks are not installed", checks.offer, Vector(install, later)) == install
        if yes then installChecks(checks)
        yes
      }
  private[forge] def installChecks(checks: ProjectChecks): Unit = project.foreach { open =>
    runs.runTool(s"${checks.name} checks", open.root, checks.install) { done =>
      if done then
        help.restart()
        scheduleDiagnostics()
        setStatus(s"${checks.name} checks are installed")
    }
  }

  private[forge] def analyzeNow(): Unit = if project.isEmpty then setStatus("Open a project folder first")
  else if !offerProjectChecks() then
    analyze { found =>
      showConsole("Problems")
      setStatus(if found.isEmpty then "The analyzer found nothing. It does not see every mistake"
      else s"The analyzer found ${found.size} likely problem${if found.size == 1 then "" else "s"}")
    }

  /** Runs `go` when the analyzer is off, found nothing, or the person says so. */
  private[forge] def whenClear(go: () => Unit): Unit =
    if !state.analyzeBeforeRun.get() || project.isEmpty then go()
    else
      analyze { all =>
        // An unused name is no reason to hold the start.
        val found = all.filter(Inspections.stopsRun)
        if found.isEmpty then go()
        else
          val run = ButtonType("Run anyway", ButtonBar.ButtonData.OK_DONE)
          val look = ButtonType("Show them", ButtonBar.ButtonData.CANCEL_CLOSE)
          val first = found.take(5).map(item =>
            "• " + item.file.getOrElse("") + ":" + item.line + "  " + item.message
          ).mkString("\n")
          val more = if found.size > 5 then s"\n… and ${found.size - 5} more" else ""
          val answer = ui.choose(
            s"${found.size} likely problem${if found.size == 1 then "" else "s"} before the start",
            first + more,
            Vector(run, look)
          )
          if answer == run then go() else showConsole("Problems")
      }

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

  /** The errors and warnings of the compiler of a language for the whole project, in Problems. */
  private[forge] def checkProject(language: Language): Unit = project match
    case None       => setStatus(s"Open a ${language.title} project first")
    case Some(open) =>
      val check = LanguageSupport.of(language).diagnostics.compilerCheck
      if !open.files.exists(_.language == language) || check.isEmpty then
        setStatus(s"This project has no ${language.title} files")
      else
        InBackground(check.get.commands(open.root)) { found =>
          val commands = found.getOrElse(Vector.empty)
          if commands.isEmpty then setStatus(check.get.missing)
          else runChecks(commands, open.root)((_, result) => check.get.read(open.root, result))
        }
