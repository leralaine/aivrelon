package forge

import java.nio.file.Path
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.scene.control.{ChoiceBox, TableColumn, TableView}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** Tools → Return of the Agents: what each process, model or role cost and brought in a period (F11). The counts that
  * must stay at zero stand first when one is not.
  */
object AgentsWindow:
  val periods: Vector[(String, Int)] =
    Vector("Last 7 days" -> 7, "Last 30 days" -> 30, "Last 90 days" -> 90, "Last year" -> 365)

  def content(root: Path, clock: () => Long = () => System.currentTimeMillis()): VBox =
    val period = ChoiceBox[String]()
    period.getItems.setAll(periods.map(_._1).asJava)
    period.setValue("Last 30 days")
    period.setId("agents-period")
    val by = ChoiceBox[String]()
    by.getItems.setAll(AgentReport.By.values.toVector.map(_.title).asJava)
    by.setValue(AgentReport.By.Process.title)
    by.setId("agents-by")
    val table = TableView[Vector[String]]()
    table.setId("agents-table")
    table.setPlaceholder(Ui.label("Nothing was recorded in this period.", "muted small"))
    table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN)
    VBox.setVgrow(table, Priority.ALWAYS)
    val counts = VBox(4)
    counts.setId("agents-zero")
    val note = Ui.label(
      "The person's time runs from the start of a task to its first accepted result, less the time the agents worked. " +
        "Cost is what the providers reported; \"unknown\" counts the calls whose provider reported nothing. Only names " +
        "and numbers are kept, never the text of files, questions or answers.",
      "muted small wrap"
    )
    val whole = VBox(10)
    var shown = Option.empty[AgentReport.Report]
    def show(report: AgentReport.Report): Unit =
      shown = Some(report)
      table.getColumns.clear()
      AgentReport.columns.updated(0, report.by.title).zipWithIndex.foreach { (name, index) =>
        val column = TableColumn[Vector[String], String](name)
        column.setCellValueFactory(cell => ReadOnlyStringWrapper(cell.getValue.applyOrElse(index, _ => "")))
        table.getColumns.add(column)
      }
      table.getItems.setAll(report.rows.map(AgentReport.cells).asJava)
      counts.getChildren.setAll(AgentReport.zeroLines(report).map(line =>
        Ui.label(line, if report.alarming && line.startsWith("!") then "danger-text wrap" else "muted small wrap")
      ).asJava)
      val controls = Ui.row(
        Ui.label("Period:", "muted"),
        period,
        Ui.label("Compare:", "muted"),
        by,
        Ui.space(),
        Ui.button("Refresh")(refresh()),
        Ui.button("Copy")(copy())
      )
      whole.getChildren.setAll(
        (if report.alarming then Vector(counts, controls, table, note) else Vector(controls, table, counts, note))*
      )
    def refresh(): Unit =
      val now = clock()
      val days = periods.find(_._1 == period.getValue).fold(30)(_._2)
      val group = AgentReport.By.named(by.getValue).getOrElse(AgentReport.By.Process)
      InBackground(AgentReport.of(AgentLedger.entries(root), now - days * 86_400_000L, now, group)) {
        case scala.util.Success(report)  => show(report)
        case scala.util.Failure(problem) => note.setText(InBackground.message(problem))
      }
    def copy(): Unit = shown.foreach { report =>
      val content = javafx.scene.input.ClipboardContent()
      content.putString(AgentReport.text(report, root.getFileName.toString))
      javafx.scene.input.Clipboard.getSystemClipboard.setContent(content)
    }
    period.valueProperty.addListener((_, _, _) => refresh())
    by.valueProperty.addListener((_, _, _) => refresh())
    show(AgentReport.of(Vector.empty, clock() - 30 * 86_400_000L, clock(), AgentReport.By.Process))
    refresh()
    whole
