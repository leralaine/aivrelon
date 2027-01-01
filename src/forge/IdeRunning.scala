package forge
import javafx.application.Platform
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import scala.concurrent.duration.*
import scala.util.Try

/** Building and running programs. A part of the main window. */
private[forge] trait IdeRunning:
  app: ForgeIde =>

  private[forge] lazy val jvm: JvmPanel = JvmPanel(new JvmPanel.Ide:
    def recording: Path =
      Downloads.userPath(projectPathInput.getText).toAbsolutePath.normalize().resolve("aivrelon-analysis.jfr")
    def show(): Unit = showConsole("JVM")
    def analyze(): Unit = runAiDebugAgent(inspectOnly = true)
    def status(text: String): Unit = setStatus(text))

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
    case TerminalCommand.Run      => runCurrentFile()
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

  /** The program of the open file, else the one chosen in the panel. */
  private[forge] def runDotnet(): Unit = dotnet.foreach { all =>
    project.flatMap(
      _.paths.get(currentFile)
    ).flatMap(all.of).filter(_.runs).orElse(dotnetPanel.current.filter(_.runs)).orElse(all.projects.find(_.runs)) match
      case Some(found) => startDotnet(found)
      case None        => setStatus("No project here runs by itself. Libraries are started by their tests")
  }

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

  /** The open file when it is a program, else the program of the project. */
  private[forge] def runCurrentFile(): Unit =
    if HttpRequests.isFile(currentFile.name) then sendHttpRequest() else whenClear(() => runProgram())

  private[forge] def runProgram(): Unit =
    if byBuild(currentFile) then runDotnet()
    else if EntryPoint.runnable(currentFile) then run(currentFile)
    else
      programs { found =>
        if found.nonEmpty then choose(found, ask = false)
        else if dotnet.exists(_.projects.exists(_.runs)) then runDotnet()
        else if !runScript() then setStatus("No main entry point in this project")
      }

  /** The programs of the project; the files are read beside the window. */
  private[forge] def programs(done: Vector[SourceFile] => Unit): Unit =
    val (opened, first) = (project, Some(currentFile.language))
    val read = files.filter(file => state.languageEnabled(file.language))
    val text = textsBeside
    mains(_ => FindMain.in(read, first, text))(found => if project == opened then done(found.getOrElse(Vector.empty)))
  private lazy val mains = Tasks.Latest()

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

  /** Runs a program of the project. With several the person chooses once, and it is remembered. */
  private[forge] def withMain(ask: Boolean): Unit = project match
    case None    => setStatus("Open a project folder first")
    case Some(_) => programs(choose(_, ask))

  /** `start` runs the program chosen: `run`, or the debugger, which looks for its program the same way. */
  private[forge] def choose(
    found: Vector[SourceFile],
    ask: Boolean,
    start: SourceFile => Unit = run(_),
    word: String = "Run"
  ): Unit = project.foreach { open =>
    val chosen = Settings.main(open.root)
    val remembered = found.find(_.name == chosen(preferences))
    if found.isEmpty then setStatus("No main entry point in this project")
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

  /** A web project without a single main has its scripts. */
  private[forge] def runScript(): Boolean =
    nodes.sortBy(_.folder.getNameCount).iterator.flatMap(node =>
      Vector("dev", "start").find(name => node.scripts.exists(_._1 == name)).map(node -> _)
    ).nextOption().exists { (node, name) =>
      if saveOpened() then
        runs.runTool(
          node.manager.toString.toLowerCase + " run " + name,
          node.folder,
          Vector(Vector(node.manager.toString.toLowerCase, "run", name))
        )(_ => ())
      true
    }

  private[forge] def run(file: SourceFile): Unit =
    if !state.languageEnabled(file.language) then
      setStatus("Language module disabled: " + file.language.title)
      return
    if byBuild(file) then
      runDotnet()
      return
    val unreadable = Try(project.foreach(_.load(file))).failed.toOption
    if unreadable.nonEmpty then
      setStatus("Cannot read " + file.name + ": " + unreadable.get.getMessage)
      return
    val path = project.flatMap(_.paths.get(file))
    val opened = project
    val others =
      files.filter(_.language == file.language).flatMap(other => opened.flatMap(_.paths.get(other)).map(other -> _))
    val text = textsBeside
    val models = projectModels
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
          if project == opened then
            placed.toOption.flatten match
              case Some((folder, commands)) =>
                whenSaved:
                  runs.runTool(LanguageSupport.of(file.language).running.title(file), folder, commands)(_ => ())
              case None => runs.runFile(file)
        }

  /** The builds of the project that the window knows, for a language to choose how its file runs. */
  private[forge] def projectModels: ProjectModels = ProjectModels(nodes, dotnet)

  /** Whether a build of the project (a .NET project) starts the program instead of the file. */
  private def byBuild(file: SourceFile): Boolean =
    val path = project.flatMap(_.paths.get(file))
    path.nonEmpty && LanguageSupport.of(file.language).running.byBuild(path, projectModels)

  private lazy val placing = Tasks.Latest()

  /** A page of the project in Chrome, held at the breakpoints of its scripts. */
  private[forge] def debugInBrowser(): Unit = project match
    case None       => setStatus("Open a folder first")
    case Some(open) =>
      NodeDebug.browser match
        case None          => setStatus("Chrome, Edge or Chromium is needed to debug a page")
        case Some(browser) =>
          val here = open.paths.get(currentFile).filter(_.toString.endsWith(".html")).map(_.toUri.toString)
          ui.prompt(
            "Debug a page in the browser",
            "http://localhost:3000",
            "Debug",
            here.getOrElse("http://localhost:3000"),
            "Start your server first. Breakpoints work in JavaScript files that the page loads as they are; built or TypeScript code is not mapped back."
          )
            .map(_.trim).filter(_.matches("(https?|file)://.+")).foreach { url =>
              whenSaved:
                showConsole("Debug")
                debugger.startBrowser(BrowserPage(url, browser), open.root)
            }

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

  /** Shows what every line of the open Scala file gives. */
  private[forge] def runWorksheet(): Unit =
    val worksheet = LanguageSupport.of(currentFile.language).running.worksheet
    project.flatMap(open => open.paths.get(currentFile).map(open -> _)).zip(worksheet) match
      case Some(((open, path), show)) =>
        whenSaved:
          setStatus("Running the worksheet…")
          val name = currentFile.name
          InBackground(show(path, open.root)) { done =>
            val result = done.toEither.left.map(InBackground.message).flatten
            setStatus(if result.isRight then "Worksheet finished" else "The worksheet did not run")
            val text = TextArea(result.fold(identity, identity))
            text.setEditable(false)
            text.getStyleClass.add("code-output")
            VBox.setVgrow(text, Priority.ALWAYS)
            ui.window("Worksheet · " + name, VBox(text), 640, 460).show()
          }
      case _ => setStatus("Open a Scala file of a project, then run the worksheet")
