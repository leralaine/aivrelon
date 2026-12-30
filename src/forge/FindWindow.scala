package forge

import javafx.geometry.Insets
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyEvent}
import javafx.scene.layout.*
import javafx.stage.{Modality, Stage}
import java.nio.file.Path
import scala.util.Try

object FindWindow:
  /** What the window of Find in Files needs from the editor. */
  trait Ide:
    def current(open: Project): Boolean
    def files: Vector[SourceFile]

    /** The file in front. */
    def front: SourceFile
    def open(file: SourceFile, line: Int): Unit

    /** Changes the text of the file in front. */
    def edit(text: String): Unit

    /** A file was written past the editor. */
    def changed(file: Path): Unit
    def written(): Unit
    def status(text: String): Unit
    def ui: Ui

/** Edit → Find in Files: every line of the project with the text, or every place with the shape of code, and Replace
  * All.
  */
final class FindWindow(ide: FindWindow.Ide):
  def apply(open: Project, initial: String): Stage =
    val query = TextField(initial)
    query.setPromptText("Text to find")
    val replacement = TextField()
    replacement.setPromptText("Replace with")
    val matchCase = CheckBox("Match case")
    val shape = CheckBox("By code structure")
    shape.setTooltip(Tooltip(
      "Spaces and line ends do not matter. $a$ stands for a part of an expression, $*a$ for several:\nassertEquals($a$, $b$)"
    ))
    val summary = Label()
    summary.getStyleClass.add("soft")
    val explained = Label("Spaces and line ends do not matter; $a$ stands for any part of an expression, as in " +
      "assertEquals($a$, $b$)")
    explained.getStyleClass.addAll("muted", "small", "wrap")
    explained.visibleProperty.bind(shape.selectedProperty)
    explained.managedProperty.bind(explained.visibleProperty)
    val results = ListView[Hit]()
    // The first line of each file carries its header, so that the path is written once a file.
    var counts = Map.empty[String, Int]
    var firsts = Set.empty[Hit]
    var length = 0
    results.setCellFactory(_ =>
      new ListCell[Hit]:
        override def updateItem(hit: Hit, empty: Boolean): Unit =
          super.updateItem(hit, empty)
          setText(null)
          setGraphic(if empty || hit == null then null
          else
            val (before, found, after) = FindInFiles.parts(hit, length)
            val matched = javafx.scene.text.Text(found)
            matched.getStyleClass.add("find-hit")
            val words = Vector(
              javafx.scene.text.Text(s"${hit.line}   " + before.stripLeading),
              matched,
              javafx.scene.text.Text(after)
            ).tapEach(_.getStyleClass.add("find-line"))
            val line = javafx.scene.text.TextFlow(words*)
            if !firsts(hit) then line
            else
              val name = hit.file.split('/').last
              val header = Label(s"$name   ${hit.file}   (${counts.getOrElse(hit.file, 0)})")
              header.getStyleClass.add("row-title")
              VBox(2, header, line))
    )
    // A newer question stops the older one, which may be in the middle of a large project.
    val searching = Tasks.Latest()
    lazy val index = SearchIndex(open.root)
    def search(): Unit =
      val (wanted, exactly, structural) = (query.getText, matchCase.isSelected, shape.isSelected)
      // What is open is searched as the editor has it, the rest as it is on disk.
      val all = ide.files.map(file => (file, open.loaded(file)))
      summary.setText("Searching...")
      searching { ticket =>
        def texts = all.iterator.takeWhile(_ => !ticket.cancelled).map((file, known) =>
          file.name -> known.getOrElse(Try(open.peek(file)).getOrElse(""))
        )
        if structural then Structural.search(texts, wanted)
        else
          val found = FindInFiles.search(
            index.texts(
              all.iterator.takeWhile(_ => !ticket.cancelled).map((file, known) => (file, known, open.paths.get(file))),
              wanted,
              open.peek
            ),
            wanted,
            exactly
          )
          if !ticket.cancelled then
            val present = all.map(_._1.name).toSet
            index.save(present)
          found
      } { found =>
        val hits = found.getOrElse(Vector.empty)
        counts = FindInFiles.files(hits).toMap
        firsts = hits.groupBy(_.file).values.map(_.head).toSet
        // A structural match has no fixed length: only the beginning of its line is known.
        length = if structural then 0 else wanted.length
        results.getItems.setAll(hits*)
        summary.setText(if wanted.isEmpty then ""
        else if hits.size >= FindInFiles.limit then s"First ${FindInFiles.limit} lines"
        else
          val many = counts.size
          s"${hits.size} line${if hits.size == 1 then "" else "s"} in $many file${if many == 1 then "" else "s"}")
      }
    def show(): Unit = Option(results.getSelectionModel.getSelectedItem).filter(_ => ide.current(open)).foreach { hit =>
      ide.files.find(_.name == hit.file).foreach(ide.open(_, hit.line))
    }
    val apply = Button("Replace All")
    def plural(count: Int, one: String) = s"$count $one${if count == 1 then "" else "s"}"
    def change(plan: Replacement.Plan): Unit =
      // What the editor holds is changed here; the other files are written beside the window.
      val (held, away) = plan.changes.partition(found => open.loaded(found.file).nonEmpty)
      val refused = held.flatMap { found =>
        val file = found.file
        if !open.loaded(file).contains(found.before) then Some(file -> "Changed in the meantime")
        else if file == ide.front then
          ide.edit(found.after)
          None
        else
          file.code = found.after
          Try(open.save(file)).failed.toOption.map { error =>
            file.code = found.before
            file -> Problems.text(error)
          }
      }
      InBackground(Replacement.write(open, away)) { written =>
        val skipped = refused ++ written.fold(error => away.map(found => found.file -> error.toString), identity)
        apply.setDisable(false)
        if ide.current(open) then
          val left = skipped.map(_._1).toSet
          plan.changes.filterNot(found => left(found.file)).foreach { found =>
            // A file that was opened while it was being written shows what is on the disk now.
            if away.contains(found) && open.loaded(found.file).nonEmpty && !open.dirty(found.file) then
              open.release(found.file)
              open.load(found.file)
              if found.file == ide.front then ide.edit(found.file.code)
            open.paths.get(found.file).foreach(ide.changed)
          }
          ide.written()
          val places = plan.changes.filterNot(found => left(found.file)).map(_.places).sum
          ide.status("Replaced " + plural(places, "place"))
          if skipped.nonEmpty then
            ide.ui.error(
              plural(skipped.size, "file") + " left as before",
              skipped.take(12).map((file, reason) => s"${file.name}: $reason").mkString("\n")
            )
          search()
      }
    def replaceAll(): Unit = if ide.current(open) && !apply.isDisabled then
      val (wanted, next, exactly, structural) =
        (query.getText, replacement.getText, matchCase.isSelected, shape.isSelected)
      val all = ide.files.map(file => (file, open.loaded(file)))
      apply.setDisable(true)
      summary.setText("Counting...")
      InBackground(Replacement.plan(open, all, wanted, next, exactly, structural)) { result =>
        val confirmed = result.toOption.filter(_ => ide.current(open)).filter { plan =>
          if plan.changes.isEmpty then
            summary.setText("Nothing to replace")
            false
          else
            val names = plan.changes.map(_.file.name)
            ide.ui.confirm(
              s"Replace ${plural(plan.places, "place")} in ${plural(names.size, "file")}?",
              names.take(12).mkString("\n") + (if names.size > 12 then s"\nand ${names.size - 12} more" else "") +
                (if plan.unread.isEmpty then ""
                 else s"\n\n${plural(plan.unread.size, "file")} could not be read and will not change.") +
                "\n\nFiles other than the one in front are saved at once.",
              "Replace All"
            )
        }
        result.failed.foreach(error => ide.ui.error("Cannot replace", Problems.text(error)))
        confirmed match
          case Some(plan) => change(plan)
          case None       => apply.setDisable(false)
      }

    val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(300))
    pause.setOnFinished(_ => search())
    query.textProperty().addListener((_, _, _) => pause.playFromStart())
    matchCase.setOnAction(_ => search())
    shape.setOnAction(_ =>
      matchCase.setDisable(shape.isSelected)
      search()
    )
    results.getSelectionModel.selectedItemProperty().addListener((_, _, _) => show())
    apply.setOnAction(_ => replaceAll())
    val bottom = HBox(10, replacement, apply)
    HBox.setHgrow(replacement, Priority.ALWAYS)
    val box = VBox(8, query, bottom, HBox(12, matchCase, shape, summary), explained, results)
    box.setPadding(Insets(14))
    VBox.setVgrow(results, Priority.ALWAYS)
    val window = ide.ui.window("Find in Files", box, 720, 520)
    window.initModality(Modality.NONE)
    // The list and the fields keep Escape for themselves, so it is taken before them.
    box.addEventFilter(
      KeyEvent.KEY_PRESSED,
      event =>
        if event.getCode == KeyCode.ESCAPE then
          event.consume()
          window.close()
    )
    window.show()
    query.requestFocus()
    search()
    window
