package forge

import javafx.geometry.Pos
import javafx.scene.control.{Label, TextField, ToggleButton, Tooltip}
import javafx.scene.input.{KeyCode, KeyEvent}
import javafx.scene.layout.{HBox, Priority, VBox}
import org.fxmisc.richtext.CodeArea

/** The bar above the editor that finds, replaces and goes to a line. It stays open while the person works, counts the
  * places, marks them all and leaves the caret at the one found. It replaced a window that closed after each search
  * (aivrelon-137).
  */
final class FindBar(area: CodeArea, ide: FindBar.Ide):
  import TextTools.FindOptions

  enum Mode:
    case Find, Replace, Line

  val query = TextField()
  val replacement = TextField()
  val count = Label()
  val matchCase = toggle("Aa", "Match case")
  val wholeWord = toggle("W", "Whole word")
  val regex = toggle(".*", "Regular expression")
  private val previous = Ui.button("↑", "icon-button")(next(forward = false))
  private val following = Ui.button("↓", "icon-button")(next(forward = true))
  private val replaceOne = Ui.button("Replace")(replaceCurrent())
  private val replaceEvery = Ui.button("Replace all")(replaceAll())
  private val close = Ui.button("×", "icon-button")(hide())
  private val findRow = HBox(6, query, count, matchCase, wholeWord, regex, previous, following, close)
  private val replaceRow = HBox(6, replacement, replaceOne, replaceEvery)
  val pane = VBox(4, findRow, replaceRow)

  private var mode = Mode.Find
  private var places = Vector.empty[(Int, Int)]
  private var wrong = Option.empty[String]

  Seq(previous, following, close).zip(Seq("Previous place", "Next place", "Close")).foreach { (button, words) =>
    button.setTooltip(Tooltip(words))
    button.setAccessibleText(words)
    button.setFocusTraversable(false)
  }
  query.setAccessibleText("Text to find")
  replacement.setAccessibleText("Replace with")
  replacement.setPromptText("Replace with (with .* on, \\n is a new line)")
  HBox.setHgrow(query, Priority.ALWAYS)
  HBox.setHgrow(replacement, Priority.ALWAYS)
  findRow.setAlignment(Pos.CENTER_LEFT)
  replaceRow.setAlignment(Pos.CENTER_LEFT)
  count.getStyleClass.addAll("muted", "small")
  count.setMinWidth(Label.USE_PREF_SIZE)
  pane.getStyleClass.add("find-bar")
  pane.managedProperty.bind(pane.visibleProperty)
  replaceRow.managedProperty.bind(replaceRow.visibleProperty)
  pane.setVisible(false)

  query.textProperty.addListener((_, _, _) => if mode != Mode.Line then look(fromCaret = true))
  Seq(matchCase, wholeWord, regex).foreach(_.selectedProperty.addListener((_, _, _) => look(fromCaret = true)))
  area.textProperty.addListener((_, _, _) => if showing && mode != Mode.Line then look(fromCaret = false))
  query.addEventFilter(
    KeyEvent.KEY_PRESSED,
    event =>
      event.getCode match
        case KeyCode.ENTER if mode == Mode.Line =>
          event.consume()
          goToLine()
        case KeyCode.ENTER =>
          event.consume()
          next(forward = !event.isShiftDown)
        case KeyCode.ESCAPE =>
          event.consume()
          hide()
        case _ =>
  )
  replacement.addEventFilter(
    KeyEvent.KEY_PRESSED,
    event =>
      event.getCode match
        case KeyCode.ENTER =>
          event.consume()
          replaceCurrent()
        case KeyCode.ESCAPE =>
          event.consume()
          hide()
        case _ =>
  )

  def showing: Boolean = pane.isVisible
  def lineMode: Boolean = mode == Mode.Line
  def options: FindOptions = FindOptions(matchCase.isSelected, wholeWord.isSelected, regex.isSelected)
  def found: Vector[(Int, Int)] = places

  /** Opens the bar. `text` is what to look for, when the person chose one. */
  def open(next: Mode, text: String = ""): Unit =
    val fromLine = mode == Mode.Line
    mode = next
    val searching = mode != Mode.Line
    Seq(count, matchCase, wholeWord, regex, previous, following).foreach(node =>
      node.setVisible(searching)
      node.setManaged(searching)
    )
    replaceRow.setVisible(mode == Mode.Replace)
    pane.setVisible(true)
    if mode == Mode.Line then
      query.setText("")
      query.setPromptText(s"Line number, 1–${area.getParagraphs.size}")
      ide.marked(Vector.empty)
    else
      query.setPromptText("Find")
      // A line number is not a search: it leaves the field for the search (Codex on aivrelon-137).
      if text.nonEmpty || fromLine then query.setText(text)
      look(fromCaret = true)
    query.requestFocus()
    query.selectAll()

  def hide(): Unit =
    pane.setVisible(false)
    places = Vector.empty
    ide.marked(Vector.empty)
    area.requestFocus()

  /** The next or the previous place, around the end of the text. */
  def next(forward: Boolean): Unit =
    if places.isEmpty then say()
    else
      val selection = area.getSelection
      val chosen =
        if forward then places.find(_._1 >= selection.getEnd).orElse(places.headOption)
        else places.reverseIterator.find(_._2 <= selection.getStart).orElse(places.lastOption)
      chosen.foreach(select(_))

  def replaceCurrent(): Unit =
    val selection = area.getSelection
    places.find(at => at._1 == selection.getStart && at._2 == selection.getEnd) match
      case None     => next(forward = true)
      case Some(at) =>
        val text = area.getText
        area.replaceText(at._1, at._2, TextTools.replacement(text, at, query.getText, replacement.getText, options))
        ide.status("Replaced 1 place")
        next(forward = true)

  def replaceAll(): Unit =
    val (after, changed) = TextTools.replaceAll(area.getText, query.getText, replacement.getText, options)
    if changed > 0 then ide.replaceAll(after)
    ide.status(if changed == 0 then "Nothing to replace"
    else s"Replaced $changed place${if changed == 1 then "" else "s"}")
    look(fromCaret = false)

  private def goToLine(): Unit = query.getText.trim.toIntOption match
    case None       => ide.status("Write the number of a line")
    case Some(line) =>
      hide()
      ide.goToLine(line)

  /** Looks again for the query; `fromCaret`: the first place at the caret or after it is chosen, as one types. */
  private def look(fromCaret: Boolean): Unit =
    TextTools.matches(area.getText, query.getText, options) match
      case Left(words) =>
        places = Vector.empty
        wrong = Option.when(query.getText.nonEmpty)(words)
      case Right(all) =>
        places = all
        wrong = None
    ide.marked(places)
    if fromCaret && places.nonEmpty then
      val from = area.getSelection.getStart
      select(places.find(_._1 >= from).getOrElse(places.head), focus = false)
    else say()

  private def select(at: (Int, Int), focus: Boolean = true): Unit =
    area.selectRange(at._1, at._2)
    area.requestFollowCaret()
    say()
    if focus then ide.status(s"Found ${places.indexOf(at) + 1} of ${places.size}")

  private def say(): Unit =
    val selection = area.getSelection
    val index = places.indexWhere(at => at._1 == selection.getStart && at._2 == selection.getEnd)
    count.setText(wrong.getOrElse(
      if query.getText.isEmpty then ""
      else if places.isEmpty then "No results"
      else if index < 0 then s"${places.size} found"
      else s"${index + 1} of ${places.size}"
    ))
    Seq(replaceOne, replaceEvery).foreach(_.setDisable(places.isEmpty))

  private def toggle(text: String, words: String): ToggleButton =
    val button = ToggleButton(text)
    button.getStyleClass.add("find-toggle")
    button.setTooltip(Tooltip(words))
    button.setAccessibleText(words)
    button.setFocusTraversable(false)
    button

object FindBar:
  trait Ide:
    /** The places found, to be marked in the code. */
    def marked(places: Vector[(Int, Int)]): Unit
    def status(words: String): Unit

    /** The whole text after Replace all, so that one Undo takes it back. */
    def replaceAll(text: String): Unit
    def goToLine(line: Int): Unit
