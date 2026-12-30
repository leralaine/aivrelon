package forge

class CompletionTest extends munit.FunSuite:
  private def labels(typed: String, names: String*) =
    CompletionList.order(names.toVector.map(name => Completion(name, name, "")), typed).map(_.label)
  test("a name is found by its beginning, its parts or its middle") {
    assertEquals(labels("co", "Scope", "ContentView", "count", "List"), Vector("ContentView", "count", "Scope"))
    assertEquals(labels("CV", "ContentView", "Canvas"), Vector("ContentView"))
    assertEquals(labels("conV", "ContentView", "Converter"), Vector("Converter", "ContentView"))
    assertEquals(labels("View", "ContentView", "ViewModel"), Vector("ViewModel", "ContentView"))
    assert(CompletionEngine.rank("ContentView", "x").isEmpty && CompletionEngine.rank("ContentView", "vc").isEmpty)
  }
  test("a typo is forgiven when nothing else fits") {
    assertEquals(labels("sotu", "souf", "sout", "soutv", "serr").head, "sout")
    assertEquals(labels("ContnetView", "ContentView", "Canvas"), Vector("ContentView"))
    assertEquals(labels("Contemt", "ContentView"), Vector("ContentView"))
    assertEquals(labels("psmv", "psvm"), Vector("psvm"))
    assertEquals(labels("prnitln", "println"), Vector("println"))
    assertEquals(labels("cont", "count", "continue"), Vector("continue"))
    assert(CompletionEngine.rank("ContentView", "Vontent").isEmpty && CompletionEngine.rank("sout", "so").contains(1))
    assert(CompletionEngine.completions(Language.Java, "sotu").exists(_.label == "sout"))
  }
  test("short names unfold as in IntelliJ IDEA") {
    val sout = CompletionEngine.completions(Language.Java, "sout").find(_.label == "sout").get
    assertEquals((sout.insert, sout.detail), ("System.out.println($END$);", "System.out.println"))
    assert(CompletionEngine.completions(Language.Java, "psv").exists(_.label == "psvm"))
    assert(CompletionEngine.completions(Language.Kotlin, "sou").exists(_.insert == "println($END$)"))
  }
  test("names of the file are offered, and nothing inside comments and strings") {
    val code = "int counter = 0;\ncou"
    assertEquals(CompletionEngine.words(code, "cou", code.length).map(_.label), Vector("counter"))
    assert(CompletionEngine.inText(Language.Java, "x(); // a co") &&
      CompletionEngine.inText(Language.Java, "print(\"a co"))
    assert(CompletionEngine.inText(Language.Python, "x = 1  # co") &&
      !CompletionEngine.inText(Language.Java, "a = \"//\"; co"))
  }
  test("classes of the project stand above those of Java") {
    val index = ClassIndex(Map("ContentView" -> Vector("app.ContentView"), "Color" -> Vector("java.awt.Color")))
    assertEquals(index.matching("co", 10, Set("ContentView")).map(_._1), Vector("ContentView", "Color"))
  }

  test("the list stays inside the editor: moved left at its right edge, above the caret at its bottom") {
    val editor = javafx.geometry.BoundingBox(100, 100, 800, 600)
    def caret(x: Double, y: Double) = javafx.geometry.BoundingBox(x, y, 2, 18)
    assertEquals(CompletionList.place(caret(300, 200), 460, 250, editor), (292.0, 223.0))
    val (x, _) = CompletionList.place(caret(850, 200), 460, 250, editor)
    assertEquals(x, 900.0 - 460, "it ends at the editor's right edge, not over the panel beside it")
    val (_, y) = CompletionList.place(caret(300, 600), 460, 250, editor)
    assertEquals(y, 600.0 - 5 - 250, "above the caret when there is no room under it")
    assertEquals(CompletionList.place(caret(300, 150), 460, 650, editor)._2, 173.0, "under it when above is no room")
  }
