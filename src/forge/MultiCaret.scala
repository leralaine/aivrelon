package forge

import java.util.Collection as Styles
import javafx.scene.input.{KeyCode, KeyEvent, MouseButton, MouseEvent}
import org.fxmisc.richtext.{CaretNode, CodeArea, SelectionImpl}
import MultiCursor.Range

/** Several cursors in the editor. The area's own cursor is the newest of them; the others are drawn beside it. */
final class MultiCaret(area: CodeArea, tab: () => String, told: String => Unit):
  private type Area = SelectionImpl[Styles[String], String, Styles[String]]
  private var others = Vector.empty[(Area, CaretNode)]
  private var changing = false
  private var made = 0

  def active: Boolean = others.nonEmpty

  private def ranges: Vector[Range] =
    others.map((selection, caret) =>
      Range(
        if caret.getPosition == selection.getStartPosition then selection.getEndPosition
        else selection.getStartPosition,
        caret.getPosition
      )
    ) :+
      Range(area.getAnchor, area.getCaretPosition)

  def clear(): Unit = if active then
    // The text may have just become shorter, as with another file. All of them go to the start before any is taken
    // away: taking one away lays the text out, and that looks for the lines of those that are still there.
    others.foreach { (selection, caret) =>
      selection.selectRange(0, 0)
      caret.moveTo(0)
    }
    others.foreach { (selection, caret) =>
      area.removeSelection(selection)
      area.removeCaret(caret)
      selection.dispose()
      caret.dispose()
    }
    others = Vector.empty

  private def show(next: Vector[Range]): Unit =
    clear()
    others = next.init.map { range =>
      made += 1
      val selection = new Area("multi-selection-" + made, area)
      val caret = CaretNode("multi-caret-" + made, area)
      area.addSelection(selection)
      area.addCaret(caret)
      selection.selectRange(range.anchor, range.caret)
      caret.moveTo(range.caret)
      caret.setShowCaret(org.fxmisc.richtext.Caret.CaretVisibility.ON)
      selection -> caret
    }
    area.selectRange(next.last.anchor, next.last.caret)
    area.requestFollowCaret()
    if next.size > 1 then told(s"${next.size} cursors. Esc leaves one")

  private def change(result: (Vector[MultiCursor.Edit], Vector[Range])): Unit =
    val (edits, next) = result
    clear()
    changing = true
    try
      if edits.nonEmpty then
        // The last place comes first, so the places before it stay right. One Undo takes everything back.
        val builder = area.createMultiChange(edits.size)
        edits.foreach(edit => builder.replaceTextAbsolutely(edit.from, edit.until, edit.text))
        builder.commit()
    finally changing = false
    show(next)

  def nextOccurrence(): Unit = show(MultiCursor.nextOccurrence(area.getText, ranges))
  def addLine(up: Boolean): Unit = show(MultiCursor.addLine(area.getText, ranges, up))

  /** False when there is one cursor and the usual paste should do it. */
  def paste(text: String): Boolean =
    if active then change(MultiCursor.typed(ranges, text.replace("\r\n", "\n")))
    others.nonEmpty

  area.addEventFilter(
    KeyEvent.KEY_TYPED,
    event =>
      if active && area.isEditable then
        val text = event.getCharacter
        val command = event.isShortcutDown || event.isMetaDown || event.isControlDown && !event.isAltDown
        if !command && text.nonEmpty && text.charAt(0) >= ' ' && text.charAt(0) != 127 then
          change(MultiCursor.typed(ranges, text))
          event.consume()
  )

  area.addEventFilter(
    KeyEvent.KEY_PRESSED,
    event =>
      if active then
        val plain = !event.isShortcutDown && !event.isAltDown && !event.isControlDown
        def done(work: => Unit): Unit = { work; event.consume() }
        event.getCode match
          case KeyCode.ESCAPE         => done(clear())
          case KeyCode.LEFT if plain  => done(show(MultiCursor.move(area.getText, ranges, -1, event.isShiftDown)))
          case KeyCode.RIGHT if plain => done(show(MultiCursor.move(area.getText, ranges, 1, event.isShiftDown)))
          case KeyCode.BACK_SPACE if plain && area.isEditable =>
            done(change(MultiCursor.delete(area.getText, ranges, back = true)))
          case KeyCode.DELETE if plain && area.isEditable =>
            done(change(MultiCursor.delete(area.getText, ranges, back = false)))
          case KeyCode.ENTER if plain && area.isEditable => done(change(MultiCursor.typed(ranges, "\n")))
          case KeyCode.TAB if plain && area.isEditable   => done(change(MultiCursor.typed(ranges, tab())))
          case KeyCode.UP | KeyCode.DOWN | KeyCode.HOME | KeyCode.END | KeyCode.PAGE_UP | KeyCode.PAGE_DOWN if plain =>
            clear()
          case _ => ()
  )

  // Anything else that changes the text, and a click, go back to one cursor.
  area.plainTextChanges().subscribe(_ => if !changing then clear())
  area.addEventFilter(
    MouseEvent.MOUSE_PRESSED,
    event =>
      if event.getButton == MouseButton.PRIMARY then
        if event.isAltDown then
          val at = area.hit(event.getX, event.getY).getInsertionIndex
          show(MultiCursor.merged(ranges :+ Range.at(at)))
          event.consume()
        else clear()
  )
