package forge

class ImportsTest extends munit.FunSuite:
  private val java = ClassIndex.standard(Language.Java)
  private val kotlin = ClassIndex.standard(Language.Kotlin)
  private def fix(language: Language, code: String, index: ClassIndex, limits: StarLimits = StarLimits()): String =
    Imports.missing(language, code, index).filter(Imports.sure(language, code, _, index)).foldLeft(code)((text, item) =>
      Imports.put(language, text, item.choices.head, limits)
    )

  test("A star appears only from the chosen number of imports on") {
    val names = java.classes("java.util").toVector.sorted.take(99)
    val code = "package a;\n\n" + names.map(name => s"import java.util.$name;").mkString("\n") + "\n\nclass A {}\n"
    assertEquals(Imports.organize(Language.Java, code), code)
    val more = Imports.add(Language.Java, code, "java.util.UUID")
    assert(more.contains("import java.util.*;") && !more.contains("java.util.UUID"))
    val three = "import java.util.List;\nimport java.util.Map;\nimport java.util.Set;\nimport java.io.File;\n"
    assertEquals(Imports.organize(Language.Java, three, StarLimits(3)), "import java.io.File;\nimport java.util.*;\n")
    assertEquals(
      Imports.organize(Language.Java, three, StarLimits(4)),
      "import java.io.File;\nimport java.util.List;\nimport java.util.Map;\nimport java.util.Set;\n"
    )
  }
  test("Static imports have a number of their own, and names with an alias stay") {
    val code =
      "import static java.lang.Math.max;\nimport static java.lang.Math.min;\nimport java.util.List;\nimport java.util.Map;\n"
    assertEquals(
      Imports.organize(Language.Java, code, StarLimits(100, 2)),
      "import java.util.List;\nimport java.util.Map;\n\nimport static java.lang.Math.*;\n"
    )
    assertEquals(
      Imports.organize(Language.Kotlin, "import a.b.C as D\nimport a.b.A\nimport a.b.B\n", StarLimits(2)),
      "import a.b.*\nimport a.b.C as D\n"
    )
  }
  test("A star that a person wrote stays until it is asked to open") {
    val code = "import java.util.*;\n\nclass A { List<String> a; Map<String, UUID> b; }\n"
    assertEquals(Imports.organize(Language.Java, code), code)
    assertEquals(
      Imports.expand(Language.Java, code, java),
      (
        "import java.util.List;\nimport java.util.Map;\nimport java.util.UUID;\n\nclass A { List<String> a; Map<String, UUID> b; }\n",
        Vector.empty
      )
    )
    assertEquals(
      Imports.expand(Language.Java, "import org.lib.*;\nclass A {}", java),
      ("import org.lib.*;\nclass A {}", Vector("org.lib"))
    )
  }
  test("Missing classes of Java are found, but not declared, known or written in comments") {
    val code =
      "package a;\n\n// Set and Queue\npublic class Box<Item> {\n    List<Item> all = new ArrayList<>();\n    String text = \"Optional\";\n    Map.Entry<String, Box<Item>> one;\n    @Override public String toString() { return null; }\n}\n"
    assertEquals(Imports.missing(Language.Java, code, java).map(_.name), Vector("List", "ArrayList", "Map"))
    val fixed = fix(Language.Java, code, java)
    assert(
      fixed.startsWith(
        "package a;\n\nimport java.util.ArrayList;\nimport java.util.List;\nimport java.util.Map;\n\n// Set"
      ),
      fixed
    )
    assertEquals(fix(Language.Java, fixed, java), fixed)
  }
  test("Two possible classes are a question, a star of an unknown library too") {
    val date = Imports.missing(Language.Java, "class A { Date a; }", java)
    assertEquals(date.map(_.choices), Vector(Vector("java.sql.Date", "java.util.Date")))
    assert(!Imports.sure(Language.Java, "class A { Date a; }", date.head, java))
    val star = "import org.lib.*;\nclass A { List<String> a; }"
    assert(!Imports.sure(Language.Java, star, Imports.missing(Language.Java, star, java).head, java))
    assertEquals(
      Imports.missing(Language.Java, "import java.awt.Frame;\nclass A { List a; }", java).head.choices,
      Vector("java.awt.List", "java.util.List")
    )
  }
  test("Classes and habits of the project count") {
    val index = java ++ ClassIndex.scan(
      Language.Java,
      "package shop.model;\n\nimport java.sql.Date;\n\npublic final class Order {\n  class Inner {}\n}\nrecord Line(int a) {}\n"
    )
    assertEquals(index.find("Order"), Vector("shop.model.Order"))
    assertEquals(index.likely(index.find("Line"), Vector.empty), Vector("shop.model.Line"))
    assertEquals(index.find("Inner"), Vector.empty)
    assertEquals(
      Imports.missing(Language.Java, "package shop;\nclass A { Order a; Date b; }", index).map(_.choices),
      Vector(Vector("shop.model.Order"), Vector("java.sql.Date"))
    )
    assertEquals(Imports.missing(Language.Java, "package shop.model;\nclass A { Order a; }", index), Vector.empty)
  }
  test("Kotlin knows its own collections") {
    val code =
      "package a\n\nfun main() {\n    val a: List<String> = ArrayList()\n    val b = Instant.now()\n    val c = Random.nextInt()\n    val d = UUID.randomUUID()\n}\n"
    assertEquals(
      Imports.missing(Language.Kotlin, code, kotlin).map(item => item.name -> item.choices.size),
      Vector("Instant" -> 2, "Random" -> 2, "UUID" -> 1)
    )
    assert(fix(Language.Kotlin, code, kotlin).startsWith("package a\n\nimport java.util.UUID\n\nfun main"))
  }
  test("Go, Python and C++ get parts of their standard library") {
    assertEquals(
      fix(Language.Go, "package main\n\nfunc main() {\n\tfmt.Println(strings.ToUpper(\"a\"))\n}\n", java),
      "package main\n\nimport (\n\t\"fmt\"\n\t\"strings\"\n)\n\nfunc main() {\n\tfmt.Println(strings.ToUpper(\"a\"))\n}\n"
    )
    assertEquals(
      fix(
        Language.Go,
        "package main\n\nimport (\n\t\"fmt\"\n\t\"os\"\n)\n\nvar a = json.Marshal\nvar path = \"\"\nvar b = path.Base\n",
        java
      ),
      "package main\n\nimport (\n\t\"encoding/json\"\n\t\"fmt\"\n\t\"os\"\n)\n\nvar a = json.Marshal\nvar path = \"\"\nvar b = path.Base\n"
    )
    assertEquals(
      fix(
        Language.Python,
        "#!/usr/bin/env python3\nprint(json.dumps(1), Path('.'))\ntime = 5\nprint(time.real)\n",
        java
      ),
      "#!/usr/bin/env python3\n\nfrom pathlib import Path\nimport json\n\nprint(json.dumps(1), Path('.'))\ntime = 5\nprint(time.real)\n"
    )
    assertEquals(
      fix(
        Language.Cpp,
        "#include \"a.h\"\n\nint main() { std::vector<std::string> a; std::sort(a.begin(), a.end()); }",
        java
      ),
      "#include \"a.h\"\n#include <algorithm>\n#include <string>\n#include <vector>\n\nint main() { std::vector<std::string> a; std::sort(a.begin(), a.end()); }"
    )
  }
  test("The imports at the top are found in every language") {
    def block(language: Language, code: String) = Imports.block(language, code).map(b => (b.first, b.last, b.count))
    assertEquals(
      block(
        Language.Java,
        "/* a */\npackage a;\n\nimport a.B;\n\n// c\nimport static a.C.d;\n\n/** Doc */\nclass A {}"
      ),
      Some((3, 6, 2))
    )
    assertEquals(
      block(Language.Kotlin, "@file:JvmName(\"A\")\npackage a\nimport a.B\nimport a.C as D\nval x = 1"),
      Some((2, 3, 2))
    )
    assertEquals(
      block(
        Language.Python,
        "\"\"\"Doc\nimport x\n\"\"\"\nimport os\nfrom a import (\n    b,\n    c,\n)\n\nx = 1\nimport late"
      ),
      Some((3, 7, 2))
    )
    assertEquals(
      block(Language.Go, "package main\n\nimport (\n\t\"fmt\"\n\t\"os\"\n)\n\nfunc main() {}"),
      Some((2, 5, 1))
    )
    assertEquals(block(Language.Rust, "use std::{\n    fs,\n    io,\n};\nuse a::b;\n\nfn main() {}"), Some((0, 4, 2)))
    assertEquals(block(Language.Cpp, "#ifndef A\n#define A\n#include <a>\n#include \"b\"\nint x;"), Some((2, 3, 2)))
    assertEquals(block(Language.Swift, "import Foundation\n@testable import App\nlet a = 1"), Some((0, 1, 2)))
    assertEquals(block(Language.Python, "x = 1\nimport os"), None)
    assertEquals(block(Language.Text, "import a"), None)
  }
  test("Organizing keeps comments and imports of several lines") {
    val python = "import b\nimport a\nfrom z import (\n    y,\n)\nimport d\nimport c\n"
    assertEquals(
      Imports.organize(Language.Python, python),
      "import a\nimport b\nfrom z import (\n    y,\n)\nimport c\nimport d\n"
    )
    val java = "import b.B; // why\nimport a.A;\n"
    assertEquals(Imports.organize(Language.Java, java), java)
    assertEquals(
      Imports.organize(Language.Go, "package a\nimport (\n\t\"os\"\n\t\"fmt\"\n\n\t\"b.com/x\"\n\t\"a.com/x\"\n)"),
      "package a\nimport (\n\t\"fmt\"\n\t\"os\"\n\n\t\"a.com/x\"\n\t\"b.com/x\"\n)"
    )
  }
  test("Strings and comments are masked in their place") {
    val code = "a \"b // c\" d // e\n'x' /* f\n g */ h"
    assertEquals(CodeText.mask(Language.Java, code), "a          d     \n        \n      h")
    assertEquals(CodeText.mask(Language.Rust, "fn a<'a>(x: &'a str, c = 'b')"), "fn a<'a>(x: &'a str, c =    )")
    assertEquals(CodeText.mask(Language.Python, "x = '''a\n#b''' # c"), "x =     \n         ")
  }
  test("Unused imports go, but not stars, documentation and unknown Go packages") {
    val code =
      "import java.io.File;\nimport java.util.*;\nimport java.util.UUID;\nimport static java.lang.Math.max;\n\n/** See {@link UUID} */\nclass A {}\n"
    assertEquals(
      Imports.removeUnused(Language.Java, code),
      "import java.util.*;\nimport java.util.UUID;\n\n/** See {@link UUID} */\nclass A {}\n"
    )
    val go =
      "package main\n\nimport (\n\t\"fmt\"\n\t\"os\"\n\t\"b.com/go-x\"\n)\n\nfunc main() { fmt.Println(\"os.\") }\n"
    assertEquals(Imports.removeUnused(Language.Go, go), go.replace("\t\"os\"\n", ""))
  }
  test("Classes for completion come with the package") {
    assert(java.matching("HashM", 10).contains("HashMap" -> "java.util.HashMap"))
  }
