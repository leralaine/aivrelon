package forge

import javafx.geometry.{Insets, Pos}
import javafx.scene.control.{Button, Label, TextArea}
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import Conflicts.Part

/** Yours, the result and theirs, one difference after another. `done` hears the whole resolved file. */
object ConflictWindow:
  def open(ui: Ui, name: String, parts: Vector[Part], done: String => Unit): Unit =
    val differ = parts.collect { case part: Part.Differ => part }
    val chosen = Array.fill(differ.size)(Option.empty[String])
    var at = 0
    var showing = false
    val title = Label()
    def area(editable: Boolean): TextArea =
      val box = TextArea()
      box.setEditable(editable)
      box.setStyle("-fx-font-family: Menlo, Consolas, monospace;")
      VBox.setVgrow(box, Priority.ALWAYS)
      box
    val (yours, result, theirs) = (area(false), area(true), area(false))
    val apply = Button("Apply and mark resolved")

    def refresh(): Unit =
      showing = true
      val part = differ(at)
      yours.setText(part.yours)
      theirs.setText(part.theirs)
      result.setText(chosen(at).getOrElse(part.base.getOrElse("")))
      showing = false
      mark()
    def mark(): Unit =
      val left = chosen.count(_.isEmpty)
      title.setText(s"Difference ${at + 1} of ${differ.size}" +
        (if chosen(at).isEmpty then " · not decided" else " · decided") + (if left > 0 then s" · $left left" else ""))
      apply.setDisable(left > 0)
    result.textProperty().addListener((_, _, text) =>
      if !showing then
        chosen(at) = Some(text)
        mark()
    )
    def go(by: Int): Unit =
      at = Math.floorMod(at + by, differ.size)
      refresh()
    def take(text: Part.Differ => String): Unit =
      chosen(at) = Some(text(differ(at)))
      // On to the next one that waits.
      at = (1 until differ.size).map(step => (at + step) % differ.size).find(chosen(_).isEmpty).getOrElse(at)
      refresh()
    def takeAll(text: Part.Differ => String): Unit =
      differ.indices.filter(chosen(_).isEmpty).foreach(index => chosen(index) = Some(text(differ(index))))
      refresh()

    def button(text: String)(work: => Unit): Button =
      val made = Button(text)
      made.setMinWidth(Region.USE_PREF_SIZE)
      made.setOnAction(_ => work)
      made
    def column(head: String, box: TextArea): VBox =
      val label = Label(head)
      label.getStyleClass.add("muted")
      val made = VBox(4, label, box)
      made.setPrefWidth(340)
      HBox.setHgrow(made, Priority.ALWAYS)
      made
    def row(nodes: javafx.scene.Node*): HBox =
      val made = HBox(8, nodes*)
      made.setAlignment(Pos.CENTER_LEFT)
      made

    val columns =
      HBox(8, column("Yours", yours), column("Result (you can write here)", result), column("Theirs", theirs))
    VBox.setVgrow(columns, Priority.ALWAYS)
    val gap = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    val box = VBox(
      10,
      row(button("‹")(go(-1)), button("›")(go(1)), title),
      columns,
      row(
        button("Take yours")(take(_.yours)),
        button("Take theirs")(take(_.theirs)),
        button("Take both")(take(part => part.yours + part.theirs))
      ),
      row(button("All left: yours")(takeAll(_.yours)), button("All left: theirs")(takeAll(_.theirs)), gap, apply)
    )
    box.setPadding(Insets(14))
    val window = ui.window("Conflicts in " + name, box, 1060, 600)
    apply.setOnAction(_ =>
      if chosen.forall(_.nonEmpty) then
        window.close()
        done(Conflicts.join(parts, chosen.toVector.map(_.get)))
    )
    refresh()
    window.show()
