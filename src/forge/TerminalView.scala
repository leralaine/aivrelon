package forge

import javafx.application.Platform
import javafx.geometry.{Orientation, VPos}
import javafx.scene.canvas.{Canvas, GraphicsContext}
import javafx.scene.control.{Label, ScrollBar}
import javafx.scene.input.{Clipboard, ClipboardContent, KeyCode, KeyEvent, MouseButton, MouseEvent, ScrollEvent}
import javafx.scene.layout.Region
import javafx.scene.paint.Color
import javafx.scene.text.{Font, FontPosture, FontWeight, Text}
import java.nio.file.{Files, Path}

/** The window of the terminal: draws the screen, takes the keys and runs a shell in the folder of the project. */
final class TerminalView(folder: () => Path) extends Region:
  private val canvas = Canvas()
  private val bar = ScrollBar()

  /** Its colour is the colour of the text of the theme. */
  private val sample = Label()
  private val family = if PlatformTools.mac then "Menlo" else if PlatformTools.windows then "Consolas" else "Monospaced"
  private var size = 12.0
  private var font = Font.font(family, size)
  private var cellWidth = 7.0
  private var cellHeight = 15.0
  private var screen = TerminalScreen(24, 80, say)
  private var shell = Option.empty[Shell]
  private var startedIn = Option.empty[Path]
  @volatile private var number = 0

  /** How many lines the view is scrolled back. */
  private var up = 0

  /** Lines and columns of the selected text, counted from the first line of the past. */
  private var mark = Option.empty[((Int, Int), (Int, Int))]
  private var pending = false
  private val incoming =
    java.util.concurrent.ConcurrentLinkedQueue[(Int, Array[Byte], Int, java.util.concurrent.Semaphore)]()

  getStyleClass.add("terminal-view")
  sample.getStyleClass.add("terminal-sample")
  sample.setManaged(false)
  sample.setVisible(false)
  bar.setOrientation(Orientation.VERTICAL)
  getChildren.addAll(sample, canvas, bar)
  setFocusTraversable(true)
  setMinSize(0, 0)
  measure()

  private def measure(): Unit =
    font = Font.font(family, size)
    val probe = Text("MMMMMMMMMM")
    probe.setFont(font)
    cellWidth = probe.getLayoutBounds.getWidth / 10
    cellHeight = math.ceil(probe.getLayoutBounds.getHeight * 1.05)

  private def say(text: String): Unit = shell.foreach(_.send(text))

  /** Starts the shell when the tab is first seen, and again for another project. */
  def open(): Unit =
    val here = folder()
    if !startedIn.contains(here) then restart()
    requestFocus()

  /** Another project was opened: the shell moves to its folder. */
  def follow(): Unit = if startedIn.exists(_ != folder()) then restart()

  def restart(): Unit =
    close()
    val here = folder()
    startedIn = Some(here)
    screen = TerminalScreen(screen.rows, screen.columns, say)
    up = 0
    mark = None
    number += 1
    val mine = number
    Shell.helper match
      case None =>
        screen.write("The terminal needs the program aivrelon-pty, which is built for macOS and Linux only.\r\n")
      case Some(program) =>
        val room = java.util.concurrent.Semaphore(TerminalView.waiting)
        def arrive(bytes: Array[Byte], length: Int): Unit =
          // The reader waits here while the window is behind, and the program waits for the reader.
          while mine == number && !room.tryAcquire(bytes.length, 100, java.util.concurrent.TimeUnit.MILLISECONDS) do ()
          incoming.add((mine, bytes, length, room))
          // A program that writes fast is drawn once for many pieces.
          synchronized {
            if !pending then
              pending = true
              Platform.runLater(() => take())
          }
        try
          shell = Some(Shell.start(
            Vector(Shell.usual, "-l"),
            if Files.isDirectory(here) then here else Path.of(System.getProperty("user.home")),
            screen.rows,
            screen.columns,
            arrive,
            status =>
              Platform.runLater(() =>
                if mine == number then
                  take()
                  shell = None
                  screen.write(s"\r\n[The shell ended with $status. Press Return to start a new one.]\r\n")
                  draw()
              ),
            program
          ))
        catch case error: Exception => screen.write("Cannot start the shell: " + error.getMessage + "\r\n")
    draw()

  private def take(): Unit =
    synchronized { pending = false }
    var piece = incoming.poll()
    var budget = 1 << 20
    while piece != null do
      val (from, bytes, length, room) = piece
      room.release(bytes.length)
      if from == number then
        val before = screen.scrollback
        screen.write(bytes, length)
        // Who reads the past is not thrown to the end.
        if up > 0 then up = (up + screen.scrollback - before).min(screen.scrollback)
      budget -= length
      piece = if budget > 0 then incoming.poll() else null
    if !incoming.isEmpty then
      synchronized { pending = true }
      Platform.runLater(() => take())
    draw()

  def close(): Unit =
    number += 1
    shell.foreach(_.close())
    shell = None
    incoming.clear()

  def text: String = screen.allText
  def focusedHere: Boolean = isFocused

  def resizeText(points: Double): Unit =
    size = points.max(9).min(28)
    measure()
    requestLayout()

  override protected def layoutChildren(): Unit =
    val bars = 12.0
    val (w, h) = (getWidth, getHeight)
    canvas.setWidth((w - bars).max(0))
    canvas.setHeight(h.max(0))
    bar.resizeRelocate(w - bars, 0, bars, h)
    val columns = ((w - bars - 12) / cellWidth).toInt
    val rows = ((h - 8) / cellHeight).toInt
    // A hidden or folded panel keeps the size it had.
    if columns >= 10 && rows >= 2 && (columns != screen.columns || rows != screen.rows) then
      screen.resize(rows, columns)
      shell.foreach(_.resize(rows, columns))
      up = up.min(screen.scrollback)
    draw()
    // The tab is the first one seen: the shell starts when it has its size.
    if startedIn.isEmpty && columns >= 10 && rows >= 2 then Platform.runLater(() => if startedIn.isEmpty then restart())

  private var front = Color.web("#d8d8e8")
  private def dark = front.getBrightness > 0.5
  private def palette(index: Int): Color =
    if index < 16 then Color.web((if dark then TerminalView.onDark else TerminalView.onLight) (index))
    else if index < 232 then
      val at = index - 16
      def part(value: Int) = if value == 0 then 0 else 55 + value * 40
      Color.rgb(part(at / 36), part(at / 6 % 6), part(at % 6))
    else
      val level = 8 + (index - 232) * 10
      Color.rgb(level, level, level)
  private def color(value: Int, usual: Color): Color =
    if value < 0 then usual
    else if value < 256 then palette(value) else Color.rgb((value >> 16) & 255, (value >> 8) & 255, value & 255)

  private var drawingBar = false
  private def draw(): Unit =
    sample.applyCss()
    sample.getTextFill match
      case color: Color => front = color
      case _            => ()
    val g = canvas.getGraphicsContext2D
    g.clearRect(0, 0, canvas.getWidth, canvas.getHeight)
    g.setTextBaseline(VPos.CENTER)
    val past = screen.scrollback
    // The ends of the selection are put in order once for the whole picture.
    val span = mark.map((one, two) => if Ordering[(Int, Int)].lteq(one, two) then (one, two) else (two, one))
    for row <- 0 until screen.rows do
      val cells = screen.line(row, up)
      paint(g, row, cells, TerminalView.marked(span, past - up + row, cells.length))
    val (cursorRow, cursorColumn) = screen.cursor
    val seen = cursorRow + up
    if screen.cursorVisible && shell.nonEmpty && seen < screen.rows then
      val (x, y) = (6 + cursorColumn * cellWidth, 4 + seen * cellHeight)
      g.setFill(front)
      g.setStroke(front)
      if isFocused then
        g.setGlobalAlpha(0.55)
        g.fillRect(x, y, cellWidth, cellHeight)
        g.setGlobalAlpha(1)
      else g.strokeRect(x + 0.5, y + 0.5, cellWidth - 1, cellHeight - 1)
    drawingBar = true
    bar.setMax(past)
    bar.setVisibleAmount(if past == 0 then 0 else past.toDouble * screen.rows / (past + screen.rows))
    bar.setValue(past - up)
    bar.setVisible(past > 0)
    drawingBar = false

  private def paint(g: GraphicsContext, row: Int, cells: Array[TerminalCell], selected: Range): Unit =
    val y = 4 + row * cellHeight
    cells.indices.foreach { column =>
      val cell = cells(column)
      val style = cell.style
      var ink = color(if style.bold && style.front >= 0 && style.front < 8 then style.front + 8 else style.front, front)
      var paper = Option.when(style.back >= 0)(color(style.back, front))
      if style.inverse then
        val was = ink
        ink = paper.getOrElse(if dark then Color.web("#1d1b2e") else Color.WHITE)
        paper = Some(was)
      val x = 6 + column * cellWidth
      paper.foreach { fill =>
        g.setFill(fill)
        g.fillRect(x, y, cellWidth + 0.5, cellHeight)
      }
      if selected.contains(column) then
        g.setFill(Color.web("#7c6fe0", 0.45))
        g.fillRect(x, y, cellWidth + 0.5, cellHeight)
      if cell.text.nonEmpty && cell.text != " " then
        g.setFill(if style.dim then ink.deriveColor(0, 1, 1, 0.6) else ink)
        g.setFont(if style.bold then Font.font(family, FontWeight.BOLD, FontPosture.REGULAR, size) else font)
        g.fillText(cell.text, x, y + cellHeight / 2)
      if style.underline then
        g.setFill(ink)
        g.fillRect(x, y + cellHeight - 2, cellWidth, 1)
    }

  private def scroll(lines: Int): Unit =
    up = (up + lines).max(0).min(screen.scrollback)
    draw()

  bar.valueProperty().addListener((_, _, value) =>
    if !drawingBar then
      up = (screen.scrollback - value.intValue).max(0)
      draw()
  )
  focusedProperty().addListener((_, _, _) => draw())

  private var wheel = 0.0
  addEventHandler(
    ScrollEvent.SCROLL,
    (event: ScrollEvent) =>
      wheel += event.getDeltaY / cellHeight
      val lines = wheel.toInt
      wheel -= lines
      if lines != 0 then
        // A full screen program such as `less` scrolls by itself.
        if screen.alternate then say(arrow(if lines > 0 then 'A' else 'B') * math.abs(lines))
        else scroll(lines)
      event.consume()
  )

  private def place(event: MouseEvent): (Int, Int) =
    val row = ((event.getY - 4) / cellHeight).toInt.max(0).min(screen.rows - 1)
    val column = math.round((event.getX - 6) / cellWidth).toInt.max(0).min(screen.columns)
    (screen.scrollback - up + row, column)
  private var pressed = (0, 0)
  setOnMousePressed(event =>
    requestFocus()
    if event.getButton == MouseButton.PRIMARY then
      pressed = place(event)
      mark = None
      if event.getClickCount == 2 then word(pressed)
      draw()
    event.consume()
  )
  setOnMouseDragged(event =>
    mark = Some(pressed -> place(event))
    draw()
    event.consume()
  )

  private def lineAt(line: Int): Array[TerminalCell] =
    val past = screen.scrollback
    if line < past then screen.line(0, past - line) else screen.line(line - past)
  private def word(at: (Int, Int)): Unit =
    val cells = lineAt(at._1)
    def part(column: Int) = column >= 0 && column < cells.length &&
      !" \"'()[]{}<>|;".contains(cells(column).text + "\u0000")
    var from = at._2.min(cells.length - 1)
    var until = from
    while part(from - 1) do from -= 1
    while part(until) do until += 1
    mark = Some((at._1, from) -> (at._1, until))

  def selection: String = mark.fold("") { (one, two) =>
    val Vector(from, to) = Vector(one, two).sorted: @unchecked
    (from._1 to to._1).map { line =>
      val cells = lineAt(line)
      cells.slice(
        if line == from._1 then from._2 else 0,
        if line == to._1 then to._2 else cells.length
      ).map(_.text).mkString.replaceAll(" +$", "")
    }.mkString("\n")
  }

  def copy(): Unit =
    val text = selection
    if text.nonEmpty then
      val content = ClipboardContent()
      content.putString(text)
      Clipboard.getSystemClipboard.setContent(content)

  def paste(): Unit = Option(Clipboard.getSystemClipboard.getString).foreach(typed)

  /** Text that comes at once, such as a paste. */
  def typed(text: String): Unit =
    val lines = text.replace("\r\n", "\r").replace('\n', '\r')
    // Between these marks the shell does not run the lines one by one before the person presses Return.
    say(if screen.bracketedPaste then "\u001b[200~" + lines.replace("\u001b", "") + "\u001b[201~" else lines)
    up = 0

  def selectAll(): Unit =
    mark = Some((0, 0) -> (screen.scrollback + screen.rows - 1, screen.columns))
    draw()

  private def arrow(letter: Char): String = (if screen.applicationKeys then "\u001bO" else "\u001b[") + letter

  addEventHandler(
    KeyEvent.KEY_PRESSED,
    (event: KeyEvent) =>
      val code = event.getCode
      val command = if PlatformTools.mac then event.isMetaDown else event.isControlDown && event.isShiftDown
      if command then
        code match
          case KeyCode.C          => copy(); event.consume()
          case KeyCode.V          => paste(); event.consume()
          case KeyCode.K          => say("\u000c"); event.consume()
          case KeyCode.LEFT       => say("\u0001"); event.consume()
          case KeyCode.RIGHT      => say("\u0005"); event.consume()
          case KeyCode.BACK_SPACE => say("\u0015"); event.consume()
          case _                  => () // Keys of the menu stay with the menu.
      else
        val modifier = 1 + (if event.isShiftDown then 1 else 0) + (if event.isAltDown then 2 else 0) +
          (if event.isControlDown then 4 else 0)
        def moved(letter: Char) = if modifier == 1 then arrow(letter) else s"\u001b[1;$modifier$letter"
        def keyed(number: Int) = if modifier == 1 then s"\u001b[$number~" else s"\u001b[$number;$modifier~"
        val words = code match
          case KeyCode.ENTER => if shell.isEmpty then { restart(); "" }
            else "\r"
          case KeyCode.BACK_SPACE => if event.isAltDown then "\u001b\u007f" else "\u007f"
          case KeyCode.TAB        => if event.isShiftDown then "\u001b[Z" else "\t"
          case KeyCode.ESCAPE     => "\u001b"
          case KeyCode.UP         => moved('A')
          case KeyCode.DOWN       => moved('B')
          // Option with an arrow goes by words, as in Terminal of macOS.
          case KeyCode.RIGHT   => if event.isAltDown then "\u001bf" else moved('C')
          case KeyCode.LEFT    => if event.isAltDown then "\u001bb" else moved('D')
          case KeyCode.HOME    => moved('H')
          case KeyCode.END     => moved('F')
          case KeyCode.INSERT  => keyed(2)
          case KeyCode.DELETE  => keyed(3)
          case KeyCode.PAGE_UP => if event.isShiftDown then { scroll(screen.rows - 1); "" }
            else keyed(5)
          case KeyCode.PAGE_DOWN => if event.isShiftDown then { scroll(1 - screen.rows); "" }
            else keyed(6)
          case KeyCode.F1                           => "\u001bOP"
          case KeyCode.F2                           => "\u001bOQ"
          case KeyCode.F3                           => "\u001bOR"
          case KeyCode.F4                           => "\u001bOS"
          case KeyCode.F5                           => keyed(15)
          case KeyCode.F6                           => keyed(17)
          case KeyCode.F7                           => keyed(18)
          case KeyCode.F8                           => keyed(19)
          case KeyCode.F9                           => keyed(20)
          case KeyCode.F10                          => keyed(21)
          case KeyCode.SPACE if event.isControlDown => "\u0000"
          // The letter of the key, not of the layout: Ctrl+C works with a Russian keyboard.
          case letter if event.isControlDown && !event.isAltDown && letter.isLetterKey =>
            (letter.getCode - 'A' + 1).toChar.toString
          case KeyCode.BACK_SLASH if event.isControlDown    => "\u001c"
          case KeyCode.CLOSE_BRACKET if event.isControlDown => "\u001d"
          case KeyCode.OPEN_BRACKET if event.isControlDown  => "\u001b"
          case _                                            => null
        if words != null then
          if words.nonEmpty then
            up = 0
            mark = None
            say(words)
            draw()
          event.consume()
  )

  addEventHandler(
    KeyEvent.KEY_TYPED,
    (event: KeyEvent) =>
      val text = event.getCharacter
      val command = if PlatformTools.mac then event.isMetaDown else event.isControlDown && !event.isAltDown
      // Keys that are not letters were sent when they were pressed.
      if !command && text.nonEmpty && text.charAt(0) >= 32 && text.charAt(0) != 127 then
        up = 0
        mark = None
        say(text)
        draw()
      event.consume()
  )

