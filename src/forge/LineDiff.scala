package forge

import scala.collection.mutable.ArrayBuffer

/** The lines that changed between two texts, as hunks, and hunks moved over other edits of the same text. Lines keep
  * their endings, so that a text put together again is the same to the byte.
  */
object LineDiff:
  /** `start` is the first line of the old text that the hunk takes (counted from 0), `old` the lines it takes away and
    * `fresh` the lines it puts in their place.
    */
  case class Edit(start: Int, old: Vector[String], fresh: Vector[String]):
    def end: Int = start + old.size
    def delta: Int = fresh.size - old.size

  def lines(text: String): Vector[String] = text.linesWithSeparators.toVector

  /** Past this many lines that differ the texts count as one change: finding the least one would take too long. */
  private val mostEdits = 2000

  /** The hunks that make `after` of `before`, in their order, none touching another. */
  def edits(before: Vector[String], after: Vector[String]): Vector[Edit] =
    val head = before.zip(after).takeWhile(_ == _).size
    val tail = before.drop(head).reverse.zip(after.drop(head).reverse).takeWhile(_ == _).size
    val old = before.slice(head, before.size - tail)
    val fresh = after.slice(head, after.size - tail)
    if old.isEmpty && fresh.isEmpty then Vector.empty
    else
      val found = shortest(old, fresh).fold(Vector(Edit(0, old, fresh)))(pairs => between(old, fresh, pairs))
      found.map(edit => edit.copy(start = edit.start + head))

  /** The hunks between lines that stayed. */
  private def between(old: Vector[String], fresh: Vector[String], kept: Vector[(Int, Int)]): Vector[Edit] =
    val found = ArrayBuffer.empty[Edit]
    var (x, y) = (0, 0)
    (kept :+ (old.size, fresh.size)).foreach { (kx, ky) =>
      if kx > x || ky > y then found += Edit(x, old.slice(x, kx), fresh.slice(y, ky))
      x = kx + 1
      y = ky + 1
    }
    found.toVector

  /** The lines that stay, as pairs of places in both texts, by Myers' way of the fewest changes. None when there are
    * more than `mostEdits` changes.
    */
  private def shortest(a: Vector[String], b: Vector[String]): Option[Vector[(Int, Int)]] =
    val names = scala.collection.mutable.HashMap.empty[String, Int]
    val left = a.map(line => names.getOrElseUpdate(line, names.size)).toArray
    val right = b.map(line => names.getOrElseUpdate(line, names.size)).toArray
    val (n, m) = (left.length, right.length)
    val offset = n + m + 1
    val v = new Array[Int](2 * offset + 1)
    val trace = ArrayBuffer.empty[Array[Int]]
    var d = 0
    var end = -1
    while end < 0 && d <= (n + m).min(mostEdits) do
      var k = -d
      while end < 0 && k <= d do
        var x = if k == -d || (k != d && v(offset + k - 1) < v(offset + k + 1)) then v(offset + k + 1)
        else v(offset + k - 1) + 1
        var y = x - k
        while x < n && y < m && left(x) == right(y) do
          x += 1
          y += 1
        v(offset + k) = x
        if x >= n && y >= m then end = d
        k += 2
      trace += v.slice(offset - d, offset + d + 1)
      d += 1
    if end < 0 then None
    else
      val kept = ArrayBuffer.empty[(Int, Int)]
      var (x, y) = (n, m)
      var step = end
      while step > 0 do
        val before = trace(step - 1)
        def at(k: Int) = before(k + step - 1)
        val k = x - y
        val down = k == -step || (k != step && at(k - 1) < at(k + 1))
        val previous = if down then k + 1 else k - 1
        val px = at(previous)
        val py = px - previous
        val (sx, sy) = if down then (px, py + 1) else (px + 1, py)
        while x > sx && y > sy do
          x -= 1
          y -= 1
          kept += ((x, y))
        x = px
        y = py
        step -= 1
      while x > 0 && y > 0 do
        x -= 1
        y -= 1
        kept += ((x, y))
      Some(kept.reverse.toVector)

  /** Two edits of the same old text touch when they share a line, or one begins where the other ends: which goes first
    * could not be told.
    */
  def touch(a: Edit, b: Edit): Boolean = a.start <= b.end && b.start <= a.end

  /** Where `edit` stands once `others`, edits of the same old text, are made. None when it touches one of them. */
  def move(edit: Edit, others: Vector[Edit]): Option[Edit] =
    Option.when(!others.exists(touch(edit, _)))(
      edit.copy(start = edit.start + others.filter(_.end < edit.start).map(_.delta).sum)
    )

  /** The text with the edits made. Each edit must find its old lines where it says, or nothing is made. */
  def make(base: Vector[String], edits: Vector[Edit]): Vector[String] =
    val out = ArrayBuffer.empty[String]
    var at = 0
    edits.sortBy(_.start).foreach { edit =>
      require(
        edit.start >= at && base.slice(edit.start, edit.end) == edit.old,
        "A change does not fit the text any more"
      )
      out ++= base.slice(at, edit.start)
      out ++= edit.fresh
      at = edit.end
    }
    out ++= base.drop(at)
    out.toVector
