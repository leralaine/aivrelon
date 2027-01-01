package forge
import javafx.animation.{KeyFrame, Timeline}
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.collections.FXCollections
import javafx.geometry.{Orientation, Pos}
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.util.Duration
import java.nio.file.Path
import scala.util.Try

/** A variable of the demo's debugger, as its table shows it. */
case class VariableRow(name: String, value: String)

/** Debuggers: the debugger of the open project, and without a project the demo's debugger with its view. A component of
  * the main window: it knows only what the window gives it (`Debuggers.Window`), and the Debug tab shows its `area`.
  */
private[forge] final class Debuggers(window: Debuggers.Window):
  /** The demo's debugger, which steps through a made-up program. */
  val session = DebugSession()
  // Owned by the window's thread.
  private var timeline = Option.empty[Timeline]

  /** The debugger of the open project. */
  lazy val debugger: DebugPanel = DebugPanel(new DebugPanel.Ide:
    def points: Map[Path, Set[Int]] = byPath(window.breakpoints)(_.nonEmpty)
    def conditions: Map[Path, Map[Int, String]] = byPath(window.conditions)(_.nonEmpty)
    def stand(place: Option[(Path, Int)]): Unit = place match
      case Some((path, line)) =>
        if window.openAt(path, Some(line + 1)) then window.stand(Some(line)) else window.stand(None)
      case None => window.stand(None)
    def status(text: String): Unit = window.status(text))

  /** What is kept by file name, for the files of the project that have something. */
  private def byPath[A](kept: collection.Map[String, A])(has: A => Boolean): Map[Path, A] =
    window.project.fold(Map.empty)(open =>
      open.paths.collect { case (file, path) if kept.get(file.name).exists(has) => path -> kept(file.name) }
    )

  // The demo's view.
  private val output = TextArea()
  private val stateLabel = Label("IDLE")
  private val pauseButton = Ui.button("Pause")(pauseOrResume())
  private val stepButton = Ui.button("Step")(step())
  private val stopButton = Ui.button("Stop")(stop())
  private val variables = FXCollections.observableArrayList[VariableRow]()

  /** The Debug tab: the demo's view, or the debugger of the project when one is open. */
  lazy val area: StackPane =
    output.setEditable(false)
    output.getStyleClass.add("terminal-output")
    val spacer = HBox()
    HBox.setHgrow(spacer, Priority.ALWAYS)
    val toolbar = HBox(
      6,
      stateLabel,
      spacer,
      pauseButton,
      stepButton,
      stopButton,
      Ui.button("Breakpoint")(toggleBreakpoint()),
      Ui.button("AI Debug Agent", "primary-button")(window.agent())
    )
    toolbar.setAlignment(Pos.CENTER_LEFT)
    val table = TableView[VariableRow](variables)
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN)
    table.setPlaceholder(Ui.label("Variables appear while debugging", "muted"))
    table.getColumns.add(Debuggers.column("Variable", _.name))
    table.getColumns.add(Debuggers.column("Value", _.value))
    val split = SplitPane(output, table)
    split.setOrientation(Orientation.HORIZONTAL)
    split.setDividerPositions(0.62)
    val box = VBox(toolbar, split)
    box.getStyleClass.add("tool-view")
    VBox.setVgrow(split, Priority.ALWAYS)
    val pane = StackPane(box, debugger.pane)
    show(pane)
    pane

  /** The demo has a debugger of its own, an open project the real one. */
  def show(): Unit = show(area)
  private def show(pane: StackPane): Unit = pane.getChildren.forEach { node =>
    node.setVisible((node eq debugger.pane) == window.project.nonEmpty)
    node.setManaged(node.isVisible)
  }

  /** Node.js, Python or the JVM can hold this file at a line. */
  def debuggable(file: SourceFile): Boolean = window.project.nonEmpty && LanguageSupport.of(file.language).debugger

  /** Debugs a program of Node.js with these arguments. */
  def program(arguments: Vector[String], folder: Path): Unit =
    window.whenSaved:
      window.console()
      debugger.start(arguments, folder)

  /** The open file, with the debugger of its language. */
  def file(): Unit =
    val current = window.file
    val path = window.project.flatMap(_.paths.get(current))
    def engine(file: SourceFile) = LanguageSupport.of(file.language).debugging.map(_.engine)
    if debugger.active then window.console()
    else if !debuggable(current) then window.status("Debuggers works for " + IdeDebugging.debuggable)
    else
      engine(current) match
        case Some(DebugEngine.Python) =>
          for open <- window.project; file <- path do
            window.whenSaved:
              window.console()
              debugger.startPython(PythonProgram.of(file, window.text, open.root), open.root)
        case Some(DebugEngine.Jvm) =>
          // The program is found as Run finds it: the open file when it has main, else the main of the project.
          if EntryPoint.runnable(current) then java(current)
          else window.programs(found => window.choose(found.filter(engine(_).contains(DebugEngine.Jvm)), java, "Debug"))
        case _ if !EntryPoint.runnable(current) =>
          window.status("This file runs in a browser. Debug a file or a command of Node.js")
        case _ =>
          for open <- window.project; file <- path do
            program(Vector(file.toString), NodeProject.of(window.nodes, file).map(_.folder).getOrElse(open.root))

  /** Starts the debugger on a Java, Kotlin or Scala file that has main. */
  def java(program: SourceFile): Unit =
    for open <- window.project; file <- open.paths.get(program) do
      window.whenSaved:
        window.console()
        val known = window.files.flatMap(other => open.paths.get(other).map(other -> _))
        val sources = known.collect {
          case (other, at) if LanguageSupport.of(other.language).debugging.exists(_.places(at)) => at
        }
        Try(JavaProgram.of(program, file, open.root, known)) match
          case scala.util.Success(started) => debugger.startJava(started, sources)
          case scala.util.Failure(error)   => window.status(Problems.text(error))

  /** Debug: the open file in a project, else the demo's program. */
  def start(): Unit = if window.project.nonEmpty then file()
  else
    window.console()
    session.start()
    timeline.foreach(_.stop())
    val ticks = Timeline(KeyFrame(
      Duration.millis(850),
      _ =>
        session.tick()
        render()
        if session.snapshot.state == DebugState.Finished then timeline.foreach(_.stop())
    ))
    ticks.setCycleCount(Timeline.INDEFINITE)
    timeline = Some(ticks)
    ticks.play()
    render()
    window.status("Debug session running")

  def pauseOrResume(): Unit = if window.project.nonEmpty then debugger.pauseOrResume()
  else
    session.snapshot.state match
      case DebugState.Running => session.pause()
      case DebugState.Paused  => session.resume()
      case _                  => ()
    render()

  def step(): Unit = if window.project.nonEmpty then debugger.step(_.over())
  else
    session.step()
    render()

  def stop(): Unit = if window.project.nonEmpty then debugger.stop()
  else
    session.stop()
    timeline.foreach(_.stop())
    render()

  /** A breakpoint at the caret's line. */
  def toggleBreakpoint(): Unit = if window.project.nonEmpty then window.toggle(window.caret)
  else
    session.toggleBreakpoint(window.caret + 1)
    render()

  /** Shows the demo's debugger as it is now. */
  def render(): Unit =
    val snapshot = session.snapshot
    stateLabel.setText(snapshot.state.toString.toUpperCase + "  ·  main.swift:" + snapshot.line)
    output.setText(
      snapshot.logs.map(log => s"${log.time}  ${log.level.padTo(5, ' ')}  ${log.message}").mkString("\n")
    )
    output.positionCaret(output.getLength)
    variables.setAll(snapshot.variables.toSeq.sortBy(_._1).map(VariableRow(_, _))*)
    val live = snapshot.state == DebugState.Running || snapshot.state == DebugState.Paused
    pauseButton.setText(if snapshot.state == DebugState.Paused then "Resume" else "Pause")
    pauseButton.setDisable(!live)
    stepButton.setDisable(snapshot.state != DebugState.Paused)
    stopButton.setDisable(!live)
    window.log("DEBUG", snapshot.state.toString + " · line " + snapshot.line)

  /** The demo's debugger as the AI reads it. */
  def snapshot: String =
    val now = session.snapshot
    s"state=${now.state}; line=${now.line}; variables=${now.variables}; breakpoints=${now.breakpoints}\n" +
      now.logs.takeRight(20).map(log => s"${log.time} ${log.level} ${log.message}").mkString("\n")

  /** What the AI Debug Agent chose, done on the demo's debugger; the answer says what happened. */
  def apply(action: DebugAgentAction): String =
    val outcome = action match
      case DebugAgentAction.Inspect             => "Inspection completed; debugger state unchanged"
      case DebugAgentAction.SetBreakpoint(line) =>
        session.setBreakpoint(line, enabled = true)
        s"AI set a demo breakpoint at line $line"
      case DebugAgentAction.RemoveBreakpoint(line) =>
        session.setBreakpoint(line, enabled = false)
        s"AI removed the demo breakpoint at line $line"
      case DebugAgentAction.Pause =>
        session.pause()
        "AI paused the demo debugger"
      case DebugAgentAction.Resume =>
        session.resume()
        "AI resumed the demo debugger"
      case DebugAgentAction.Step =>
        session.step()
        "AI stepped the demo debugger"
      case DebugAgentAction.Stop =>
        session.stop()
        timeline.foreach(_.stop())
        "AI stopped the demo debugger"
    render()
    outcome

  /** Both debuggers stop with the window. */
  def close(): Unit =
    debugger.stop()
    timeline.foreach(_.stop())

