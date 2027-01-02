package forge

import javafx.scene.control.{ChoiceBox, Labeled, TableView}
import javafx.scene.layout.VBox
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*
import AgentLedger.{Outcome, Tag}

/** Tools → Return of the Agents shows the ledger of the project; a count that must stay zero stands first (F11). */
class AppAgentsTest extends AppSuite:
  override protected def files = Map("a.txt" -> "a\n")
  override protected def keeps(opened: Stage): Boolean =
    Option(opened.getTitle).exists(_.endsWith("Return of the Agents"))

  private def window: Option[Stage] =
    Window.getWindows.asScala.collectFirst { case found: Stage if found.isShowing && keeps(found) => found }
  private def all = window.toVector.flatMap(found => nodes(found.getScene.getRoot))
  private def texts: Vector[String] = all.collect { case shown: Labeled if shown.getText != null => shown.getText }
  private def table: TableView[Vector[String]] =
    all.collectFirst { case found: TableView[?] => found.asInstanceOf[TableView[Vector[String]]] }.get

  test("the window compares processes, then models, and puts a false green first") {
    val now = System.currentTimeMillis()
    val pipeline = Tag("issue-1", "pipeline", "Claude", "implementer")
    val battle = Tag("battle-1", "battle", "Codex", "contender")
    AgentLedger.started(folder, pipeline.copy(agent = "", role = ""), now - 60_000)
    AgentLedger.call(folder, pipeline, now - 50_000, 5_000, Usage(total = Some(1200)))
    AgentLedger.outcome(folder, pipeline, Outcome.Accepted, now - 10_000)
    AgentLedger.call(folder, battle, now - 40_000, 3_000, Usage.unknown)
    AgentLedger.outcome(folder, battle, Outcome.Rejected, now - 9_000)
    // Opened as the person opens it: Tools → Return of the Agents.
    val tools = on(ide.usualMenus).find(_._1 == "Tools").get._2
    val item = tools.collectFirst { case MenuEntry.Item("Return of the Agents…", _, _, _, action) => action }
    on(item.getOrElse(fail("no Return of the Agents in Tools"))())
    waitFor("the report")(window.nonEmpty && table.getItems.size == 2)
    val rows = on(table.getItems.asScala.toVector)
    assertEquals(rows.map(_.head), Vector("battle", "pipeline"))
    assertEquals(rows.map(_(5)), Vector("unknown", "1,200 tokens"))
    assert(on(texts).exists(_.startsWith("Kept at zero: false green statuses 0")), texts)
    val shown = on(window.get.getScene.getRoot.asInstanceOf[VBox].getChildren.asScala.toVector)
    assert(shown.head.getId != "agents-zero", "zero counts stand after the table while they are zero")

    AgentLedger.checked(folder, pipeline, true, "1234567890", at = now - 8_000)
    AgentLedger.checked(folder, pipeline, false, "1234567890", "check test", at = now - 7_000)
    on {
      all.collectFirst { case box: ChoiceBox[?] if box.getId == "agents-by" => box.asInstanceOf[ChoiceBox[String]] }
        .get.setValue("Model")
    }
    waitFor("by model")(table.getItems.asScala.toVector.map(_.head) == Vector("Claude", "Codex"))
    waitFor("the false green first")(
      window.get.getScene.getRoot.asInstanceOf[VBox].getChildren.asScala.headOption.map(_.getId) ==
        Some("agents-zero")
    )
    assert(on(texts).exists(_.startsWith("! False green statuses: 1")), texts)
    assert(on(texts).exists(_.contains("issue-1 · 1234567 passed its checks, then failed")), texts)
  }
