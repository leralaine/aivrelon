package forge

import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import scala.util.{Failure, Success, Try}

/** Tests of a project: runs them, shows what failed and opens the place. */
final class TestPanel(ide: TestPanel.Ide):
  private enum Row:
    case Group(title: String, failed: Boolean)
    case Test(result: TestResult)
  private val tree = TreeView[Row]()
  private val details = TextArea()
  private val summary = Ui.label("Run the tests to see them here.", "muted")
  private var running = Option.empty[ToolRun]
  private var results = Vector.empty[TestResult]
  private var again = Option.empty[() => Unit]
  private val stop = Ui.button("Stop")(running.foreach(_.stop()))
  private val repeat = Ui.button("Run again")(again.foreach(_()))
  private val onlyFailed = CheckBox("Only failed")
  val pane: VBox =
    tree.setShowRoot(false)
    tree.getStyleClass.add("test-tree")
    tree.setCellFactory(_ => new TreeCell[Row]:
      override protected def updateItem(row: Row, empty: Boolean): Unit =
        super.updateItem(row, empty)
        getStyleClass.removeAll("danger-text", "muted")
        setText(if empty || row == null then null else row match
          case Row.Group(title, failed) =>
            if failed then getStyleClass.add("danger-text")
            title
          case Row.Test(result) => result.state match
            case TestState.Passed => "✓  " + result.name + s"   ${result.millis} ms"
            case TestState.Failed =>
              getStyleClass.add("danger-text")
              "✕  " + result.name
            case TestState.Skipped =>
              getStyleClass.add("muted")
              "–  " + result.name))
    tree.getSelectionModel.selectedItemProperty().addListener((_, _, item) => Option(item).map(_.getValue).foreach {
      case Row.Test(result) => details.setText(if result.message.isEmpty then (if result.state == TestState.Skipped then "Skipped" else "Passed") else result.message)
      case _ => details.clear()
    })
    tree.setOnMouseClicked(event => if event.getClickCount == 2 then openSelected())
    tree.setOnKeyPressed(event => if event.getCode == javafx.scene.input.KeyCode.ENTER then openSelected())
    details.setEditable(false)
    details.getStyleClass.add("terminal-output")
    details.setPromptText("Choose a test to see its message. A double click opens it.")
    onlyFailed.setOnAction(_ => draw())
    stop.setDisable(true)
    repeat.setDisable(true)
    val split = SplitPane(tree, details)
    split.setDividerPositions(0.45)
    split.getStyleClass.add("service-split")
    VBox.setVgrow(split, Priority.ALWAYS)
    val gap = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    val bar = HBox(7, Ui.button("▶  Run all", "primary-button")(ide.runAll()), Ui.button("Run this file")(ide.runFile()), repeat, stop, summary, gap, onlyFailed)
    bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
    val box = VBox(bar, split)
    box.getStyleClass.add("tool-view")
    box
  private def openSelected(): Unit = Option(tree.getSelectionModel.getSelectedItem).map(_.getValue).foreach {
    case Row.Test(result) => result.file.foreach(ide.open(_, result.line))
    case _ => ()
  }
  def busy: Boolean = running.nonEmpty
  def failed: Vector[TestResult] = results.filter(_.state == TestState.Failed)
  /** `plan` is made anew for every run, because each has a report of its own. */
  def run(plan: () => Either[String, TestPlan]): Unit =
    if busy then ide.status("The tests are running already")
    else plan() match
      case Left(reason) => ide.status(reason)
      case Right(ready) => Try(ToolRun(ready.command, ready.folder, minutes = 30, environment = ready.environment)) match
        case Failure(error) => ide.status(Option(error.getMessage).getOrElse(error.toString))
        case Success(tool) =>
          running = Some(tool)
          again = Some(() => run(plan))
          stop.setDisable(false)
          repeat.setDisable(true)
          summary.setText(ready.title + " is running…")
          details.clear()
          InBackground { val result = tool.result(); result -> ready.read(result) } { outcome =>
            running = None
            stop.setDisable(true)
            repeat.setDisable(false)
            outcome match
              case Failure(error) => summary.setText("The tests could not finish: " + Option(error.getMessage).getOrElse(error.toString))
              case Success((_, _)) if tool.stopped => summary.setText("Stopped")
              case Success((result, found)) =>
                results = found
                draw()
                if found.isEmpty then
                  summary.setText(if result.exit == 0 then "No tests found" else "The tests did not start")
                  details.setText(result.all.takeRight(20000))
                else
                  val count = found.groupMapReduce(_.state)(_ => 1)(_ + _)
                  summary.setText(Vector(TestState.Failed -> "failed", TestState.Passed -> "passed", TestState.Skipped -> "skipped").flatMap((state, word) => count.get(state).map(number => s"$number $word")).mkString("  ·  "))
                  ide.status("Tests: " + summary.getText)
          }
  def close(): Unit = running.foreach(_.stop())
  def clear(): Unit =
    close()
    results = Vector.empty
    again = None
    repeat.setDisable(true)
    details.clear()
    summary.setText("Run the tests to see them here.")
    draw()
  private def draw(): Unit =
    val root = TreeItem[Row]()
    val shown = if onlyFailed.isSelected then failed else results
    shown.groupBy(_.file).toVector.sortBy((file, tests) => (!tests.exists(_.state == TestState.Failed), file.fold("")(_.toString))).foreach { (file, tests) =>
      val bad = tests.count(_.state == TestState.Failed)
      val group = TreeItem[Row](Row.Group(file.fold("Tests")(ide.shown) + (if bad > 0 then s"   $bad failed" else s"   ${tests.size}"), bad > 0))
      group.setExpanded(bad > 0 || shown.size < 60)
      tests.sortBy(_.state != TestState.Failed).foreach(test => group.getChildren.add(TreeItem[Row](Row.Test(test))))
      root.getChildren.add(group)
    }
    tree.setRoot(root)
    // The first failure is what everybody looks for.
    failed.headOption.foreach(first => root.getChildren.forEach(group => group.getChildren.forEach(item => if item.getValue == Row.Test(first) then tree.getSelectionModel.select(item))))

object TestPanel:
  trait Ide:
    def runAll(): Unit
    def runFile(): Unit
    def open(file: Path, line: Option[Int]): Unit
    def shown(file: Path): String
    def status(text: String): Unit