object TerminalView:
  /** How many bytes of a program may wait to be drawn. */
  private val waiting = 1 << 23

  /** The selected columns of one line. `span` goes from a (line, column) to a later one, which is not included. */
  def marked(span: Option[((Int, Int), (Int, Int))], line: Int, width: Int): Range =
    span match
      case Some((from, to)) if line >= from._1 && line <= to._1 =>
        (if line == from._1 then from._2 else 0) until (if line == to._1 then to._2 else width)
      case _ => 0 until 0
  private val onDark = Vector(
    "#4a4a5e",
    "#ff7b85",
    "#8fd694",
    "#e8c87a",
    "#82a8ff",
    "#d49aee",
    "#73d2de",
    "#d8d8e8",
    "#7a7a90",
    "#ff9aa2",
    "#a9e8ad",
    "#f5dc9a",
    "#a4c0ff",
    "#e5b8f8",
    "#98e4ee",
    "#ffffff"
  )
  private val onLight = Vector(
    "#24242e",
    "#c0313f",
    "#237a35",
    "#8a6400",
    "#2357c6",
    "#8b37ad",
    "#0d7480",
    "#6b6b7a",
    "#55556a",
    "#d9404f",
    "#2c9142",
    "#a57800",
    "#3a70e0",
    "#a54cc9",
    "#12909e",
    "#8a8a98"
  )
