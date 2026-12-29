package forge

/** Several cursors: what typing and the keys do to all of them at once. A range is what one cursor selected, from
  * `anchor` to `caret`; both are places in the text.
  */
object MultiCursor:
  final case class Range(anchor: Int, caret: Int):
    def from: Int = anchor.min(caret)
    def until: Int = anchor.max(caret)
    def empty: Boolean = anchor == caret
  object Range:
    def at(place: Int): Range = Range(place, place)

  /** `text` replaces what stands from `from` to `until`, in places of the text before any change. */
  final case class Edit(from: Int, until: Int, text: String)

  /** Cursors that touch become one. The order of the list is kept: the last one is the newest. */
  def merged(ranges: Vector[Range]): Vector[Range] =
    ranges.foldLeft(Vector.empty[Range]) { (kept, next) =>
      val (same, others) = kept.partition(old =>
        old == next || next.from < old.until && old.from < next.until ||
          (old.empty || next.empty) && next.from <= old.until && old.from <= next.until
      )
      others :+ same.foldLeft(next)((one, old) => Range(one.from.min(old.from), one.until.max(old.until)))
    }

  /** Every cursor replaces its range as `change` says. Gives the edits, last place first, and where the cursors stand
    * after.
    */
  private def apply(ranges: Vector[Range], change: Range => Edit): (Vector[Edit], Vector[Range]) =
    val wanted = ranges.map(change)
    var shift = 0
    var done = Map.empty[Int, Range]
    var edits = Vector.empty[Edit]
    var reached = 0
    wanted.zipWithIndex.sortBy(_._1.from).foreach { (edit, index) =>
      // Two cursors side by side must not take the same letter away twice.
      val from = edit.from.max(reached)
      val until = edit.until.max(from)
      edits :+= Edit(from, until, edit.text)
      done += index -> Range.at(from + shift + edit.text.length)
      shift += edit.text.length - (until - from)
      reached = until
    }
    (
      edits.filter(edit => edit.from != edit.until || edit.text.nonEmpty).reverse,
      merged(ranges.indices.toVector.map(done))
    )

  def typed(ranges: Vector[Range], text: String): (Vector[Edit], Vector[Range]) =
    apply(ranges, range => Edit(range.from, range.until, text))

  /** Backspace when `back`, else Delete. */
  def delete(text: String, ranges: Vector[Range], back: Boolean): (Vector[Edit], Vector[Range]) =
    apply(
      ranges,
      range =>
        if !range.empty then Edit(range.from, range.until, "")
        else if back then Edit(step(text, range.caret, -1), range.caret, "")
        else Edit(range.caret, step(text, range.caret, 1), "")
    )

  /** The next place to the left or right; the two halves of a sign like an emoji stay together. */
  private def step(text: String, at: Int, by: Int): Int =
    val next = (at + by).max(0).min(text.length)
    if next > 0 && next < text.length && Character.isLowSurrogate(text(next)) &&
      Character.isHighSurrogate(text(next - 1))
    then next + by
    else next

  def move(text: String, ranges: Vector[Range], by: Int, selecting: Boolean): Vector[Range] =
    merged(ranges.map(range =>
      if selecting then range.copy(caret = step(text, range.caret, by))
      else if !range.empty then Range.at(if by < 0 then range.from else range.until)
      else Range.at(step(text, range.caret, by))
    ))

  private def part(char: Char): Boolean = char.isLetterOrDigit || char == '_' || char == '$'

  /** Selects the word at the cursor, then with every call its next place in the text, going round at the end. */
  def nextOccurrence(text: String, ranges: Vector[Range]): Vector[Range] =
    val last = ranges.last
    if last.empty then
      var (from, until) = (last.caret, last.caret)
      while from > 0 && part(text(from - 1)) do from -= 1
      while until < text.length && part(text(until)) do until += 1
      if from == until then ranges else merged(ranges.init :+ Range(from, until))
    else
      val wanted = text.substring(last.from, last.until)
      val places = Iterator.iterate(text.indexOf(wanted))(at => text.indexOf(wanted, at + wanted.length)).takeWhile(_ >=
        0).toVector
      val (after, before) = places.partition(_ >= last.until)
      (after ++ before).map(at => Range(at, at + wanted.length))
        .find(found => !ranges.exists(old => found.from < old.until && old.from < found.until)).fold(ranges)(ranges :+
          _)

  /** A cursor in the same column one line above the highest, or below the lowest. */
  def addLine(text: String, ranges: Vector[Range], up: Boolean): Vector[Range] =
    val edge = if up then ranges.minBy(_.caret) else ranges.maxBy(_.caret)
    val start = text.lastIndexOf('\n', edge.caret - 1) + 1
    val from = if edge.caret == 0 then 0 else start
    val column = edge.caret - from
    val other =
      if up then Option.when(from > 0)(if from == 1 then 0 else text.lastIndexOf('\n', from - 2) + 1)
      else Some(text.indexOf('\n', edge.caret)).filter(_ >= 0).map(_ + 1)
    other.fold(ranges) { line =>
      val end = text.indexOf('\n', line) match
        case -1    => text.length
        case found => found
      merged(ranges :+ Range.at((line + column).min(end)))
    }
