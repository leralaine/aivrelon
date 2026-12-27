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

/** The panel at the bottom. A part of the main window. */
private[forge] trait IdeBottomPanel:
  app: ForgeIde =>


  private[forge] lazy val terminalView: TerminalView = TerminalView(() => project.map(_.root).getOrElse(Path.of(System.getProperty("user.home"))))
  private[forge] def createBottomPanel(): VBox =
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

    consoleTabs = Vector(Tab("Terminal", terminalView).tap(tab => tab.setOnSelectionChanged(_ => if tab.isSelected then Platform.runLater(() => terminalView.open()))), Tab("Output", terminalBox), Tab("Debug", debugArea), Tab("Problems", problemBox), Tab("Logs", logsOutput), Tab("Metrics", metricsLabel), Tab("JVM", jvm.view()).tap(tab => tab.setOnSelectionChanged(_ => if tab.isSelected then jvm.list())),servicesTab,testsTab,gitTab,pullsTab)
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
    val status = HBox(10, vcs.badge, statusLabel, spacerHBox(), updates.chip(), moduleStatus, cursor, fileFormat, language)
    status.setAlignment(Pos.CENTER_LEFT)
    status.getStyleClass.add("statusbar")
    bottomTabs.managedProperty().bind(bottomTabs.visibleProperty())
    if PlatformTools.mac then VBox(status, menuBar) else VBox(status)
