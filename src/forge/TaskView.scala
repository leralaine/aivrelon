package forge

import javafx.animation.{KeyFrame, Timeline}
import javafx.scene.control.{Button, ScrollPane}
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.util.Duration

/** The Tasks panel. It draws the queue again when the queue changes and, while something runs, once a second for the
  * times; a stopped one says so at once.
  */
final class TaskView(queue: TaskQueue):
  private val rows = VBox(6)
  private val empty =
    Ui.label("Nothing runs now. Builds, answers of an AI, downloads and voice appear here.", "muted wrap")
  private val scroll = ScrollPane(rows)
  scroll.setFitToWidth(true)
  scroll.getStyleClass.add("plain-scroll")
  VBox.setVgrow(scroll, Priority.ALWAYS)
  val node: VBox = VBox(Ui.paneHeader("Tasks"), scroll)
  node.getStyleClass.add("side-view")
  VBox.setVgrow(node, Priority.ALWAYS)
  private val ticking = Timeline(KeyFrame(Duration.seconds(1), _ => draw()))
  ticking.setCycleCount(javafx.animation.Animation.INDEFINITE)
  queue.onChange(() => Threads.ui(draw()))
  draw()

  private def row(entry: TaskQueue.Entry): Region =
    val title = Ui.label(entry.title, "row-title wrap")
    val state = Ui.label(entry.state.title + " · " + queue.elapsed(entry), "muted small")
    state.getStyleClass.add("task-" + entry.state.title)
    val text = VBox(2, title, state)
    HBox.setHgrow(text, Priority.ALWAYS)
    val line = HBox(8, text)
    if entry.state == TaskQueue.State.Running && entry.stop.nonEmpty then
      val stop = Button("Stop")
      stop.setAccessibleText("Stop " + entry.title)
      stop.setOnAction(_ => queue.stop(entry))
      line.getChildren.add(stop)
    line.getStyleClass.add("card")
    line

  private[forge] def draw(): Unit =
    val now = queue.now
    rows.getChildren.setAll((if now.isEmpty then Vector(empty) else now.map(row))*)
    if queue.running > 0 then ticking.play() else ticking.stop()
