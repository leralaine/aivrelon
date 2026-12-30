package forge

class ReformatTest extends munit.FunSuite:
  private def java(name: String, text: String) = Analyzer.Source(name, Language.Java, text)

  test("indents, breaks long lines, sorts imports and drops unused ones") {
    val messy =
      "import java.util.List;\nimport java.io.File;\nimport java.util.ArrayList;\nclass A{List<String> names(){List<String> all=new ArrayList<>();\n" +
        "all.add(\"one very long piece of text to break\");all.add(String.valueOf(System.currentTimeMillis()) + \"and another long piece\");return all;}}\n"
    val result = Reformat(java("A.java", messy), Vector.empty).toOption.get.text
    assert(!result.contains("java.io.File"), result)
    assert(result.indexOf("java.util.ArrayList") < result.indexOf("java.util.List;"), result)
    assert(result.contains("\n    List<String> names() {\n        List<String> all"), result)
    assert(result.linesIterator.forall(_.length <= 100), result)
  }

  test("renames to the conventions in every file, but not in strings") {
    val shop = java("Shop.java", "class Shop {\n    int Count_all() {\n        return 1;\n    }\n}\n")
    val user = java(
      "User.java",
      "class User {\n    int use(Shop shop) {\n        log(\"Count_all\");\n        return shop.Count_all();\n    }\n}\n"
    )
    val result = Reformat(shop, Vector(user)).toOption.get
    assert(result.text.contains("int countAll()"), result.text)
    assert(result.others("User.java").contains("shop.countAll();"), result.others)
    assert(result.others("User.java").contains("\"Count_all\""))
    assert(result.renamed == Vector("Count_all" -> "countAll"))
  }

  test("finds the names in code that is all on one line") {
    val result = Reformat(java("M.java", "class M{int Count_all(){return 1;}}"), Vector.empty).toOption.get
    assert(result.text.contains("int countAll() {"), result.text)
  }

  test("an import goes only when the last use of its class goes") {
    val code = "import java.util.List;\nimport java.util.Map;\nimport java.util.*;\nclass A { List<String> a; }\n"
    assertEquals(Imports.inUse(Language.Java, code), Set("java.util.List"))
    val erased = code.replace("List<String> a;", "")
    val gone = Imports.inUse(Language.Java, code).diff(Imports.inUse(Language.Java, erased))
    // Map was written but never used, and the star may bring anything: both stay.
    assertEquals(Imports.drop(erased, gone), "import java.util.Map;\nimport java.util.*;\nclass A {  }\n")
  }

  test("keeps names that must stay, and changes nothing when the code does not parse") {
    val repository = java(
      "Orders.java",
      "interface Orders extends JpaRepository<Order, Long> {\n    List<Order> find_By_Status(String status) {}\n}\n"
    )
    assert(Reformat(repository, Vector.empty).toOption.forall(_.renamed.isEmpty))
    assert(Reformat(java("B.java", "class B { void f( {"), Vector.empty).isLeft)
  }

  test("Reformat Code is Ctrl+Command+L on a Mac and Ctrl+Alt+L elsewhere") {
    for set <- Vector(Keymap.Aivrelon, Keymap.IntelliJ) do
      assertEquals(set.keys("Ctrl+Shortcut+L", mac = true), "Ctrl+Shortcut+L")
      assertEquals(set.keys("Ctrl+Shortcut+L", mac = false), "Ctrl+Alt+L")
  }

  test("lays Kotlin out, sorts its imports and drops unused ones") {
    val messy =
      "import java.util.UUID\nimport java.io.File\nclass A{fun id():String{\nval id=UUID.randomUUID()\nreturn id.toString()}}\n"
    val result = Reformat(Analyzer.Source("A.kt", Language.Kotlin, messy), Vector.empty).toOption.get.text
    assert(!result.contains("java.io.File"), result)
    assert(result.contains("class A {\n    fun id(): String {\n        val id = UUID.randomUUID()\n"), result)
  }

  test("does not touch Kotlin with a mistake in it") {
    assert(Reformat(Analyzer.Source("A.kt", Language.Kotlin, "class A { fun (((\n"), Vector.empty).isLeft)
  }
