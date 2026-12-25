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
  list.setCellFactory(_ => new ListCell[Completion]:
    override protected def updateItem(item: Completion, empty: Boolean): Unit =
      super.updateItem(item, empty)
      setText(null)
      setGraphic(if empty || item == null then null else
        val name = Label(item.label)
        name.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE)
        val detail = Label(item.detail)
        detail.getStyleClass.addAll("muted", "small")
        val gap = javafx.scene.layout.Region()
        HBox.setHgrow(gap, Priority.ALWAYS)
        val row = HBox(10, name, gap, detail)
        row.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
        row.setMaxWidth(420)
        row))
  list.setOnMouseClicked(_ => take())
  popup.getContent.add(list)
  popup.setAutoHide(true)
  def showing: Boolean = popup.isShowing
  def hide(): Unit = popup.hide()
  private def prefix: String = if area.getCaretPosition < start then "" else area.getText(start, area.getCaretPosition)
  /** `from` is where the word starts. The words come in the order they should be seen. */
  def show(words: Vector[Completion], from: Int): Unit =
    all = words
    start = from
    fill()
    if !list.getItems.isEmpty then
      dress(list)
      val at = area.getCaretBounds
      if at.isPresent then popup.show(area, at.get.getMinX - 8, at.get.getMaxY + 5)
      else
        val bounds = area.localToScreen(area.getBoundsInLocal)
        popup.show(area, bounds.getMinX + 90, bounds.getMinY + 100)
  private def fill(): Unit =
    val typed = prefix.toLowerCase
    val fitting = CompletionList.order(all, typed)
    if fitting.isEmpty || fitting.size == 1 && fitting.head.insert == prefix then hide()
    else
      list.getItems.setAll(FXCollections.observableArrayList(fitting.take(200)*))
      list.setPrefHeight(27 * fitting.size.min(9) + 12)
      list.getSelectionModel.select(0)
      list.scrollTo(0)
  private def take(): Unit = Option(list.getSelectionModel.getSelectedItem).foreach { item =>
    hide()
    changing = true
    try chosen(item, start) finally changing = false
  }
  area.addEventFilter(KeyEvent.KEY_PRESSED, event => if showing then
    val size = list.getItems.size
    val now = list.getSelectionModel.getSelectedIndex
    def go(to: Int): Unit =
      list.getSelectionModel.select(Math.floorMod(to, size))
      list.scrollTo((list.getSelectionModel.getSelectedIndex - 4).max(0))
    event.getCode match
      case KeyCode.DOWN => { go(now + 1); event.consume() }
      case KeyCode.UP => { go(now - 1); event.consume() }
      case KeyCode.PAGE_DOWN => { go((now + 8).min(size - 1)); event.consume() }
      case KeyCode.PAGE_UP => { go((now - 8).max(0)); event.consume() }
      case KeyCode.ENTER | KeyCode.TAB if !event.isShortcutDown && !event.isAltDown => { take(); event.consume() }
      case KeyCode.ESCAPE => { refused = start; hide(); event.consume() }
      case _ => ())
  area.plainTextChanges().subscribe(change => if showing && !changing then
    // The cursor moves after the change, so the look at the word waits for it.
    javafx.application.Platform.runLater(() => if showing then
      if area.getCaretPosition < start || !prefix.forall(char => char.isLetterOrDigit || char == '_' || char == '$') then hide() else fill()))

object CompletionList:
  /** How well a name fits what was typed, the lower the better: its beginning, the first letters of its parts
    * ("CV" for ContentView), or a piece from the middle. None when it does not fit.
    */
  def rank(name: String, typed: String): Option[Int] =
    if typed.isEmpty then Some(1)
    else if name == typed then Some(0)
    else if name.startsWith(typed) then Some(1)
    else if name.regionMatches(true, 0, typed, 0, typed.length) then Some(2)
    else if typed.length < 2 then None
    else if humps(name, typed, 0, 0) then Some(3)
    else Option.when(name.toLowerCase.contains(typed.toLowerCase))(4)
  private def humps(name: String, typed: String, at: Int, done: Int): Boolean =
    done == typed.length || {
      def starts(i: Int) = i == 0 || name(i).isUpper && !name(i - 1).isUpper || name(i - 1) == '_' || name(i - 1) == ' '
      // Either the next letter of this part, or the first letter of a later one. The first letter typed begins the name.
      (at until name.length).exists(i => name(i).toLower == typed(done).toLower && (if done == 0 then i == 0 else i == at || starts(i)) && humps(name, typed, i + 1, done + 1))
    }
  /** The list for what is typed. Names with the same fit keep the order they came in. */
  def order(words: Vector[Completion], typed: String): Vector[Completion] =
    if typed.isEmpty then words
    else words.flatMap(word => rank(word.label, typed).map(word -> _)).sortBy((_, fit) => fit match
      case 2 => 1
      case other => other
    ).map(_._1)
