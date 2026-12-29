package forge

import org.fxmisc.richtext.model.{StyleSpans, StyleSpansBuilder}
import java.util.{Collection, Collections}

class SpanChangeTest extends munit.FunSuite:
  private def spans(parts: (String, Int)*): StyleSpans[Collection[String]] =
    val built = StyleSpansBuilder[Collection[String]]()
    parts.foreach((style, length) => built.add(Collections.singleton(style), length))
    built.create()

  test("only the part with other colours counts as changed") {
    val old = spans("a" -> 5, "b" -> 5, "c" -> 5)
    assertEquals(SyntaxHighlighter.changed(old, old), None)
    assertEquals(SyntaxHighlighter.changed(old, spans("a" -> 5, "x" -> 5, "c" -> 5)), Some(5 -> 10))
    assertEquals(SyntaxHighlighter.changed(old, spans("a" -> 7, "b" -> 3, "c" -> 5)), Some(5 -> 7))
    assertEquals(SyntaxHighlighter.changed(old, spans("x" -> 15)), Some(0 -> 15))
  }
