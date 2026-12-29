package forge

class StructuralTest extends munit.FunSuite:
  test("code is found by its shape and rewritten with its parts") {
    val code = "a.check( total(1, 2), \"x, y\" ); // check(no, no)\ncheck(one[0],\n  two);\nrecheck(1, 2);"
    assertEquals(Structural.find(code, "check($a$, $b$)").map(_.parts("a")), Vector("total(1, 2)", "one[0]"))
    assertEquals(
      Structural.replace(code, "check($a$, $b$)", "verify($b$, $a$)")._1,
      "a.verify(\"x, y\", total(1, 2)); // check(no, no)\nverify(two, one[0]);\nrecheck(1, 2);"
    )
    assertEquals(Structural.find("f(a, b, c); f()", "f($*all$)").map(_.parts("all")), Vector("a, b, c", ""))
    assertEquals(Structural.replace("x = x + 1; y = x + 1;", "$v$ = $v$ + 1", "$v$++"), ("x++; y = x + 1;", 1))
    assertEquals(Structural.find("print(1)  # print(2)\n", "print($a$)", hash = true).size, 1)
    assertEquals(Structural.find("anything", "$a$"), Vector.empty)
    assertEquals(Structural.search(Iterator("A.java" -> code), "check($a$, $b$)").map(_.line), Vector(1, 2))
  }

  test("a method is found with its comment, for Safe Delete") {
    val text = "class A {\n  /** Old. */\n  private void old() {\n    run();\n  }\n  void stays() {}\n}\n"
    val (name, from, to) = JavaCode.method(Analyzer.Source("A.java", Language.Java, text), 3).get
    assertEquals(name, "old")
    assertEquals(text.substring(0, from) + text.substring(to), "class A {\n  void stays() {}\n}\n")
    assertEquals(JavaCode.method(Analyzer.Source("A.java", Language.Java, text), 0), None)
  }
