package forge

class EditingFixTest extends munit.FunSuite:
  test("quotes and brackets inside comments are not read as code") {
    val scala = "// he said \"hi (\nval a = 1 // \"\"\" ( \n/* \" ( */\nval b = \"\"\"\n// not a comment\n\"\"\"\n"
    assertEquals(DiagnosticsEngine.analyze(scala, Language.Scala), Vector.empty)
    // A real problem after a comment is still reported.
    val broken = "// ok\nf(1\n"
    assertEquals(DiagnosticsEngine.analyze(broken, Language.Scala).map(_.message), Vector("Unclosed bracket '('"))
  }

  test("an unclosed bracket has no ready fix") {
    // The case of the audit: closing the class on its own line would throw its members out of it.
    val java = "public class Customer {\n    private String name;\n    public int bad() { return 1;\n}\n"
    val found = DiagnosticsEngine.analyze(java, Language.Java)
    assertEquals(found.map(_.message), Vector("Unclosed bracket '{'"))
    assertEquals(found.head.line, 1)
    assertEquals(found.head.fixedCode, None)
    assert(found.head.suggestion.contains("missing"), found.head.suggestion)
  }

  test("comments after # and quoted strings of Python are not read as code") {
    def check(code: String) = DiagnosticsEngine.analyze(code, Language.Python).map(_.message)
    val python =
      "# 1) first \"\nx = 1  # see :)\ns = 'a ( # b'\nt = \"# ]\"\ndoc = '''it's # ) \"'''\nu = '\\'('\nf(x)\n"
    assertEquals(check(python), Vector.empty)
    // Real problems are still found.
    assertEquals(check("f('#'\n"), Vector("Unclosed bracket '('"))
    assertEquals(check("x = \"open # \n"), Vector("Unclosed string"))
  }

  test("strings in three quotes and single characters are not read as code") {
    val scala = "val a = \"\"\"one \" ( {\ntwo\"\"\"\nval q = '\"'\nval b = '{'\n"
    assertEquals(DiagnosticsEngine.analyze(scala, Language.Scala), Vector.empty)
    assertEquals(
      DiagnosticsEngine.analyze("val a = \"open\n", Language.Scala).map(_.message),
      Vector("Unclosed string")
    )
    assertEquals(DiagnosticsEngine.analyze("f(\"\\\"\\\"\\\"\")", Language.Scala), Vector.empty)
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
