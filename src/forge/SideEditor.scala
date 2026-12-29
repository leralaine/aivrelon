package forge

import javafx.geometry.Pos
import javafx.scene.input.{MouseButton, MouseEvent}
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.scene.control.Label
import org.fxmisc.richtext.{CodeArea, LineNumberFactory}

/** The second file beside the editor. It only shows: a click in it brings the editor, with all it knows, to this side.
  * `taken` hears the place of the click, `closed` that the person closed it.
  */
final class SideEditor(taken: (SourceFile, Int) => Unit, closed: () => Unit):
  private val area = CodeArea()
  private val name = Label()
  private var shown = Option.empty[SourceFile]
  area.setEditable(false)
  area.getStyleClass.add("code-area")
  area.setParagraphGraphicFactory(LineNumberFactory.get(area))
  area.addEventFilter(
    MouseEvent.MOUSE_PRESSED,
    event =>
      if event.getButton == MouseButton.PRIMARY then
        shown.foreach { file =>
          val at = area.hit(event.getX, event.getY).getInsertionIndex
          event.consume()
          taken(file, at)
        }
  )

  val pane: VBox =
    val gap = Region()
    HBox.setHgrow(gap, Priority.ALWAYS)
    val bar = HBox(8, name, gap, Ui.button("✕", "icon-button")(closed()))
    bar.setAlignment(Pos.CENTER_LEFT)
    bar.setStyle("-fx-padding: 2px 8px;")
    name.getStyleClass.add("muted")
    val scroller = org.fxmisc.flowless.VirtualizedScrollPane[CodeArea](area)
    VBox.setVgrow(scroller, Priority.ALWAYS)
    val box = VBox(bar, scroller)
    box.getStyleClass.add("editor-shell")
    box

  def file: Option[SourceFile] = shown

  /** Shows the file with its colours. The view stays where it was for the same file. */
  def show(file: SourceFile, top: Option[Int] = None): Unit =
    val line = top.getOrElse(if shown.contains(file) && !area.getVisibleParagraphs.isEmpty then
      area.firstVisibleParToAllParIndex()
    else 0)
    shown = Some(file)
    name.setText(file.name)
    val text = file.code
    area.replaceText(text)
    area.setStyleSpans(0, SyntaxHighlighter.compute(file.name, file.language, text))
    area.showParagraphAtTop(line.max(0).min(area.getParagraphs.size - 1))
