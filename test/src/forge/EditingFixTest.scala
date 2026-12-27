package forge

class EditingFixTest extends munit.FunSuite:
  test("strings in three quotes and single characters are not read as code") {
    val scala = "val a = \"\"\"one \" ( {\ntwo\"\"\"\nval q = '\"'\nval b = '{'\n"
    assertEquals(DiagnosticsEngine.analyze(scala), Vector.empty)
    assertEquals(DiagnosticsEngine.analyze("val a = \"open\n").map(_.message), Vector("Unclosed string"))
    assertEquals(DiagnosticsEngine.analyze("f(\"\\\"\\\"\\\"\")"), Vector.empty)
  }

  test("Enter keeps the indentation and opens a block") {
    assertEquals(LineEdit.newline("  val a = 1", 11, 11, "  ", false), ("\n  ", 3))
    assertEquals(LineEdit.newline("  if x {}", 8, 8, "  ", false), ("\n    \n  ", 5))
    assertEquals(LineEdit.newline("def f():", 8, 8, "    ", true), ("\n    ", 5))
    assertEquals(LineEdit.newline("a", 0, 0, "  ", false), ("\n", 1))
  }

  test("no list while a new name is made up") {
    assert(CompletionEngine.naming("case class "))
    assert(CompletionEngine.naming("  def "))
    assert(!CompletionEngine.naming("val a = "))
    assert(!CompletionEngine.naming("x.type "))
  }
