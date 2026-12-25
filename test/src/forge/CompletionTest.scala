package forge

class CompletionTest extends munit.FunSuite:
  private def labels(typed: String, names: String*) = CompletionList.order(names.toVector.map(name => Completion(name, name, "")), typed).map(_.label)
  test("a name is found by its beginning, its parts or its middle") {
    assertEquals(labels("co", "Scope", "ContentView", "count", "List"), Vector("ContentView", "count", "Scope"))
    assertEquals(labels("CV", "ContentView", "Canvas"), Vector("ContentView"))
    assertEquals(labels("conV", "ContentView", "Converter"), Vector("Converter", "ContentView"))
    assertEquals(labels("View", "ContentView", "ViewModel"), Vector("ViewModel", "ContentView"))
    assert(CompletionEngine.rank("ContentView", "x").isEmpty && CompletionEngine.rank("ContentView", "vc").isEmpty)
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
    assert(CompletionEngine.inText(Language.Java, "x(); // a co") && CompletionEngine.inText(Language.Java, "print(\"a co"))
    assert(CompletionEngine.inText(Language.Python, "x = 1  # co") && !CompletionEngine.inText(Language.Java, "a = \"//\"; co"))
  }
  test("classes of the project stand above those of Java") {
    val index = ClassIndex(Map("ContentView" -> Vector("app.ContentView"), "Color" -> Vector("java.awt.Color")))
    assertEquals(index.matching("co", 10, Set("ContentView")).map(_._1), Vector("ContentView", "Color"))
  }
