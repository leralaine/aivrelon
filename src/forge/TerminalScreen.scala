package forge

import java.nio.{ByteBuffer, CharBuffer}
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import scala.collection.mutable

/** How one place of the screen looks. A colour is -1 for the usual one, 0–255 for one of the palette, or
  * `0x1000000 + rgb`.
  */
case class TerminalStyle(
  front: Int = -1,
  back: Int = -1,
  bold: Boolean = false,
  underline: Boolean = false,
  inverse: Boolean = false,
  dim: Boolean = false
)

/** `text` is one character as it is seen; empty in the right half of a wide one. */
case class TerminalCell(text: String, style: TerminalStyle)

/** The screen of a terminal as xterm keeps it: it reads what a program writes and says what is to be seen. `answer`
  * sends back what a program asks the terminal about.
  */
final class TerminalScreen(
  private var height: Int,
  private var width: Int,
  answer: String => Unit = _ => (),
  history: Int = 5000
):
  private val plain = TerminalStyle()
  private def blank(style: TerminalStyle = plain) = TerminalCell(" ", TerminalStyle(back = style.back))
  private def emptyLine(style: TerminalStyle = plain) = Array.fill(width)(blank(style))
  private var lines = Array.fill(height)(emptyLine())
  private val past = mutable.ArrayDeque.empty[Array[TerminalCell]]
  private var other = Option.empty[(Array[Array[TerminalCell]], Int, Int)]
  private var row = 0
  private var column = 0

  /** The last column was written: the next character goes to the next line. */
  private var wrapping = false
  private var style = plain
  private var top = 0
  private var bottom = height - 1
  private var saved = (0, 0, plain)
  private var autowrap = true
  private var drawing = false
  private var last = ""

  var cursorVisible = true
  var applicationKeys = false
  var bracketedPaste = false
  var title = ""

  def rows: Int = height
  def columns: Int = width
  def cursor: (Int, Int) = (row, column)
  def alternate: Boolean = other.nonEmpty
  def scrollback: Int = past.size

  /** A line of what is seen after scrolling `up` lines back. */
  def line(index: Int, up: Int = 0): Array[TerminalCell] =
    val at = past.size - up.max(0).min(past.size) + index
    if at < past.size then past(at) else lines(at - past.size)
  def text(index: Int, up: Int = 0): String = line(index, up).map(_.text).mkString.replaceAll(" +$", "")

  /** Everything that was written, as words. */
  def allText: String = (past.iterator ++ lines.iterator).map(_.map(_.text).mkString.replaceAll(
    " +$",
    ""
  )).mkString("\n").replaceAll("\n+$", "")

  def resize(newRows: Int, newColumns: Int): Unit =
    if (newRows != height || newColumns != width) && newRows > 0 && newColumns > 0 then
      def fit(line: Array[TerminalCell]) = if line.length >= newColumns then line.take(newColumns)
      else line ++ Array.fill(newColumns - line.length)(blank())
      var kept = lines.map(fit).toVector
      if newRows < height then
        // Empty lines below the cursor go first, then the upper ones move to the past.
        var extra = height - newRows
        while extra > 0 && kept.size - 1 > row && kept.last.forall(_.text == " ") do
          kept = kept.init
          extra -= 1
        if other.isEmpty then kept.take(extra).foreach(remember)
        kept = kept.drop(extra)
        row = (row - extra).max(0)
      width = newColumns
      height = newRows
      lines = (kept ++ Vector.fill(newRows - kept.size)(emptyLine())).toArray
      other = other.map((screen, r, c) =>
        (screen.map(fit).take(newRows).padTo(newRows, emptyLine()), r.min(newRows - 1), c.min(newColumns - 1))
      )
      row = row.min(height - 1)
      column = column.min(width - 1)
      top = 0
      bottom = height - 1
      wrapping = false

  private def remember(line: Array[TerminalCell]): Unit =
    past += line
    if past.size > history then past.removeHead()

  private def scrollUp(count: Int): Unit = for _ <- 0 until count.min(bottom - top + 1) do
    if top == 0 && other.isEmpty then remember(lines(top))
    System.arraycopy(lines, top + 1, lines, top, bottom - top)
    lines(bottom) = emptyLine(style)
  private def scrollDown(count: Int): Unit = for _ <- 0 until count.min(bottom - top + 1) do
    System.arraycopy(lines, top, lines, top + 1, bottom - top)
    lines(top) = emptyLine(style)
  private def feed(): Unit =
    wrapping = false
    if row == bottom then scrollUp(1) else if row < height - 1 then row += 1
  private def move(toRow: Int, toColumn: Int): Unit =
    row = toRow.max(0).min(height - 1)
    column = toColumn.max(0).min(width - 1)
    wrapping = false

  private def put(point: Int): Unit =
    if Character.getType(point) == Character.NON_SPACING_MARK || point == 0x200d || (point >= 0xfe00 && point <= 0xfe0f)
    then
      // A mark joins the character before it.
      val at = if wrapping then column else column - 1
      if at >= 0 then
        lines(row)(at) = lines(row)(at).copy(text = lines(row)(at).text + String(Character.toChars(point)))
    else
      val wide = TerminalScreen.wide(point)
      if wrapping && autowrap then
        column = 0
        feed()
      if wide && column == width - 1 then
        if autowrap then
          lines(row)(column) = blank(style)
          column = 0
          feed()
        else column -= 1
      last = if drawing && point >= 0x60 && point < 0x7f then TerminalScreen.lineDrawing(point - 0x60).toString
      else String(Character.toChars(point))
      lines(row)(column) = TerminalCell(last, style)
      if wide && column + 1 < width then lines(row)(column + 1) = TerminalCell("", style)
      val next = column + (if wide then 2 else 1)
      if next >= width then
        column = width - 1
        wrapping = true
      else
        column = next
        wrapping = false

  private def erase(atRow: Int, from: Int, until: Int): Unit =
    for at <- from.max(0) until until.min(width) do lines(atRow)(at) = blank(style)
  private def eraseScreen(mode: Int): Unit = mode match
    case 0 =>
      erase(row, column, width)
      for at <- row + 1 until height do lines(at) = emptyLine(style)
    case 1 =>
      erase(row, 0, column + 1)
      for at <- 0 until row do lines(at) = emptyLine(style)
    case 2 => for at <- 0 until height do lines(at) = emptyLine(style)
    case 3 => past.clear()
    case _ => ()

  private def reset(): Unit =
    lines = Array.fill(height)(emptyLine())
    past.clear()
    other = None
    move(0, 0)
    style = plain
    top = 0
    bottom = height - 1
    autowrap = true
    drawing = false
    cursorVisible = true
    applicationKeys = false
    bracketedPaste = false

  private def colors(numbers: Vector[Int]): Unit =
    var at = 0
    def extended(): Int =
      numbers.lift(at + 1) match
        case Some(5) => at += 2; numbers.lift(at).fold(-1)(_ & 255)
        case Some(2) =>
          val rgb = Vector(2, 3, 4).map(step => numbers.lift(at + step).getOrElse(0) & 255)
          at += 4
          0x1000000 + (rgb(0) << 16) + (rgb(1) << 8) + rgb(2)
        case _ => -1
    while at < numbers.size do
      numbers(at) match
        case 0                         => style = plain
        case 1                         => style = style.copy(bold = true)
        case 2                         => style = style.copy(dim = true)
        case 4                         => style = style.copy(underline = true)
        case 7                         => style = style.copy(inverse = true)
        case 22                        => style = style.copy(bold = false, dim = false)
        case 24                        => style = style.copy(underline = false)
        case 27                        => style = style.copy(inverse = false)
        case n if n >= 30 && n <= 37   => style = style.copy(front = n - 30)
        case 38                        => style = style.copy(front = extended())
        case 39                        => style = style.copy(front = -1)
        case n if n >= 40 && n <= 47   => style = style.copy(back = n - 40)
        case 48                        => style = style.copy(back = extended())
        case 49                        => style = style.copy(back = -1)
        case n if n >= 90 && n <= 97   => style = style.copy(front = n - 90 + 8)
        case n if n >= 100 && n <= 107 => style = style.copy(back = n - 100 + 8)
        case _                         => ()
      at += 1

  private def mode(number: Int, on: Boolean): Unit = number match
    case 1                => applicationKeys = on
    case 7                => autowrap = on
    case 25               => cursorVisible = on
    case 2004             => bracketedPaste = on
    case 47 | 1047 | 1049 =>
      if on && other.isEmpty then
        other = Some((lines, row, column))
        lines = Array.fill(height)(emptyLine())
        top = 0
        bottom = height - 1
      else if !on then
        other.foreach { (screen, r, c) =>
          lines = screen
          other = None
          top = 0
          bottom = height - 1
          move(r, c)
        }
    case _ => ()

  /** A sequence that begins with ESC [. */
  private def control(sequence: String, final_ : Char): Unit =
    val mark = sequence.headOption.filter("?>=<".contains(_))
    val body = sequence.drop(mark.size)
    val numbers = body.takeWhile(c => c.isDigit || c == ';' || c == ':').split("[;:]", -1).toVector.map(part =>
      part.toIntOption.getOrElse(0)
    )
    def first = numbers.headOption.getOrElse(0)
    def count = first.max(1)
    def second = numbers.lift(1).getOrElse(0).max(1)
    val intermediate = body.dropWhile(c => c.isDigit || c == ';' || c == ':')
    if intermediate.nonEmpty then ()
    else if mark.contains('?') then { if final_ == 'h' || final_ == 'l' then numbers.foreach(mode(_, final_ == 'h')) }
    else if mark.nonEmpty then { if final_ == 'c' && mark.contains('>') then answer("\u001b[>0;0;0c") }
    else
      final_ match
        case 'A'       => move((row - count).max(if row >= top then top else 0), column)
        case 'B' | 'e' => move((row + count).min(if row <= bottom then bottom else height - 1), column)
        case 'C' | 'a' => move(row, column + count)
        case 'D'       => move(row, column - count)
        case 'E'       => move(row + count, 0)
        case 'F'       => move(row - count, 0)
        case 'G' | '`' => move(row, count - 1)
        case 'd'       => move(count - 1, column)
        case 'H' | 'f' => move(count - 1, second - 1)
        case 'J'       => eraseScreen(first); wrapping = false
        case 'K'       =>
          first match
            case 0 => erase(row, column, width)
            case 1 => erase(row, 0, column + 1)
            case 2 => erase(row, 0, width)
            case _ => ()
          wrapping = false
        case 'L' | 'M' if row >= top && row <= bottom =>
          val kept = top
          top = row
          // Lines removed here never belong to the past.
          if final_ == 'L' then scrollDown(count)
          else
            for _ <- 0 until count.min(bottom - row + 1) do
              System.arraycopy(lines, row + 1, lines, row, bottom - row)
              lines(bottom) = emptyLine(style)
          top = kept
          column = 0
        case '@' =>
          val some = count.min(width - column)
          lines(row) = lines(row).take(column) ++ Array.fill(some)(blank(style)) ++
            lines(row).slice(column, width - some)
        case 'P' =>
          val some = count.min(width - column)
          lines(row) = lines(row).take(column) ++ lines(row).drop(column + some) ++ Array.fill(some)(blank(style))
        case 'X' => erase(row, column, column + count)
        case 'S' => scrollUp(count)
        case 'T' => scrollDown(count)
        case 'b' => if last.nonEmpty then for _ <- 0 until count.min(width * height) do put(last.codePointAt(0))
        case 'r' =>
          val (from, to) = (count - 1, if numbers.lift(1).exists(_ > 0) then numbers(1) - 1 else height - 1)
          if from < to && to < height then
            top = from
            bottom = to
            move(0, 0)
        case 'm'               => colors(numbers)
        case 's'               => saved = (row, column, style)
        case 'u'               => move(saved._1, saved._2); style = saved._3
        case 'n' if first == 6 => answer(s"\u001b[${row + 1};${column + 1}R")
        case 'n' if first == 5 => answer("\u001b[0n")
        case 'c'               => answer("\u001b[?1;2c")
        case _                 => ()

  private enum State:
    case Ground, Escape, Control, Words, Charset, Skip
  private var state = State.Ground
  private val gathered = StringBuilder()
  private var ending = false

  private def one(point: Int): Unit = state match
    case State.Words =>
      // A title or another word for the terminal: ends with BEL or ESC \.
      if point == 7 || (ending && point == '\\') then
        val said = gathered.toString
        if said.startsWith("0;") || said.startsWith("2;") then title = said.drop(2)
        state = State.Ground
      else if point == 27 then ending = true
      else if point == 24 || point == 26 then state = State.Ground
      else
        ending = false
        if gathered.length < 4096 then gathered.appendAll(Character.toChars(point))
    case _ if point == 27 =>
      state = State.Escape
      gathered.clear()
    case _ if point < 32 || point == 127 =>
      point match
        case 8            => move(row, column - 1)
        case 9            => move(row, (column / 8 + 1) * 8)
        case 10 | 11 | 12 => feed()
        case 13           => move(row, 0)
        case 24 | 26      => state = State.Ground
        case _            => ()
    case State.Ground => put(point)
    case State.Escape =>
      state = State.Ground
      point match
        case '['                         => state = State.Control
        case ']' | 'P' | '^' | '_'       => state = State.Words; ending = false
        case '('                         => state = State.Charset
        case ')' | '*' | '+' | '#' | '%' => state = State.Skip
        case '7'                         => saved = (row, column, style)
        case '8'                         => move(saved._1, saved._2); style = saved._3
        case 'D'                         => feed()
        case 'E'                         => move(row, 0); feed()
        case 'M'                         => if row == top then scrollDown(1) else move(row - 1, column)
        case 'c'                         => reset()
        case _                           => ()
    case State.Charset =>
      drawing = point == '0'
      state = State.Ground
    case State.Skip    => state = State.Ground
    case State.Control =>
      if point >= 0x40 && point <= 0x7e then
        state = State.Ground
        control(gathered.toString, point.toChar)
      else if gathered.length < 128 then gathered.appendAll(Character.toChars(point))

  private val decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(
    CodingErrorAction.REPLACE
  ).onUnmappableCharacter(CodingErrorAction.REPLACE)
  private var rest = Array.emptyByteArray
  private var high = Option.empty[Char]
  def write(text: String): Unit =
    var at = 0
    val whole = high.fold(text)(_.toString + text)
    high = whole.lastOption.filter(Character.isHighSurrogate)
    val end = whole.length - high.size
    while at < end do
      val point = whole.codePointAt(at)
      one(point)
      at += Character.charCount(point)

  /** Bytes of the program. A letter cut in two waits for its other part. */
  def write(bytes: Array[Byte], length: Int): Unit =
    val input = ByteBuffer.wrap(rest ++ bytes.take(length))
    val output = CharBuffer.allocate(input.remaining + 1)
    decoder.reset()
    decoder.decode(input, output, false)
    rest = Array.fill(input.remaining)(input.get())
    write(output.flip().toString)

object TerminalScreen:
  /** The characters of the line drawing set, from ` to ~. */
  private val lineDrawing = "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"

  /** Characters that take two places: East Asian writing and pictures. */
  def wide(point: Int): Boolean =
    (point >= 0x1100 && point <= 0x115f) ||
      (point >= 0x2e80 && point <= 0xa4cf) ||
      (point >= 0xac00 && point <= 0xd7a3) ||
      (point >= 0xf900 && point <= 0xfaff) ||
      (point >= 0xfe30 && point <= 0xfe6f) ||
      (point >= 0xff00 && point <= 0xff60) ||
      (point >= 0xffe0 && point <= 0xffe6) ||
      (point >= 0x1f300 && point <= 0x1f64f) ||
      (point >= 0x1f900 && point <= 0x1f9ff) ||
      (point >= 0x20000 && point <= 0x3fffd) || Set(0x2705, 0x274c, 0x2728, 0x26a1).contains(point)
