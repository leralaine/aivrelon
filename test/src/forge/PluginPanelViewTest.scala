package forge

import com.google.gson.JsonObject
import javafx.scene.control.*

/** A panel that a plugin describes: what the person sees of it and what goes back to the plugin. Nothing is read from
  * disk.
  */
class PluginPanelViewTest extends UiSuite:
  private var events = Vector.empty[(String, Option[String], JsonObject)]
  private lazy val view = PluginPanelView((id, value, values) => events :+= ((id, value.map(_.getAsString), values)))

  private def panel(field: String = "start", on: Boolean = false, level: Double = 3, rows: Int = 2) = PluginPanel(
    "Demo",
    Vector(
      PanelItem.Text("A title", "title"),
      PanelItem.Text("quiet", "muted"),
      PanelItem.Text("x = 1", "code"),
      PanelItem.Text("careful", "warning"),
      PanelItem.Text("plain", "normal"),
      PanelItem.Button("go", "Go", true),
      PanelItem.Button("stop", "Stop", false),
      PanelItem.Field("name", "Name", field),
      PanelItem.Switch("loud", "Loud", on),
      PanelItem.Slider("level", "Level", 0, 10, level),
      PanelItem.Slider("part", "Part", 0, 1, 0.25),
      PanelItem.Rows("list", Vector.tabulate(rows)(i => ("id" + i, "row " + i + "\nmore"))),
      PanelItem.Table(Vector("A", "B"), Vector(Vector("1", "2"), Vector("3")))
    )
  )

  private def find[A](kind: PartialFunction[javafx.scene.Node, A]): Vector[A] = on(nodes(view.node).collect(kind))
  private def field = find { case found: TextField => found }.head
  private def check = find { case found: CheckBox => found }.head
  private def slider = find { case found: Slider => found }.head

  test("every kind of item is drawn, and each control tells the plugin what it holds") {
    shown(view.node)
    on(view.show(panel()))
    on(host.layout())
    press(view.node, "Go")
    assertEquals(events.last._1, "go")
    val values = events.last._3
    assertEquals(values.get("name").getAsString, "start")
    assertEquals(values.get("loud").getAsBoolean, false)
    assertEquals(values.get("level").getAsInt, 3)
    assertEquals(values.get("part").getAsDouble, 0.25)
    val (input, box, scale) = (field, check, slider)
    on {
      input.setText("typed")
      input.fireEvent(javafx.event.ActionEvent())
    }
    assertEquals(events.last._1 -> events.last._2, "name" -> Some("typed"))
    on(box.fire())
    assertEquals(events.last._1 -> events.last._2, "loud" -> Some("true"))
    val before = events.size
    on {
      scale.setValue(7.4)
      scale.getOnKeyReleased.handle(null)
      scale.getOnMouseReleased.handle(null)
    }
    assertEquals(events.size, before + 1, "one message for one change")
    assertEquals(events.last._1 -> events.last._2, "level" -> Some("7"))
    val list = find { case found: ListView[?] => found }.head
    on {
      list.getSelectionModel.select(1)
      list.fireEvent(javafx.scene.input.KeyEvent(
        javafx.scene.input.KeyEvent.KEY_PRESSED,
        "",
        "",
        javafx.scene.input.KeyCode.ENTER,
        false,
        false,
        false,
        false
      ))
    }
    assertEquals(events.last._1 -> events.last._2, "list" -> Some("id1"))
  }

  test("what the person typed stays until the plugin really changes the value") {
    shown(view.node)
    on(view.show(panel()))
    val (input, box, scale) = (field, check, slider)
    on {
      input.setText("mine")
      box.setSelected(true)
      scale.setValue(8)
    }
    // Only the list changed.
    on(view.show(panel(rows = 5)))
    def now = { val (a, b, c) = (field, check, slider); on((a.getText, b.isSelected, c.getValue)) }
    assertEquals(now, ("mine", true, 8.0))
    on(view.show(panel(field = "new", on = true, level = 1)))
    assertEquals(now, ("new", true, 1.0))
  }

  test("the field that has the keyboard keeps it, with its cursor, when the panel is drawn again") {
    shown(view.node)
    on(view.show(panel()))
    val input = field
    on {
      stage.toFront()
      host.applyCss()
    }
    // On a busy machine the keyboard may land a moment later, or the window may take it back: asked until it holds.
    waitFor("the field has the keyboard and the selection") {
      if input.getScene.getFocusOwner ne input then input.requestFocus()
      if input.getSelection.getStart != 1 || input.getSelection.getEnd != 3 then input.selectRange(1, 3)
      input.getScene.getFocusOwner eq input
    }
    on(view.show(panel(rows = 3)))
    val again = field
    assertEquals(on(again.getSelection.getStart -> again.getSelection.getEnd), 1 -> 3)
  }