private[forge] object Debuggers:
  /** What the debuggers ask of the window. Lines count from 0. */
  trait Window:
    def project: Option[Project]

    /** The file in the editor, its text and the caret's line. */
    def file: SourceFile
    def text: String
    def caret: Int

    /** The files of the project, or of the demo. */
    def files: Vector[SourceFile]
    def nodes: Vector[NodeProject]

    /** Breakpoints and their conditions, by file name, as the editor keeps them. */
    def breakpoints: collection.Map[String, Set[Int]]
    def conditions: collection.Map[String, Map[Int, String]]

    /** A breakpoint at a line of the open file goes on or off. */
    def toggle(line: Int): Unit

    /** The line where the program stands in the open file. */
    def stand(line: Option[Int]): Unit
    def openAt(path: Path, line: Option[Int]): Boolean

    /** The programs of the project (found beside the window), and the one chosen of them started with `start`. */
    def programs(done: Vector[SourceFile] => Unit): Unit
    def choose(found: Vector[SourceFile], start: SourceFile => Unit, word: String): Unit

    /** Runs `work` once the open files are saved. */
    def whenSaved(work: => Unit): Unit

    /** Brings the Debug tab forward. */
    def console(): Unit
    def status(text: String): Unit
    def log(level: String, text: String): Unit

    /** The AI Debug Agent. */
    def agent(): Unit

  private def column(title: String, value: VariableRow => String): TableColumn[VariableRow, String] =
    val made = TableColumn[VariableRow, String](title)
    made.setCellValueFactory(data => ReadOnlyStringWrapper(value(data.getValue)))
    made
