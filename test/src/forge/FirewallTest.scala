package forge

class FirewallTest extends munit.FunSuite:
  private val rules = """# the shop
layer web = shop.web
layer service = shop.service
layer data = shop.data
web must not use data
web must not use java.sql
no cycles
"""
  private val dao = "shop/data/Dao.java" -> "package shop.data;\npublic class Dao {}\n"

  private def found(text: String, files: (String, String)*) = Firewall.check(Firewall.parse(text), files.toVector)

  test("a forbidden import or full name is told with its place and rule, comments and strings are not") {
    val bad = "shop/web/Page.java" ->
      "package shop.web;\nimport shop.data.Dao;\nclass Page {\n  java.sql.Connection c;\n}\n"
    val said = found(rules, bad, dao)
    assertEquals(
      said.map(one => (one.file, one.line)),
      Vector(Some("shop/web/Page.java") -> 2, Some("shop/web/Page.java") -> 4)
    )
    assert(
      said.head.message.startsWith("web must not use data: shop.data.Dao (architecture.rules line 5)"),
      said.head.message
    )
    val fine = "shop/web/Page.java" ->
      "package shop.web;\n// import shop.data.Dao;\n/* shop.data.Dao */\nclass Page { String s = \"shop.data.Dao\"; String t = \"\"\"\n  shop.data.Dao\"\"\"; }\n"
    assertEquals(found(rules, fine, dao), Vector.empty)
    assertEquals(found(rules, "shop/web/All.kt" -> "package shop.web\nimport shop.data.*\n", dao).size, 1)
  }

  test("an exception needs a reason, and wrong rules are told") {
    val bad = "shop/web/Page.java" -> "package shop.web;\nimport shop.data.Dao;\nclass Page {}\n"
    assertEquals(
      found(rules + "allow shop.web.Page -> shop.data.Dao : until the service exists\n", bad, dao),
      Vector.empty
    )
    assertEquals(found(rules + "allow shop.web.Page -> shop.data.Dao\n", bad, dao).size, 2)
    assertEquals(
      found("layer web = shop.web\nweb must not use nothing\nplease be nice\n").map(_.line).sorted,
      Vector(2, 3)
    )
  }

  test("layers that use each other are reported once") {
    val service = "shop/service/S.java" -> "package shop.service;\nimport shop.data.Dao;\nclass S {}\n"
    val back = "shop/data/Dao.java" -> "package shop.data;\nimport shop.service.S;\nclass Dao {}\n"
    val said = found(rules, service, back)
    assertEquals(said.size, 1)
    assert(said.head.message.contains("data, service"), said.head.message)
    assertEquals(found(rules, service, dao), Vector.empty)
  }

  test("the command line ends with an error when a rule is broken") {
    val folder = java.nio.file.Files.createTempDirectory("aivrelon-firewall").toRealPath()
    java.nio.file.Files.writeString(
      folder.resolve("architecture.rules"),
      "layer a = a\nlayer b = b\na must not use b\n"
    )
    java.nio.file.Files.createDirectories(folder.resolve("a"))
    java.nio.file.Files.writeString(folder.resolve("a/A.java"), "package a;\nimport b.B;\nclass A {}\n")
    val out = java.io.ByteArrayOutputStream()
    assertEquals(Cli.main(Vector(folder.toString, "architecture"), java.io.PrintStream(out)), 3)
    assert(out.toString.contains("a/A.java:2:8: a must not use b: b.B"), out.toString)
  }

  test("Kotlin functions in full and nested comments are understood, and what cannot be read fails the check") {
    val call = "shop/web/Page.kt" -> "package shop.web\nfun page() = shop.data.load()\n"
    val quiet = "shop/web/Quiet.kt" -> "package shop.web\n/* outer /* inner */ shop.data.Dao */\nclass Quiet\n"
    assertEquals(found(rules, call, quiet, dao).map(one => (one.file, one.line)), Vector(Some("shop/web/Page.kt") -> 2))
    val folder = java.nio.file.Files.createTempDirectory("aivrelon-firewall").toRealPath()
    java.nio.file.Files.writeString(folder.resolve("architecture.rules"), "layer a = a\n")
    java.nio.file.Files.writeString(folder.resolve("Big.java"), "// big\n" * 200000)
    assertEquals(
      Cli.main(Vector(folder.toString, "architecture"), java.io.PrintStream(java.io.ByteArrayOutputStream())),
      3
    )
    java.nio.file.Files.write(folder.resolve("architecture.rules"), Array[Byte](-1, -2, 0))
    assert(Firewall.of(folder, Vector.empty, _ => "").head.message.startsWith("The rules cannot be read"))
  }

  test("code on the line of the package declaration is read") {
    val one = "shop/web/Page.java" -> "package shop.web; class Page { shop.data.Dao dao; }\n"
    val two = "shop/web/Other.java" -> "package shop.web; import shop.data.*;\n"
    assertEquals(
      found(rules, one, two, dao).map(d => (d.file, d.line)).sortBy(_._1),
      Vector(Some("shop/web/Other.java") -> 1, Some("shop/web/Page.java") -> 1)
    )
  }

  test("every dependency of a line is read, and rules behind a link fail the check") {
    val page = "shop/web/Page.java" ->
      "package shop.web;\nimport java.util.List; import shop.data.Dao; class Page { java.sql.Connection c; }\n"
    assertEquals(found(rules, page, dao).map(_.line), Vector(2, 2))
    assume(!PlatformTools.windows)
    val folder = java.nio.file.Files.createTempDirectory("aivrelon-firewall").toRealPath()
    val elsewhere = java.nio.file.Files.createTempFile("aivrelon-rules", ".txt")
    java.nio.file.Files.createSymbolicLink(folder.resolve("architecture.rules"), elsewhere)
    assert(Firewall.of(folder, Vector.empty, _ => "").head.message.startsWith("The rules cannot be read"))
  }

  test("what a Kotlin string runs is code, what it only says is not") {
    val q = "\"\"\""
    val page = "shop/web/Page.kt" ->
      ("package shop.web\n" +
        "fun a() = \"text shop.data.Dao ${run { shop.data.load(\"shop.data.Dao\") }} \\${shop.data.no()}\"\n" +
        s"fun b() = $q\n  $${shop.data.load()} shop.data.Dao\n$q\n")
    assertEquals(found(rules, page, dao).map(_.line), Vector(2, 4))
  }

  test("an exception for a class is for that class, whatever the file is called") {
    val excepted = rules + "allow shop.web.Report -> shop.data.Dao : reads only\n"
    val page = "shop/web/Reports.kt" ->
      "package shop.web\nimport shop.data.Dao\nclass Report(val a: Int) {\n  val d = shop.data.Dao()\n}\n"
    assertEquals(found(excepted, page, dao), Vector.empty)
    val other = "shop/web/Report.java" ->
      "package shop.web;\nclass Report { shop.data.Dao a; }\nclass Other { shop.data.Dao b; }\n"
    assertEquals(found(excepted, other, dao).map(_.line), Vector(3))
    val after = "shop/web/Report.kt" ->
      "package shop.web\nclass Report { fun label() = \"${1}\" }\nclass Other : shop.data.Dao()\n"
    assertEquals(found(excepted, after, dao).map(_.line), Vector(3))
    val marked = "shop/web/Report.java" ->
      "package shop.web;\nclass Report {}\n@shop.data.Dao(name = \"x\", of = {})\npublic final class Other {}\n"
    assertEquals(found(excepted, marked, dao).map(_.line), Vector(3))
  }

  test("a name in backticks is the same name") {
    val page = "shop/web/Page.kt" -> "package shop.`web`\nfun a() = shop.`data`.Dao()\n"
    assertEquals(found(rules, page, dao).map(_.line), Vector(2))
  }

  test("a name with space around its dots is the same name") {
    val page = "shop/web/Page.java" ->
      "package shop . web;\nimport shop /* the old one */ . data.Dao;\nclass Page {\n  shop\n    .data.Dao a;\n}\n"
    assertEquals(found(rules, page, dao).map(_.line), Vector(2, 4))
  }
