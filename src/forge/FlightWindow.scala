package forge

import java.nio.file.Path
import javafx.scene.control.{ListCell, ListView, TextArea, TextField}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** Tools → Flight Recorder: what happened, the project as it was before a change, and a report for a bug. */
object FlightWindow:
  def content(
    root: Path,
    version: String,
    open: Path => Unit,
    into: Path = Copies.usual,
    confirm: String => Boolean = _ => false
  ): VBox =
    val list = ListView[FlightRecorder.Event]()
    list.setCellFactory(_ =>
      new ListCell[FlightRecorder.Event]:
        override def updateItem(item: FlightRecorder.Event, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty then null else s"${FlightRecorder.when(item)}   ${item.kind}   ${item.text}")
    )
    VBox.setVgrow(list, Priority.ALWAYS)
    val filter = TextField()
    filter.setPromptText("Filter")
    val details = TextArea()
    details.setEditable(false)
    details.setPrefRowCount(10)
    details.getStyleClass.add("code-output")
    val said = Ui.label("Names and results are kept, never the text of files, questions or answers.", "muted wrap")
    def selected = Option(list.getSelectionModel.getSelectedItem)
    def refresh(): Unit =
      val wanted = filter.getText.toLowerCase
      list.getItems.setAll(FlightRecorder.events(root).reverse.filter(event =>
        (event.kind + " " + event.text).toLowerCase.contains(wanted)
      ).asJava)
      ()
    filter.textProperty.addListener((_, _, _) => refresh())
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).foreach { event =>
        details.setText(event.change.flatMap(id =>
          ChangeSets.madeDiff(root, id, file => !Ignore.leftOut(root, file))
        ).getOrElse(event.text))
      }
    )
    var copying = false
    // A large project takes long to copy, so the window goes on meanwhile.
    def copied(make: => Either[String, Path], note: String = ""): Unit = if !copying then
      copying = true
      said.setText("Copying...")
      InBackground(make) { result =>
        copying = false
        result.fold(problem => Left(Problems.text(problem)), identity).fold(
          said.setText,
          copy => {
            said.setText("A separate copy was made: " + copy + note)
            open(copy)
          }
        )
      }
    // Two rows: the copies of the project, and what is told about a problem. One row was wider than the window.
    val copies = Ui.row(
      Ui.button("Refresh")(refresh()),
      Ui.button("Open a Copy of Now")(copied(Copies.make(root, "copy", into))),
      Ui.button("Open Without This and Later Changes")(selected.flatMap(_.change) match
        case Some(id) => copied(Copies.before(root, id, into), ". What you edited by hand since then is still in it.")
        case None     => said.setText("Choose an applied change in the list.")),
      Ui.button("Delete Copies…") {
        val found = Copies.kept(into, root)
        if found.isEmpty then said.setText("There are no copies to delete.")
        else if confirm(s"Delete ${found.size} copies in $into? What was changed in them is lost.") then
          InBackground(found.foreach(Copies.delete(_, into)))(result =>
            said.setText(result.fold(Problems.text, _ => "The copies are deleted."))
          )
      }
    )
    val reports = Ui.row(
      Ui.button("Bug Report...")(details.setText(FlightRecorder.report(root, version))),
      Ui.button("Save Recording")(said.setText(OwnFiles.write(
        root,
        ".aivrelon/flight/recording.txt",
        "The recording is in recording.jfr beside this file.\n"
      )
        .fold(
          identity,
          note =>
            if Recording.save(note.resolveSibling("recording.jfr")) then
              "Saved: " + note.resolveSibling("recording.jfr")
            else "This Java cannot record"
        ))),
      Ui.button("Save Text")(if details.getText.nonEmpty then
        said.setText(OwnFiles.write(root, ".aivrelon/flight/report.md", details.getText).fold(
          identity,
          target => "Saved: " + target
        )))
    )
    refresh()
    VBox(10, filter, list, details, said, copies, reports)
