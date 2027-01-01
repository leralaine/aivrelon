package forge

import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*

/** The part of the window of packs that brings the keys, the theme, the settings and the recent projects of VS Code or
  * a JetBrains IDE. It shows only when one of them is on this computer; the files are read beside the window.
  */
final class ImportPanel(
  places: () => EditorImport.Places,
  bring: (Imported, Set[ImportPart]) => String,
  reading: (FoundEditor, EditorImport.Places) => Imported = EditorImport.read
):
  import Ui.{button, label, row}

  private val editors = VBox(4)
  private val parts = VBox(4)
  private val answer = label("", "muted small wrap")
  private val notes = label("", "muted small wrap")
  private val take = button("Bring these")(())
  private val choices = ToggleGroup()
  private var read: Option[Imported] = None
  private var ticked = Map.empty[ImportPart, CheckBox]

  /** Counts the choices: a read that ends after another choice was made is dropped. */
  private var asked = 0

  val node: VBox = VBox(
    6,
    label("Bring from another editor", "field-label"),
    editors,
    parts,
    notes,
    row(take),
    answer
  )
  answer.setAccessibleText("What was brought")
  take.setAccessibleText("Bring these")
  take.setDisable(true)
  show(false)

  private def show(on: Boolean): Unit =
    node.setVisible(on)
    node.setManaged(on)

  /** Looks for the editors beside the window; shows the panel when there is one. */
  def load(): Unit =
    val where = places()
    InBackground(EditorImport.found(where)) { found =>
      val list = found.getOrElse(Vector.empty)
      show(list.nonEmpty)
      editors.getChildren.setAll(list.map { editor =>
        val radio = RadioButton(editor.title)
        radio.setToggleGroup(choices)
        radio.setAccessibleText("From " + editor.title)
        radio.setOnAction(_ => choose(editor, where))
        radio
      }*)
      val none = RadioButton("Nothing")
      none.setToggleGroup(choices)
      none.setAccessibleText("From no other editor")
      none.setSelected(true)
      none.setOnAction(_ => clear())
      if list.nonEmpty then editors.getChildren.add(none)
    }

  private def clear(): Unit =
    asked += 1
    answer.setText("")
    read = None
    ticked = Map.empty
    parts.getChildren.clear()
    notes.setText("")
    take.setDisable(true)

  private def choose(editor: FoundEditor, where: EditorImport.Places): Unit =
    clear()
    val mine = asked
    answer.setText("Reading the settings of " + editor.title + "…")
    InBackground(reading(editor, where)) { result =>
      if mine == asked then shown(editor, result)
    }

  private def shown(editor: FoundEditor, result: scala.util.Try[Imported]): Unit =
    result.toEither.left.map(Problems.text) match
      case Left(problem)   => answer.setText(s"The settings of ${editor.title} cannot be read: $problem")
      case Right(imported) =>
        answer.setText("")
        read = Some(imported)
        val lines = imported.lines
        ticked = lines.map((part, text) =>
          val box = CheckBox(text)
          box.setWrapText(true)
          box.setSelected(true)
          box.setAccessibleText(text)
          box.setOnAction(_ => take.setDisable(!ticked.values.exists(_.isSelected)))
          part -> box
        ).toMap
        parts.getChildren.setAll(lines.map((part, _) => ticked(part))*)
        if lines.isEmpty then answer.setText(s"${editor.title} has nothing aivrelon can take.")
        notes.setText(imported.notes.mkString("\n"))
        take.setDisable(lines.isEmpty)

  take.setOnAction(_ =>
    read.foreach { imported =>
      answer.setText(bring(imported, ticked.collect { case (part, box) if box.isSelected => part }.toSet))
    }
  )
  node.setAlignment(Pos.TOP_LEFT)
