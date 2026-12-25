package forge

import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.{Label, ScrollPane}
import javafx.scene.layout.*

/** Rows and cards that the panels of project tools share. */
object PanelParts:
  def line(nodes: Node*): HBox =
    val row = HBox(8, nodes*)
    row.setAlignment(Pos.CENTER_LEFT)
    row
  def wide(label: Label): Label =
    label.setMaxWidth(Double.MaxValue)
    label.setMinWidth(0)
    HBox.setHgrow(label, Priority.ALWAYS)
    label
  def card(nodes: Node*): VBox =
    val box = VBox(8, nodes*)
    box.getStyleClass.add("card")
    box
  def heading(title: String, actions: Node*): HBox = line((wide(Ui.label(title, "section-title")) +: actions)*)
  def scrolled(body: VBox): ScrollPane =
    val scroll = ScrollPane(body)
    scroll.setFitToWidth(true)
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    scroll.getStyleClass.add("plain-scroll")
    VBox.setVgrow(scroll, Priority.ALWAYS)
    scroll
