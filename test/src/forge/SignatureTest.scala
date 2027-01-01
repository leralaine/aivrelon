package forge

class SignatureTest extends munit.FunSuite:
  private def java(name: String, text: String) = Analyzer.Source(name, Language.Java, text)
  private val shop = java(
    "Shop.java",
    "class Shop {\n  static int total(int price, int count) {\n    return price * count;\n  }\n  void run() {\n    total(total(1, 2), \"a,b\".length());\n  }\n}\n"
  )
  private val other = java("Other.java", "class Other {\n  int use() { return Shop.total(3, f(4, 5)); }\n}\n")
  // Change Signature as the window asks for it: through the contract of Java.
  private def change(files: Vector[Analyzer.Source], file: String, line: Int, wanted: String) =
    LanguageSupport.of(Language.Java).refactoring.signatures.get.change(files, file, line, wanted)

  test("parameters change their order and get a new one, in every call") {
    val result =
      change(Vector(shop, other), "Shop.java", 2, "int count, int price, String note = \"x, y\"").toOption.get
    assertEquals(
      result.texts("Shop.java"),
      "class Shop {\n  static int total(int count, int price, String note) {\n    return price * count;\n  }\n  void run() {\n    total(\"a,b\".length(), total(2, 1, \"x, y\"), \"x, y\");\n  }\n}\n"
    )
    assert(result.texts("Other.java").contains("Shop.total(f(4, 5), 3, \"x, y\")"), result.texts("Other.java"))
    assertEquals(result.calls.size, 3)
  }

  test("it refuses when a call or the body could be broken") {
    def refused(files: Vector[Analyzer.Source], wanted: String) =
      change(files, "Shop.java", 2, wanted).left.toOption.getOrElse(fail("changed"))
    assert(refused(Vector(shop), "int price").contains("used inside"))
    assert(refused(Vector(shop), "int price, int count, int more").contains("is new"))
    assert(refused(
      Vector(shop, java("B.java", "class B { void total(String a, String b) {} }")),
      "int count, int price"
    ).contains("Another total"))
    assert(refused(
      Vector(shop, java("B.java", "class B { Object f = (java.util.function.BinaryOperator<Integer>) Shop::total; }")),
      "int count, int price"
    ).contains("::total"))
    assertEquals(JavaCode.signature(shop, 2).map(_.parameters), Some(Vector("int price", "int count")))
    // Kotlin calls are not changed, so a Kotlin file that names the method stops the change.
    assert(refused(
      Vector(shop, Analyzer.Source("Use.kt", Language.Kotlin, "fun use() = Shop.total(1, 2)\n")),
      "int count, int price"
    ).contains("Use.kt"))
  }
