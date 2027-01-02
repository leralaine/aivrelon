package forge

import LineDiff.Edit

class LineDiffTest extends munit.FunSuite:
  private def lines(text: String) = LineDiff.lines(text)

  test("the hunks make the new text of the old one, and lines keep their endings") {
    val cases = Vector(
      "a\nb\nc\nd\ne\n" -> "a\nB\nc\nd\nE\nf\n",
      "" -> "new\n",
      "gone\n" -> "",
      "one\r\ntwo\r\n" -> "one\r\n2\r\n",
      "no end" -> "no end\nmore",
      "x\ny\nx\ny\nx\n" -> "y\nx\ny\nx\ny\n"
    )
    for (before, after) <- cases do
      val edits = LineDiff.edits(lines(before), lines(after))
      assertEquals(LineDiff.make(lines(before), edits).mkString, after, before)
      assert(edits.zip(edits.drop(1)).forall((a, b) => a.end < b.start), edits)
  }

  test("two changes apart are two hunks") {
    val edits = LineDiff.edits(lines("1\n2\n3\n4\n5\n6\n"), lines("1\ntwo\n3\n4\n5\nsix\n"))
    assertEquals(edits, Vector(Edit(1, Vector("2\n"), Vector("two\n")), Edit(5, Vector("6\n"), Vector("six\n"))))
  }

  test("a hunk moves over an edit apart from it, and one that touches it does not") {
    val hand = Vector(Edit(0, Vector("1\n"), Vector("one\n", "uno\n")))
    assertEquals(
      LineDiff.move(Edit(4, Vector("5\n"), Vector("five\n")), hand),
      Some(Edit(5, Vector("5\n"), Vector("five\n")))
    )
    assertEquals(LineDiff.move(Edit(1, Vector("2\n"), Vector("two\n")), hand), None)
    assertEquals(LineDiff.move(Edit(0, Vector.empty, Vector("top\n")), hand), None)
  }

  test("a change that does not fit the text is refused") {
    intercept[IllegalArgumentException](LineDiff.make(lines("a\nb\n"), Vector(Edit(1, Vector("x\n"), Vector("y\n")))))
  }

  test("very different long texts still give a right answer") {
    val before = (1 to 3000).map(n => s"$n\n").toVector
    val after = (1 to 3000).map(n => s"${n * 7}\n").toVector
    assertEquals(LineDiff.make(before, LineDiff.edits(before, after)), after)
  }
