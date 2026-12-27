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

/** Debugging. A part of the main window. */
private[forge] trait IdeDebugging:
  app: ForgeIde =>


  /** Node.js or Java can hold these files at a line. */
  private[forge] def debuggable(file: SourceFile): Boolean = project.nonEmpty && Set(Language.JavaScript, Language.TypeScript, Language.Java, Language.Kotlin, Language.Scala, Language.Python)(file.language)
  private[forge] val debugArea = StackPane()
  private[forge] lazy val debugger: DebugPanel = DebugPanel(new DebugPanel.Ide:
    def points: Map[Path, Set[Int]] = project.fold(Map.empty)(open => open.paths.collect { case (file, path) if imports.breakpoints.get(file.name).exists(_.nonEmpty) => path -> imports.breakpoints(file.name) })
    def conditions: Map[Path, Map[Int, String]] = project.fold(Map.empty)(open => open.paths.collect { case (file, path) if imports.conditions.get(file.name).exists(_.nonEmpty) => path -> imports.conditions(file.name) })
    def stand(place: Option[(Path, Int)]): Unit = place match
      case Some((path, line)) => if bridge.openAt(path, Some(line + 1)) then imports.stand(Some(line)) else imports.stand(None)
      case None => imports.stand(None)
    def status(text: String): Unit = setStatus(text))
  /** The demo has a debugger of its own, an open project the real one. */
  private[forge] def showDebugger(): Unit = debugArea.getChildren.forEach { node =>
    node.setVisible((node eq debugger.pane) == project.nonEmpty)
    node.setManaged(node.isVisible)
  }
  private[forge] def debugProgram(arguments: Vector[String], folder: Path): Unit =
    whenSaved:
      showConsole("Debug")
      debugger.start(arguments, folder)
  /** The open file, when Node.js can run it. */
  private[forge] def debugFile(): Unit =
    val path = project.flatMap(_.paths.get(currentFile))
    if debugger.active then showConsole("Debug")
    else if !debuggable(currentFile) then setStatus("Debugging works for Java, Kotlin, Scala, Python, JavaScript and TypeScript")
    else if currentFile.language == Language.Python then for open <- project; file <- path do
      whenSaved:
        showConsole("Debug")
        debugger.startPython(PythonProgram.of(file, codeArea.getText, open.root), open.root)
    else if Set(Language.Java, Language.Kotlin, Language.Scala)(currentFile.language) then
      if !EntryPoint.runnable(currentFile) then setStatus("Open the file that has main, then start the debugger")
      else for open <- project; file <- path do
        whenSaved:
          showConsole("Debug")
          val known = files.flatMap(other => open.paths.get(other).map(other -> _))
          val sources = known.map(_._2).filter(at => at.toString.endsWith(".java") || at.toString.endsWith(".kt"))
          Try(JavaProgram.of(currentFile, file, open.root, known)) match
          case scala.util.Success(program) => debugger.startJava(program, sources)
          case scala.util.Failure(error) => setStatus(Problems.text(error))
    else if !EntryPoint.runnable(currentFile) then setStatus("This file runs in a browser. Debug a file or a command of Node.js")
    else path.foreach(file => debugProgram(Vector(file.toString), NodeProject.of(nodes, file).map(_.folder).getOrElse(project.get.root)))

  private[forge] def startDebug(): Unit = if project.nonEmpty then debugFile() else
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

  private[forge] def pauseOrResumeDebug(): Unit = if project.nonEmpty then debugger.pauseOrResume() else
    debugSession.snapshot.state match
      case DebugState.Running => debugSession.pause()
      case DebugState.Paused => debugSession.resume()
      case _ => ()
    renderDebug()

  private[forge] def stepDebug(): Unit = if project.nonEmpty then debugger.step(_.over()) else
    debugSession.step()
    renderDebug()

  private[forge] def stopDebug(): Unit = if project.nonEmpty then debugger.stop() else
    debugSession.stop()
    if debugTimeline != null then debugTimeline.stop()
    renderDebug()

  private[forge] def toggleBreakpoint(): Unit = if project.nonEmpty then imports.toggleBreakpoint(codeArea.getCurrentParagraph) else
    debugSession.toggleBreakpoint(codeArea.getCurrentParagraph + 1)
    renderDebug()

  private[forge] def renderDebug(): Unit =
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

  private[forge] def formatDebugSnapshot(): String =
    val snapshot = debugSession.snapshot
    s"state=${snapshot.state}; line=${snapshot.line}; variables=${snapshot.variables}; breakpoints=${snapshot.breakpoints}\n" +
      snapshot.logs.takeRight(20).map(log => s"${log.time} ${log.level} ${log.message}").mkString("\n")
