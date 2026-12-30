package forge

import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import scala.util.{Failure, Success, Try}
import scala.util.chaining.*

/** Tests of a project: runs them, shows what failed and opens the place. */
final class TestPanel(ide: TestPanel.Ide):
  private enum Row:
    case Group(title: String, failed: Boolean)
    case Test(result: TestResult)
    case Total(title: String)
    case Covered(file: Path, coverage: FileCoverage)
  private var coverage = Map.empty[Path, FileCoverage]
  private val tree = TreeView[Row]()
  private val details = TextArea()
  private val summary = Ui.label("Run the tests to see them here.", "muted")
  private var running = Option.empty[ToolRun]
  private var results = Vector.empty[TestResult]
  private var again = Option.empty[() => Unit]
  private val stop = Ui.button("Stop")(running.foreach(_.stop()))
  private val repeat = Ui.button("Run again")(again.foreach(_()))
  private val onlyFailed = CheckBox("Only failed")
  // Prism: the run in numbers above the tree. Coverage that was not measured is said to be so, not shown as 0.
  private final class Metric(word: String, kind: String):
    val number: Label = Ui.label("0", "test-metric-number " + kind)
    val node: VBox = VBox(2, number, Ui.label(word, "muted small")).tap(_.getStyleClass.add("test-metric"))
  private val passedMetric = Metric("passed", "passed")
  private val failedMetric = Metric("failed", "failed")
  private val skippedMetric = Metric("skipped", "skipped")
  private val coveredMetric = Metric("lines covered", "covered")
  private val metrics = HBox(8, passedMetric.node, failedMetric.node, skippedMetric.node, coveredMetric.node)
  val pane: VBox =
    tree.setShowRoot(false)
    tree.getStyleClass.add("test-tree")
    tree.setCellFactory(_ =>
      new TreeCell[Row]:
        override protected def updateItem(row: Row, empty: Boolean): Unit =
          super.updateItem(row, empty)
          getStyleClass.removeAll("danger-text", "muted")
          setText(if empty || row == null then null
          else
            row match
              case Row.Total(title)         => title
              case Row.Covered(file, found) =>
                f"${found.percent}%3d%%   ${ide.shown(file)}   ${found.run} of ${found.lines} lines"
              case Row.Group(title, failed) =>
                if failed then getStyleClass.add("danger-text")
                title
              case Row.Test(result) =>
                result.state match
                  case TestState.Passed => "✓  " + result.name + s"   ${result.millis} ms"
                  case TestState.Failed =>
                    getStyleClass.add("danger-text")
                    "✕  " + result.name
                  case TestState.Skipped =>
                    getStyleClass.add("muted")
                    "–  " + result.name)
    )
    tree.getSelectionModel.selectedItemProperty().addListener((_, _, item) =>
      Option(item).map(_.getValue).foreach {
        case Row.Test(result) => details.setText(if result.message.isEmpty then
            (if result.state == TestState.Skipped then "Skipped" else "Passed"
          )
          else result.message)
        case Row.Covered(_, found) => details.setText(if found.missed.isEmpty then "Every line ran"
          else "Lines that did not run: " + TestPanel.ranges(found.missed))
        case _ => details.clear()
      }
    )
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
    val bar = HBox(
      7,
      Ui.button("▶  Run all", "primary-button")(ide.runAll()),
      Ui.button("Run this file")(ide.runFile()),
      Ui.button("Run with coverage")(ide.runCoverage()),
      repeat,
      stop,
      summary,
      gap,
      onlyFailed
    )
    bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
    metrics.getStyleClass.add("test-metrics")
    metrics.managedProperty.bind(metrics.visibleProperty)
    metrics.setVisible(false)
    val box = VBox(bar, metrics, split)
    box.getStyleClass.add("tool-view")
    box
  private def openSelected(): Unit = Option(tree.getSelectionModel.getSelectedItem).map(_.getValue).foreach {
    case Row.Test(result)         => result.file.foreach(ide.open(_, result.line))
    case Row.Covered(file, found) => ide.open(file, found.missed.minOption)
    case _                        => ()
  }
  def busy: Boolean = running.nonEmpty
  def failed: Vector[TestResult] = results.filter(_.state == TestState.Failed)

  /** `plan` is made anew for every run, because each has a report of its own. */
  def run(plan: () => Either[String, TestPlan]): Unit =
    if busy then ide.status("The tests are running already")
    else
      plan() match
        case Left(reason) => ide.status(reason)
        case Right(ready) =>
          Try(ToolRun(ready.command, ready.folder, minutes = 30, environment = ready.environment)) match
            case Failure(error) => ide.status(Problems.text(error))
            case Success(tool)  =>
              running = Some(tool)
              again = Some(() => run(plan))
              stop.setDisable(false)
              repeat.setDisable(true)
              summary.setText(ready.title + " is running...")
              details.clear()
              // The marks of an earlier run would lie about this one.
              cover(Map.empty)
              InBackground {
                val result = tool.result();
                (result, ready.read(result), ready.cover.filter(_ => !tool.stopped).map(_(result)))
              } { outcome =>
                running = None
                stop.setDisable(true)
                repeat.setDisable(false)
                outcome match
                  case Failure(error) => summary.setText("The tests could not finish: " + Problems.text(error))
                  case Success(_) if tool.stopped        => summary.setText("Stopped")
                  case Success((result, found, counted)) =>
                    ide.ran(result.exit, result.all)
                    results = found
                    counted.foreach(_.foreach(cover))
                    draw()
                    if found.isEmpty then
                      summary.setText(if result.exit == 0 then "No tests found" else "The tests did not start")
                      details.setText(result.all.takeRight(20000))
                    else
                      val count = found.groupMapReduce(_.state)(_ => 1)(_ + _)
                      summary.setText(Vector(
                        TestState.Failed -> "failed",
                        TestState.Passed -> "passed",
                        TestState.Skipped -> "skipped"
                      ).flatMap((state, word) => count.get(state).map(number => s"$number $word")).mkString("  ·  "))
                      if result.exit != 0 && !count.contains(TestState.Failed) then
                        summary.setText(summary.getText + "  ·  the run failed, exit " + result.exit)
                        details.setText(result.all.takeRight(20000))
                      ide.status("Tests: " + summary.getText)
                      ide.tested(summary.getText)
                    counted.foreach {
                      case Left(reason) =>
                        summary.setText(summary.getText + "  ·  no coverage")
                        details.setText(reason + "\n\n" + result.all.takeRight(20000))
                        ide.status(reason)
                      case Right(_) => summary.setText(summary.getText + "  ·  " + total)
                    }
              }
  private def cover(found: Map[Path, FileCoverage]): Unit =
    coverage = found
    ide.covered(found)
    draw()
  private def total: String =
    s"${Coverage.percent(coverage.values.map(_.run).sum, coverage.values.map(_.lines).sum)}% of lines covered"
  def close(): Unit = running.foreach(_.stop())
  def clear(): Unit =
    close()
    results = Vector.empty
    again = None
    repeat.setDisable(true)
    details.clear()
    summary.setText("Run the tests to see them here.")
    cover(Map.empty)
  private def draw(): Unit =
    val count = results.groupMapReduce(_.state)(_ => 1)(_ + _)
    passedMetric.number.setText(count.getOrElse(TestState.Passed, 0).toString)
    failedMetric.number.setText(count.getOrElse(TestState.Failed, 0).toString)
    skippedMetric.number.setText(count.getOrElse(TestState.Skipped, 0).toString)
    coveredMetric.number.setText(
      if coverage.isEmpty then "not measured"
      else Coverage.percent(coverage.values.map(_.run).sum, coverage.values.map(_.lines).sum).toString + "%"
    )
    metrics.setVisible(results.nonEmpty || coverage.nonEmpty)
    val root = TreeItem[Row]()
    val shown = if onlyFailed.isSelected then failed else results
    shown.groupBy(_.file).toVector.sortBy((file, tests) =>
      (!tests.exists(_.state == TestState.Failed), file.fold("")(_.toString))
    ).foreach { (file, tests) =>
      val bad = tests.count(_.state == TestState.Failed)
      val group = TreeItem[Row](Row.Group(
        file.fold("Tests")(ide.shown) + (if bad > 0 then s"   $bad failed" else s"   ${tests.size}"),
        bad > 0
      ))
      group.setExpanded(bad > 0 || shown.size < 60)
      tests.sortBy(_.state != TestState.Failed).foreach(test => group.getChildren.add(TreeItem[Row](Row.Test(test))))
      root.getChildren.add(group)
    }
    if coverage.nonEmpty then
      val group = TreeItem[Row](Row.Total("Coverage: " + total))
      group.setExpanded(true)
      // The least covered files come first.
      coverage.toVector.filter(_._2.lines > 0).sortBy((file, found) => (found.percent, file.toString))
        .foreach((file, found) => group.getChildren.add(TreeItem[Row](Row.Covered(file, found))))
      root.getChildren.add(0, group)
    tree.setRoot(root)
    // The first failure is what everybody looks for.
    failed.headOption.foreach(first =>
      root.getChildren.forEach(group =>
        group.getChildren.forEach(item => if item.getValue == Row.Test(first) then tree.getSelectionModel.select(item))
      )
    )

object TestPanel:
  /** 3, 4, 5, 9 as "3–5, 9". */
  def ranges(lines: Set[Int]): String = lines.toVector.sorted.foldLeft(Vector.empty[(Int, Int)]) {
    case (found :+ ((from, to)), line) if line == to + 1 => found :+ (from -> line)
    case (found, line)                                   => found :+ (line -> line)
  }.map((from, to) => if from == to then s"$from" else s"$from–$to").mkString(", ")
  trait Ide:
    def runAll(): Unit
    def runFile(): Unit
    def runCoverage(): Unit
    def covered(files: Map[Path, FileCoverage]): Unit
    def open(file: Path, line: Option[Int]): Unit
    def shown(file: Path): String
    def status(text: String): Unit

    /** A run that had tests is over. */
    def tested(words: String): Unit = ()

    /** A run is over, with tests or without: its exit code and all it wrote. */
    def ran(exit: Int, output: String): Unit = ()
