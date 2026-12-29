package forge

import javafx.scene.layout.*
import javafx.scene.control.{TabPane, Tooltip}
import javafx.scene.Cursor
import java.util.prefs.Preferences

final class Docks(root: BorderPane, left: VBox, right: VBox, tabs: TabPane, prefs: Preferences):
  // Keep dock dimensions here. JavaFX reapplies CSS sizes when the theme changes.
  private var projectWidth = prefs.getDouble("dock.project", 0)
  private var aiWidth = prefs.getDouble("dock.ai", 0)
  private var height = prefs.getDouble("dock.console", 0)
  private def bound(n: Double, min: Double, max: Double) = n.min(max).max(min)
  private def resize(): Unit =
    val width = root.getWidth.max(1100)
    val total = width - 450
    val a = bound(if aiWidth > 0 then aiWidth else width * .237, 288, total - 195)
    val b =
      bound(if projectWidth > 0 then projectWidth else width * .185, 195, total - (if right.isVisible then a else 0))
    left.setPrefWidth(b)
    right.setPrefWidth(a)
    fitConsole(if height > 0 then height else 178)

  /** Never taller than what is left: else the bar at the bottom would be pushed out of the window. */
  private def fitConsole(wanted: Double): Unit =
    tabs.setPrefHeight(135)
    // What the window needs with the smallest console tells how much more it may have.
    val free = if root.getHeight > 0 then root.getHeight - root.minHeight(-1) else wanted
    tabs.setPrefHeight(bound(wanted, 135, 135 + free))

  private def grip(key: String, vertical: Boolean, size: () => Double, set: Double => Unit, sign: Double): Region =
    val handle = Region()
    handle.getStyleClass.addAll("dock-grip", key)
    if vertical then
      handle.setMinWidth(6)
      handle.setCursor(Cursor.H_RESIZE)
    else
      handle.setMinHeight(6)
      handle.setCursor(Cursor.V_RESIZE)
    Tooltip.install(handle, Tooltip("Drag to resize · Double-click to reset"))
    var origin = 0.0
    var initial = 0.0
    handle.setOnMousePressed(e =>
      origin = if vertical then e.getScreenX else e.getScreenY
      initial = size()
      e.consume()
    )
    handle.setOnMouseDragged(e =>
      val delta = (if vertical then e.getScreenX else e.getScreenY) - origin
      set(math.max(1, initial + sign * delta))
      resize()
      e.consume()
    )
    handle.setOnMouseReleased(_ =>
      val value = size()
      set(value)
      prefs.putDouble(key, value)
    )
    handle.setOnMouseClicked(e =>
      if e.getClickCount == 2 then
        set(0)
        prefs.remove(key)
        resize()
    )
    handle

  left.setMinWidth(195)
  right.setMinWidth(288)
  tabs.setMinHeight(135)
  val projectGrip = grip("dock.project", true, () => left.getPrefWidth, w => projectWidth = w, 1)
  val assistant = HBox(grip("dock.ai", true, () => right.getPrefWidth, w => aiWidth = w, -1), right)
  assistant.visibleProperty().bind(right.visibleProperty())
  assistant.managedProperty().bind(right.visibleProperty())
  val console = VBox(grip("dock.console", false, () => tabs.getPrefHeight, h => height = h, -1), tabs)
  console.visibleProperty().bind(tabs.visibleProperty())
  console.managedProperty().bind(tabs.visibleProperty())
  root.widthProperty().addListener((_, _, _) => resize())
  root.heightProperty().addListener((_, _, _) => resize())
  right.visibleProperty().addListener((_, _, _) => resize())
  def reveal(wanted: Double = 230): Unit =
    if height == 0 && tabs.getPrefHeight < wanted then fitConsole(wanted)
  tabs.visibleProperty().addListener((_, _, _) => resize())
  // The sizes of the parts are known only when the window has been laid out once.
  def settle(): Unit = javafx.application.Platform.runLater(() => resize())
  resize()
