package forge

/** Every row of Problems reads alike, and the place of a problem is a word of its line (aivrelon-137). */
class ProblemTextTest extends munit.FunSuite:
  test("rows of every source have one format") {
    val here = "src/shop/Customer.java"
    assertEquals(
      ProblemText.row(Diagnostic(8, 9, "illegal start of expression", "", None, "javac"), here),
      "Customer.java:8:9  illegal start of expression  (javac)"
    )
    assertEquals(
      ProblemText.row(Diagnostic(4, 21, "Missing ';'", "Add ';'", None, "syntax", file = Some(here)), here),
      "Customer.java:4:21  Missing ';' — Add ';'  (syntax)"
    )
    assertEquals(
      ProblemText.row(Diagnostic(16, 0, "';' expected", "", None, "Maven", file = Some("src/A.java")), here),
      "A.java:16:1  ';' expected  (Maven)"
    )
    assertEquals(ProblemText.row(Diagnostic(2, 3, "Unused", "", None, ""), "notes.py"), "notes.py:2:3  Unused")
  }

  test("the underline covers the word at the column, or one character") {
    val text = "class A {\n    int count = nam;\n\n}"
    assertEquals(ProblemText.range(text, 2, 17), Some((26, 29)), "the word nam")
    assertEquals(text.substring(26, 29), "nam")
    assertEquals(ProblemText.range(text, 2, 20).map((from, to) => text.substring(from, to)), Some(";"))
    assertEquals(
      ProblemText.range(text, 2, 1).map((from, to) => text.substring(from, to)),
      Some("int"),
      "spaces skipped"
    )
    assertEquals(ProblemText.range(text, 3, 1), None, "an empty line")
    assertEquals(ProblemText.range(text, 9, 1), None, "no such line")
    assertEquals(ProblemText.range(text, 1, 99).map((from, to) => text.substring(from, to)), Some("{"), "past the end")
  }

  test("marks laid over the colours keep their order when they overlap") {
    val spans = org.fxmisc.richtext.model.StyleSpans.singleton[java.util.Collection[String]](
      java.util.List.of("keyword"),
      20
    )
    val marked = Naming.marked(spans, Vector((5, 10, "error-underline"), (8, 12, "warning-underline")), 20)
    import scala.jdk.CollectionConverters.*
    val styles = marked.iterator.asScala.flatMap(span =>
      Iterator.fill(span.getLength)(span.getStyle.asScala.toVector)
    ).toVector
    assertEquals(styles(6), Vector("keyword", "error-underline"))
    assertEquals(styles(11), Vector("keyword", "warning-underline"))
    assertEquals(styles(15), Vector("keyword"))
    assertEquals(Naming.marked(spans, Vector((30, 40, "x")), 20), spans, "a mark past the end changes nothing")
  }
