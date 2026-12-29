package forge

import MultiCursor.{Edit, Range}

class MultiCursorTest extends munit.FunSuite:
  private def done(text: String, edits: Vector[Edit]): String =
    edits.foldLeft(text)((all, edit) => all.patch(edit.from, edit.text, edit.until - edit.from))

  test("typing and deleting happen at every cursor") {
    val text = "ab\nab\nab"
    val (typed, after) = MultiCursor.typed(Vector(Range.at(0), Range.at(3), Range.at(6)), "x")
    assertEquals(done(text, typed), "xab\nxab\nxab")
    assertEquals(after.map(_.caret), Vector(1, 5, 9))
    val (erased, then_) = MultiCursor.delete(text, Vector(Range.at(2), Range.at(5)), back = true)
    assertEquals(done(text, erased), "a\na\nab")
    assertEquals(then_.map(_.caret), Vector(1, 3))
    assertEquals(done("abc", MultiCursor.delete("abc", Vector(Range.at(1), Range.at(2)), back = false)._1), "a")
    assertEquals(done("a😀", MultiCursor.delete("a😀", Vector(Range.at(3)), back = true)._1), "a")
  }

  test("the word at the cursor, then its next places, round the end") {
    val text = "id = 1\nprint(id, id)"
    var ranges = Vector(Range.at(14))
    ranges = MultiCursor.nextOccurrence(text, ranges)
    assertEquals(ranges, Vector(Range(13, 15)))
    ranges = MultiCursor.nextOccurrence(text, ranges)
    ranges = MultiCursor.nextOccurrence(text, ranges)
    assertEquals(ranges, Vector(Range(13, 15), Range(17, 19), Range(0, 2)))
    assertEquals(MultiCursor.nextOccurrence(text, ranges), ranges)
  }

  test("a cursor in the same column on the next line") {
    val text = "abcd\nx\nabcd"
    assertEquals(MultiCursor.addLine(text, Vector(Range.at(3)), up = false).map(_.caret), Vector(3, 6))
    assertEquals(MultiCursor.addLine(text, Vector(Range.at(10)), up = true).map(_.caret), Vector(10, 6))
    assertEquals(MultiCursor.addLine(text, Vector(Range.at(1)), up = true).map(_.caret), Vector(1))
    assertEquals(
      MultiCursor.move(text, Vector(Range.at(0), Range.at(5)), -1, selecting = false).map(_.caret),
      Vector(0, 4)
    )
  }
