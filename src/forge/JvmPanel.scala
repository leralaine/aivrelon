package forge

import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Files, Path, Paths}
import scala.concurrent.duration.*
import scala.util.Try

object JvmPanel:
  trait Ide:
    /** Where a Flight Recorder file is written. */
    def recording: Path
    def show(): Unit
    def analyze(): Unit
    def status(text: String): Unit

/** The JVM tab: the Java programs that run now and what is inside them. */
final class JvmPanel(ide: JvmPanel.Ide):
  private var activeJvmProbe: Option[CliExecution] = None
  private val targetPidInput = TextField()
  private val jvmList = ListView[JvmProgram]()
  private val jvmDiagnosticsOutput = TextArea()
  def text: String = jvmDiagnosticsOutput.getText
  def cancel(): Unit =
    activeJvmProbe.foreach(_.cancel())
    activeJvmProbe = None

  def view(): VBox =
    jvmDiagnosticsOutput.setEditable(false)
    jvmDiagnosticsOutput.getStyleClass.add("terminal-output")
    targetPidInput.setPromptText("or type a PID")
    targetPidInput.setPrefWidth(150)
    jvmList.setPrefWidth(250)
    jvmList.setMinWidth(180)
    jvmList.setPlaceholder(Ui.label("No Java program is running.\nStart one and press Refresh.", "muted small"))
    jvmList.setCellFactory(_ =>
      new ListCell[JvmProgram]:
        override protected def updateItem(program: JvmProgram, empty: Boolean): Unit =
          super.updateItem(program, empty)
          setText(if empty || program == null then null else s"${program.name}   ·   PID ${program.pid}")
          setTooltip(if empty || program == null then null else Tooltip(program.start.take(600)))
    )
    // A click shows at once what is inside.
    jvmList.getSelectionModel.selectedItemProperty.addListener((_, _, program) =>
      if program != null then
        targetPidInput.setText(program.pid)
        runJvmProbe(JvmProbe.HeapInfo)
    )
    val pidRow = HBox(8, Ui.label("Running Java programs", "small"), Ui.button("Refresh")(list()), targetPidInput)
    pidRow.setAlignment(Pos.CENTER_LEFT)
    val probes = FlowPane(6, 6, JvmProbe.values.map(probe => Ui.button(probe.title)(runJvmProbe(probe)))*)
    val analyze = Ui.button("Analyze JVM output with AI", "primary-button")(ide.analyze())
    val note = Ui.label(
      "Real JCMD/JFR diagnostics for a JVM owned by your user. JFR records for 60 seconds into the Build project directory. Heap growth is a hint, not proof of a leak. Demo breakpoints are separate.",
      "muted tiny wrap"
    )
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

  def list(): Unit =
    val jcmd = JvmDiagnostics.jcmdIn(Paths.get(System.getProperty("java.home")))
    Try(CliRunner.start(Seq(jcmd.toString, "-l"), Paths.get(System.getProperty("user.dir")), 20.seconds)).fold(
      error => jvmDiagnosticsOutput.setText("Cannot list Java programs: " + error.getMessage),
      execution =>
        execution.result.whenComplete((result, error) =>
          Platform.runLater { () =>
            if error != null then jvmDiagnosticsOutput.setText("Cannot list Java programs: " + error.getMessage)
            else jvmList.getItems.setAll(JvmDiagnostics.programs(result.combinedOutput, ProcessHandle.current.pid)*)
          }
        )
    )

  private def runJvmProbe(probe: JvmProbe): Unit =
    if activeJvmProbe.nonEmpty then
      ide.status("Another JVM probe is already running")
      return
    val recording = ide.recording
    JvmDiagnostics.command(Paths.get(System.getProperty("java.home")), targetPidInput.getText, probe, recording) match
      case Left(reason)   => ide.status(reason)
      case Right(command) =>
        try
          if probe == JvmProbe.JfrStart then Files.createDirectories(recording.getParent)
          ide.show()
          jvmDiagnosticsOutput.setText(s"Running ${probe.title} for PID ${targetPidInput.getText.trim}…\n")
          val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 30.seconds)
          activeJvmProbe = Some(execution)
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              activeJvmProbe = None
              if error != null then jvmDiagnosticsOutput.setText(Problems.text(error))
              else
                val output = result.combinedOutput.linesIterator.toSeq.takeRight(400).mkString("\n")
                jvmDiagnosticsOutput.setText(output + s"\n\n${probe.title} · exit ${result.exitCode}" +
                  (if result.timedOut then " · timed out" else ""))
            )
          )
        catch
          case error: Exception =>
            activeJvmProbe = None
            jvmDiagnosticsOutput.setText(Problems.text(error))
