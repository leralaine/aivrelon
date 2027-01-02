package forge
import javafx.scene.control.*
import java.nio.file.Path

/** The analysis of the project: the analyzer reads every file for leaks, lazy loading and their kind; the project
  * checks of a language (Python's) run after it; the compiler of a language checks the whole project; a start waits for
  * the analyzer when the person asked so. A component of the main window: it knows only what the window gives it
  * (`ProjectAnalysis.Window`), and keeps the problems found in the window's lists through it.
  *
  * @param runs
  *   installs the project checks of a language
  */
private[forge] final class ProjectAnalysis(window: ProjectAnalysis.Window, runs: RunPanel, ui: Ui):
  private lazy val reading = Tasks.Latest()

  /** Reads every file of the project for leaks, lazy loading and their kind. Languages with project checks (Python) are
    * also checked by their own programs, which takes a moment: `done` gets everything.
    */
  def analyze(done: Vector[Diagnostic] => Unit): Unit =
    val (opened, shown) = (window.project, window.files)
    val read = shown.filter(file =>
      Analyzer.reads(file.language) && window.enabled(file.language) || OpenInView.isSettings(file.name)
    )
    val text = window.texts
    window.status("Analyzing…")
    reading { _ =>
      Analyzer.find(read.map(file => Analyzer.Source(file.name, file.language, text(file)))) ++
        opened.toVector.flatMap(open => Firewall.of(open.root, shown, text, open.truncated))
    } { found =>
      if window.project == opened then
        found.failed.foreach(error => window.status("The project was not analyzed: " + InBackground.message(error)))
        found.foreach(analyzed(_, done))
    }

  /** The project checks that are installed, for the languages of the project that are turned on. */
  private def installed: Vector[ProjectChecks] = LanguageSupport.all.filter(one =>
    window.enabled(one.language) && window.files.exists(_.language == one.language)
  ).flatMap(_.diagnostics.projectChecks).filter(_.installed())

  private def analyzed(found: Vector[Diagnostic], done: Vector[Diagnostic] => Unit): Unit =
    window.analyzerProblems = found
    window.showProblems()
    val checks = installed
    window.project match
      case Some(open) if checks.nonEmpty => window.whenSaved(projectChecks(open, checks, Vector.empty, done))
      case _                             => done(window.inspected(window.analyzerProblems))

  /** Runs the project checks one after another; `done` gets the analyzer's problems and all of theirs. */
  private def projectChecks(
    open: Project,
    left: Vector[ProjectChecks],
    seen: Vector[Diagnostic],
    done: Vector[Diagnostic] => Unit
  ): Unit = left.headOption match
    case None         => done(window.inspected(window.analyzerProblems ++ seen))
    case Some(checks) =>
      window.status(s"Checking ${checks.name}…")
      InBackground(checks.check(open.root, window.trusted(open.root))) { found =>
        if window.project.contains(open) then
          found.failed.foreach(error =>
            window.status(s"${checks.name} was not checked: " + InBackground.message(error))
          )
          window.projectProblems = window.projectProblems.filterNot(item =>
            checks.sources.exists(item.source.startsWith)
          ) ++ found.getOrElse(Vector.empty)
          window.showProblems()
          projectChecks(open, left.tail, seen ++ found.getOrElse(Vector.empty), done)
      }

  /** True when project checks were offered and the person took them. */
  def offer(): Boolean =
    window.project.nonEmpty && LanguageSupport.all.filter(one => window.files.exists(_.language == one.language))
      .flatMap(_.diagnostics.projectChecks).find(!_.installed()).exists { checks =>
        val take = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
        val later = ButtonType("Not now", ButtonBar.ButtonData.CANCEL_CLOSE)
        val yes = ui.choose(s"${checks.name} checks are not installed", checks.offer, Vector(take, later)) == take
        if yes then install(checks)
        yes
      }

  /** Installs the project checks of a language into the project; the code help starts again to see them. */
  def install(checks: ProjectChecks): Unit = window.project match
    case None       => window.status("Open a project folder first")
    case Some(open) =>
      runs.runTool(s"${checks.name} checks", open.root, checks.install) { done =>
        if done then
          window.checksInstalled()
          window.status(s"${checks.name} checks are installed")
      }

  /** Analyze Code: the analyzer and the project checks, with the result in Problems. */
  def now(): Unit = if window.project.isEmpty then window.status("Open a project folder first")
  else if !offer() then
    analyze { found =>
      window.console("Problems")
      window.status(if found.isEmpty then "The analyzer found nothing. It does not see every mistake"
      else s"The analyzer found ${found.size} likely problem${if found.size == 1 then "" else "s"}")
    }

  /** Runs `go` when the analyzer is off, found nothing that stops a start, or the person says so. */
  def whenClear(go: () => Unit): Unit =
    if !window.analyzeBeforeRun || window.project.isEmpty then go()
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
          if answer == run then go() else window.console("Problems")
      }

  /** The errors and warnings of the compiler of a language for the whole project, in Problems. */
  def check(language: Language): Unit = window.project match
    case None       => window.status(s"Open a ${language.title} project first")
    case Some(open) =>
      val check = LanguageSupport.of(language).diagnostics.compilerCheck
      if !open.files.exists(_.language == language) || check.isEmpty then
        window.status(s"This project has no ${language.title} files")
      else
        InBackground(check.get.commands(open.root)) { found =>
          val commands = found.getOrElse(Vector.empty)
          if commands.isEmpty then window.status(check.get.missing)
          else window.runChecks(commands, open.root)((_, result) => check.get.read(open.root, result))
        }

private[forge] object ProjectAnalysis:
  /** What the analysis needs of the main window. */
  trait Window:
    def project: Option[Project]

    /** The files of the project, or of the demo, and whether the module of a language is on. */
    def files: Vector[SourceFile]
    def enabled(language: Language): Boolean

    /** Texts for work beside the window (`IdeRunning.textsBeside`). */
    def texts: SourceFile => String

    /** Whether a start waits for the analyzer (Settings). */
    def analyzeBeforeRun: Boolean

    /** Whether the person trusts the folder, so that its own programs may run. */
    def trusted(root: Path): Boolean

    /** What the analyzer found, and what the checks of the project found; the window shows both in Problems. */
    def analyzerProblems: Vector[Diagnostic]
    def analyzerProblems_=(found: Vector[Diagnostic]): Unit
    def projectProblems: Vector[Diagnostic]
    def projectProblems_=(found: Vector[Diagnostic]): Unit
    def showProblems(): Unit

    /** The problems that the inspections of the profile keep. */
    def inspected(found: Vector[Diagnostic]): Vector[Diagnostic]

    /** Runs `work` after the open files were saved. */
    def whenSaved(work: => Unit): Unit

    /** Project checks were installed: the code help starts again and the open file is checked again. */
    def checksInstalled(): Unit

    /** Runs the compiler's check of the project in the folder; `read` turns what it said into problems. */
    def runChecks(commands: Vector[(String, Vector[String])], folder: Path)(
      read: (String, ToolRun.Result) => Vector[Diagnostic]
    ): Unit

    /** Brings a tab of the bottom panel forward. */
    def console(title: String): Unit
    def status(text: String): Unit
