package forge

import javafx.application.Platform
import javafx.geometry.{Orientation, Pos}
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import scala.util.{Failure, Success, Try}

/** The debugger of the open project. */
final class DebugPanel(ide: DebugPanel.Ide):
  private var debug = Option.empty[Debugger]
  private var again = Option.empty[() => Unit]
  private var frames = Vector.empty[DebugFrame]
  private val state = Ui.label("Not running", "status-pill")
  private val calls = ListView[DebugFrame]()
  private val values = TreeView[DebugValue]()
  private val output = TextArea()
  private val question = TextField()
  private def tool(text: String, key: String)(work: Debugger => Unit): Button =
    val button = Ui.button(text)(debug.foreach(work))
    button.setTooltip(Tooltip(key))
    button
  private val go =
    Ui.button("Continue", "primary-button")(debug.foreach(one => if frames.nonEmpty then one.resume() else one.pause()))
  private val over = tool("Step over", "F8")(_.over())
  private val into = tool("Step into", "F7")(_.into())
  private val out = tool("Step out", "Shift+F8")(_.out())
  private val stopButton = tool("Stop", "Ends the program")(_.stop())
  private val restart = Ui.button("Start again")(again.foreach(_()))
  private val errors = CheckBox("Stop at errors")
  private val except = TextField()
  private def excepted: Set[String] = except.getText.split("[,\\s]+").filter(_.nonEmpty).toSet
  def active: Boolean = debug.nonEmpty
  def paused: Boolean = frames.nonEmpty

  val pane: VBox =
    calls.setCellFactory(_ =>
      new ListCell[DebugFrame]:
        override protected def updateItem(item: DebugFrame, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty || item == null then null
          else item.name + "   " + item.file.fold("library")(_.getFileName.toString + ":" + (item.line + 1)))
    )
    calls.setPlaceholder(Ui.label("Calls appear at a breakpoint", "muted small wrap"))
    calls.getSelectionModel.selectedItemProperty().addListener((_, _, frame) => if frame != null then showFrame(frame))
    values.setShowRoot(false)
    values.getStyleClass.add("debug-values")
    values.setCellFactory(_ =>
      new TreeCell[DebugValue]:
        override protected def updateItem(item: DebugValue, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty || item == null then null
          else if item.value.isEmpty then item.name else item.name + " = " + item.value.replace('\n', ' '))
    )
    output.setEditable(false)
    output.getStyleClass.add("terminal-output")
    question.setPromptText("Value of an expression, for example user.name, or user.age = 30")
    question.setOnAction(_ => evaluate())
    errors.setSelected(true)
    errors.setTooltip(Tooltip("Where your code throws an error, also when it is caught later"))
    errors.setOnAction(_ => debug.foreach(_.stopAtErrors(errors.isSelected)))
    val gap = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    val bar = HBox(6, state, go, over, into, out, stopButton, restart, gap, errors, except)
    bar.setAlignment(Pos.CENTER_LEFT)
    except.setPromptText("except: TimeoutException")
    except.setAccessibleText("Kinds of errors that do not stop the program")
    except.setPrefColumnCount(16)
    except.textProperty.addListener((_, _, _) => debug.foreach(_.ignoreErrors(excepted)))
    val right = VBox(6, output, question)
    VBox.setVgrow(output, Priority.ALWAYS)
    val split = SplitPane(calls, values, right)
    split.setOrientation(Orientation.HORIZONTAL)
    split.setDividerPositions(0.22, 0.56)
    split.getStyleClass.add("service-split")
    VBox.setVgrow(split, Priority.ALWAYS)
    val box = VBox(bar, split)
    box.getStyleClass.add("tool-view")
    refresh("Not running")
    box

  private def refresh(text: String): Unit =
    state.setText(text)
    state.getStyleClass.removeAll("success", "warning")
    if active then state.getStyleClass.add(if paused then "warning" else "success")
    go.setText(if active && !paused then "Pause" else "Continue")
    go.setDisable(!active)
    Vector(over, into, out).foreach(_.setDisable(!paused))
    question.setDisable(!active)
    stopButton.setDisable(!active)
    restart.setDisable(active || again.isEmpty)

  def start(arguments: Vector[String], folder: Path): Unit =
    begin(
      arguments.filterNot(_.startsWith("-")).headOption.fold("Node.js")(_.split("[/\\\\]").last),
      (stop, heard) => NodeDebug(arguments, folder, ide.points, stop, heard, ide.conditions)
    )
  def startBrowser(page: BrowserPage, root: Path): Unit =
    begin(page.url, (stop, heard) => NodeDebug(Vector.empty, root, ide.points, stop, heard, ide.conditions, Some(page)))
  def startPython(program: PythonProgram, root: Path): Unit =
    begin(program.title, (stop, heard) => PythonDebug(program, root, ide.points, stop, heard, ide.conditions))
  def startJava(program: JavaProgram, sources: Vector[Path]): Unit =
    begin(program.main, (stop, heard) => JavaDebug(program, sources, ide.points, stop, heard, ide.conditions))

  private def begin(title: String, make: (Boolean, DebugEvent => Unit) => Debugger): Unit =
    if active then ide.status("The debugger is running already")
    else
      again = Some(() => begin(title, make))
      output.clear()
      var mine: Debugger = null
      Try(make(errors.isSelected, event => Platform.runLater(() => if debug.exists(_ eq mine) then heard(event)))) match
        case Failure(error) => ide.status(Problems.text(error))
        case Success(one)   =>
          mine = one
          debug = Some(one)
          one.ignoreErrors(excepted)
          refresh("Running")
          ide.status("Debugging " + title)
  private def heard(event: DebugEvent): Unit = event match
    case DebugEvent.Output(text) => write(text)
    case DebugEvent.Running      =>
      frames = Vector.empty
      // Steps follow each other at once, and a list that blinks is hard to read.
      val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(150))
      pause.setOnFinished(_ => if !paused then leave())
      pause.play()
      refresh("Running")
    case DebugEvent.Paused(found, reason) =>
      frames = found
      if reason.nonEmpty then write(reason)
      refresh(if reason.nonEmpty then "Stopped at an error" else "Paused")
      calls.getItems.setAll(found*)
      calls.getSelectionModel.select(0)
    case DebugEvent.Ended(exit) =>
      debug = None
      frames = Vector.empty
      leave()
      write(s"› Exit $exit")
      refresh("Not running")
  private def leave(): Unit =
    calls.getItems.clear()
    values.setRoot(null)
    ide.stand(None)
  private def write(text: String): Unit =
    output.appendText(text + "\n")
    if output.getLength > 200000 then output.deleteText(0, output.getLength - 150000)
  private def showFrame(frame: DebugFrame): Unit =
    frame.file.foreach(file => ide.stand(Some(file -> frame.line)))
    val root = TreeItem[DebugValue]()
    val near = frame.scopes.filter((name, _) => name.startsWith("Local") || name.startsWith("Block")) match
      case Vector() => frame.scopes.take(1)
      case found    => found
    frame.scopes.foreach { (name, id) =>
      val item = branch(DebugValue(name, "", Some(id)))
      root.getChildren.add(item)
      // Whole modules and closures stay closed: they are long.
      if near.contains(name -> id) then item.setExpanded(true)
    }
    values.setRoot(root)

  /** Its values are asked for when it opens. */
  private def branch(value: DebugValue): TreeItem[DebugValue] =
    val item = TreeItem[DebugValue](value)
    value.more.foreach { id =>
      item.getChildren.add(TreeItem(DebugValue("…", "", None)))
      var asked = false
      item.expandedProperty().addListener((_, _, open) =>
        if open && !asked then
          asked = true
          debug.foreach(_.values(id).thenAccept(found =>
            Platform.runLater(() => item.getChildren.setAll(found.map(branch)*))
          ))
      )
    }
    item
  private def evaluate(): Unit =
    val text = question.getText.trim
    if text.nonEmpty then
      debug.foreach { one =>
        write("> " + text)
        question.clear()
        one.evaluate(Option(calls.getSelectionModel.getSelectedItem).filter(_ => paused).map(_.id), text).thenAccept(
          found => Platform.runLater(() => write(found.value))
        )
      }
  def point(file: Path, line: Int, on: Boolean): Unit = debug.foreach(_.point(file, line, on))
  def condition(file: Path, line: Int, text: Option[String]): Unit = debug.foreach(_.condition(file, line, text))
  def pauseOrResume(): Unit = if active then go.fire()
  def step(work: Debugger => Unit): Unit = if paused then debug.foreach(work)
  def stop(): Unit = debug.foreach(_.stop())

object DebugPanel:
  trait Ide:
    /** Every breakpoint of the project; lines count from 0. */
    def points: Map[Path, Set[Int]]

    /** The conditions of those breakpoints that have one. */
    def conditions: Map[Path, Map[Int, String]]

    /** Shows the line where the program stands, or takes the mark away. */
    def stand(place: Option[(Path, Int)]): Unit
    def status(text: String): Unit
