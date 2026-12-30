package forge

/** What the parser of javac tells about one file without the language server (aivrelon-137). */
class JavaCodeTest extends munit.FunSuite:
  test("syntax errors of the parser are problems") {
    // The broken file of the UI audit: a method inside a constructor and a field after the class.
    val broken =
      "package shop;\n\npublic class Customer {\n    private String name;\n\n    public Customer(String name) {\n        this.name = name;\n        public void greet() { System.out.println(name); }\n    }\n}\n"
    val found = JavaCode.syntax(broken).getOrElse(fail("this Java has no compiler"))
    assert(found.nonEmpty, "javac finds the method inside the constructor")
    assertEquals(found.head.line, 8)
    assert(found.forall(_.source == "javac"), found)
    assert(found.forall(item => !item.warning && item.fixedCode.isEmpty && item.message.nonEmpty), found)
  }

  test("a correct file has no syntax errors, and a missing semicolon is found at its line") {
    val good = "package shop;\n\npublic class Customer {\n    private String name;\n}\n"
    assertEquals(JavaCode.syntax(good), Some(Vector.empty))
    val missing = JavaCode.syntax("class A {\n    int a = 1\n}\n").get
    assertEquals(missing.map(item => item.line -> item.message), Vector(2 -> "';' expected"))
  }
