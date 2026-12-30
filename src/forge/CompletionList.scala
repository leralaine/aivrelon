package forge

import javafx.collections.FXCollections
import javafx.scene.control.{ListCell, ListView, Label}
import javafx.scene.input.{KeyCode, KeyEvent}
import javafx.scene.layout.{HBox, Priority}
import javafx.stage.Popup

/** The list of words under the cursor. The cursor stays in the code: typing goes on and makes the list shorter. */
final class CompletionList(area: EditorArea, dress: javafx.scene.Parent => Unit, chosen: (Completion, Int) => Unit):
  private val list = ListView[Completion]()
  private val popup = Popup()
  private var all = Vector.empty[Completion]

  /** Where the word starts that is being completed. */
  private var start = 0
  private var changing = false

  /** The word whose list was closed with Esc. It does not come back by itself. */
  var refused = -1
  list.setFocusTraversable(false)
  list.getStyleClass.add("completion-popup")
  list.setPrefWidth(460)
  list.setFixedCellSize(27)
  list.setCellFactory(_ =>
    new ListCell[Completion]:
      override protected def updateItem(item: Completion, empty: Boolean): Unit =
        super.updateItem(item, empty)
        setText(null)
        setGraphic(if empty || item == null then null
        else
          val name = Label(item.label)
          name.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE)
          val detail = Label(item.detail)
          detail.getStyleClass.addAll("muted", "small")
          val gap = javafx.scene.layout.Region()
          HBox.setHgrow(gap, Priority.ALWAYS)
          val row = HBox(10, name, gap, detail)
          row.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
          row.setMaxWidth(420)
          row)
  )
  list.setOnMouseClicked(_ => take())
  popup.getContent.add(list)
  popup.setAutoHide(true)
  def showing: Boolean = popup.isShowing
  def hide(): Unit = popup.hide()
  private def prefix: String = if area.getCaretPosition < start then "" else area.getText(start, area.getCaretPosition)
  private def wordChar(char: Char): Boolean = char.isLetterOrDigit || char == '_' || char == '$'
  private var part: Char => Boolean = wordChar

  /** `from` is where the word starts. The words come in the order they should be seen. `of` says what a word is made
    * of.
    */
  def show(words: Vector[Completion], from: Int, of: Char => Boolean = wordChar): Unit =
    part = of
    all = words
    start = from
    // Dressed before the rows come: a row takes its colours when it is made, from the theme of the list.
    dress(list)
    fill()
    if !list.getItems.isEmpty then
      val bounds = Option(area.localToScreen(area.getBoundsInLocal))
      val at = area.getCaretBounds
      // Inside the editor: a list over its right edge covered the assistant panel (aivrelon-137).
      bounds.foreach(editor => list.setPrefWidth(460.0.min(editor.getWidth - 16).max(220)))
      val (x, y) = bounds.fold(
        if at.isPresent then (at.get.getMinX - 8, at.get.getMaxY + 5) else (90.0, 100.0)
      ) { editor =>
        if at.isPresent then
          CompletionList.place(at.get, list.getPrefWidth, list.getPrefHeight, editor)
        else (editor.getMinX + 90, editor.getMinY + 100)
      }
      popup.show(area, x, y)
  private def fill(): Unit =
    val typed = prefix.toLowerCase
    val fitting = CompletionList.order(all, typed)
    if fitting.isEmpty || fitting.size == 1 && fitting.head.insert == prefix then hide()
    else
      list.getItems.setAll(FXCollections.observableArrayList(fitting.take(200)*))
      list.setPrefHeight(27 * fitting.size.min(9) + 12)
      // A guess from three letters is not chosen beforehand, so that Enter stays a new line. Tab or the arrows take it.
      if typed.length < 4 && typed.nonEmpty &&
        CompletionEngine.rank(fitting.head.label, typed).contains(CompletionEngine.guess)
      then list.getSelectionModel.clearSelection()
      else list.getSelectionModel.select(0)
      list.scrollTo(0)
  private def take(): Unit = Option(list.getSelectionModel.getSelectedItem).foreach { item =>
    hide()
    changing = true
    try chosen(item, start)
    finally changing = false
  }
  area.addEventFilter(
    KeyEvent.KEY_PRESSED,
    event =>
      if showing then
        val size = list.getItems.size
        val now = list.getSelectionModel.getSelectedIndex
        def go(to: Int): Unit =
          list.getSelectionModel.select(Math.floorMod(to, size))
          list.scrollTo((list.getSelectionModel.getSelectedIndex - 4).max(0))
        event.getCode match
          case KeyCode.DOWN             => { go(now + 1); event.consume() }
          case KeyCode.UP               => { go(now - 1); event.consume() }
          case KeyCode.PAGE_DOWN        => { go((now + 8).min(size - 1)); event.consume() }
          case KeyCode.PAGE_UP          => { go((now - 8).max(0)); event.consume() }
          case KeyCode.ENTER if now < 0 => hide()
          case KeyCode.ENTER | KeyCode.TAB if !event.isShortcutDown && !event.isAltDown =>
            if now < 0 then list.getSelectionModel.select(0)
            take()
            event.consume()
          case KeyCode.ESCAPE => { refused = start; hide(); event.consume() }
          case _              => ()
  )
  private def left: Boolean = area.getCaretPosition < start || !prefix.forall(part)
  area.plainTextChanges().subscribe(change =>
    if showing && !changing then
      // A change before the word means other text stands there now, for instance of another file.
      if change.getPosition < start then hide()
      // The cursor moves after the change, so the look at the word waits for it.
      else
        javafx.application.Platform.runLater(() =>
          if showing then
            if left then hide() else fill()
        )
  )
  // A list left open would later replace everything from its word to wherever the cursor went.
  area.caretPositionProperty.addListener((_, _, _) =>
    if showing && !changing then
      javafx.application.Platform.runLater(() => if showing && left then hide())
  )

object CompletionList:
  /** Where the list stands on the screen: under the caret, moved left so that it ends inside the editor, and above the
    * caret when there is no room under it.
    */
  def place(
    caret: javafx.geometry.Bounds,
    width: Double,
    height: Double,
    editor: javafx.geometry.Bounds
  ): (Double, Double) =
    val x = (caret.getMinX - 8).min(editor.getMaxX - width).max(editor.getMinX)
    val below = caret.getMaxY + 5
    val above = caret.getMinY - 5 - height
    val y = if below + height <= editor.getMaxY || above < editor.getMinY then below else above
    (x, y)

  /** The list for what is typed. Names with the same fit keep the order they came in. */
  def order(words: Vector[Completion], typed: String): Vector[Completion] =
    if typed.isEmpty then words
    else
      val all = words.flatMap(word => CompletionEngine.rank(word.label, typed).map(word -> _))
      // Guesses at a typo are shown only when nothing fits as it was typed.
      val sure = all.filter(_._2 < CompletionEngine.guess)
      (if sure.isEmpty then all else sure).sortBy((word, fit) =>
        fit match
          case 2 => (1, 0)
          // Among guesses, a name with the same letters and length is the likelier one.
          case CompletionEngine.guess =>
            val name = word.label.toLowerCase
            (fit, typed.toLowerCase.diff(name.take(typed.length + 1)).length * 100 + (name.length - typed.length).abs)
          case other => (other, 0)
      ).map(_._1)
