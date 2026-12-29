package forge

class LineHintsTest extends munit.FunSuite:
  test("The indentation of a file is what a program is told") {
    assertEquals(TextEdit.indentation("class A {\n  void f() {\n    g();\n  }\n}"), (true, 2))
    assertEquals(TextEdit.indentation("class A {\n\tvoid f() {}\n}"), (false, 4))
  }

  test("Hints of a line are written with what they speak of") {
    assertEquals(
      LineHints.text("    total(items, f(1, 2))", Vector(17 -> "extra:", 10 -> "list:")),
      "list: items   extra: f(1, 2)"
    )
    assertEquals(LineHints.text("    val items = listOf(1)", Vector(13 -> ": List<Int>")), "items: List<Int>")
    assertEquals(LineHints.text("    listOf(\"tea\")", Vector(11 -> "element =")), "element: \"tea\"")
    assertEquals(LineHints.text("fun one() = 1", Vector(9 -> ": Int")), "returns Int")
  }
