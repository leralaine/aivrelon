package forge

import java.nio.file.Files

/** Rules about a change: the public API, new libraries and waiting inside reactive code. */
class ArchitectureChangesTest extends munit.FunSuite:
  // Git may give this file to Windows with CRLF, and the texts below would take it.
  extension (text: String) private def lf: String = text.replace("\r\n", "\n")
  private val rules = ArchitectureChanges.parse("""public api = shop.api
api changes need a reason
allow api shop.api.Pay.legacy : kept for the old app until March
new dependencies need a reason
allow dependency org.slf4j:slf4j-api : logging of the whole team
no blocking calls in reactive code
""".lf)

  private val pay = """package shop.api;
public class Pay {
  public int amount(String order) { return 1; }
  public void refund(int cents) {}
  public void legacy() {}
  void hidden() {}
}
""".lf

  test("a public declaration that is taken away or changed is told; a new one, a hidden one and an exception are not") {
    val now = pay.replace("public void refund(int cents)", "public void refund(long cents)")
      .replace("  public void legacy() {}\n", "")
      .replace("  void hidden() {}\n", "  void hidden(int x) {}\n  public void more() {}\n")
    val said = ArchitectureChanges.apiChanges(rules, "src/shop/api/Pay.java", Some(pay), Some(now))
    assertEquals(said.size, 1, said.map(_.message).mkString("\n"))
    assert(
      said.head.message.startsWith(
        "The public API changed in shop.api.Pay: public void refund(int cents) → public void refund(long cents)"
      ),
      said.head.message
    )
    assertEquals(said.head.line, 4)
    val gone = ArchitectureChanges.apiChanges(
      rules,
      "src/shop/api/Pay.java",
      Some(pay),
      Some(pay.replace("  public int amount(String order) { return 1; }\n", ""))
    )
    assert(
      gone.head.message.startsWith("The public API lost shop.api.Pay: public int amount(String order)"),
      gone.head.message
    )
    val inside = ArchitectureChanges.apiChanges(
      rules,
      "src/shop/web/Page.java",
      Some("package shop.web;\npublic class Page { public void a() {} }\n"),
      Some("package shop.web;\npublic class Page {}\n")
    )
    assertEquals(inside, Vector.empty)
  }

  test("Kotlin declarations are public unless they say otherwise") {
    val before =
      "package shop.api\n\nclass Cart {\n  fun add(item: String) {}\n  private fun secret() {}\n  internal val inner = 1\n}\n"
    val now = "package shop.api\n\nclass Cart {\n  fun add(item: String, count: Int) {}\n}\n"
    val said = ArchitectureChanges.apiChanges(rules, "src/shop/api/Cart.kt", Some(before), Some(now))
    assertEquals(
      said.map(_.message.takeWhile(_ != '(')).map(_.trim),
      Vector("The public API changed in shop.api.Cart: fun add")
    )
  }

  test("the members of a public Java interface are public without saying so") {
    val before = """package shop.api;
public interface Refunds {
  int LIMIT = 10;
  void refund(int cents);
  @Deprecated
  default String why(String order) {
    String local = order;
    return local;
  }
  private void helper() {}
}
""".replace("\r\n", "\n") // a Windows checkout writes this file with CRLF
    val gone = ArchitectureChanges.apiChanges(
      rules,
      "src/shop/api/Refunds.java",
      Some(before),
      Some(before.replace("  void refund(int cents);\n", ""))
    )
    assertEquals(
      gone.map(_.message.takeWhile(_ != '(').trim),
      Vector("The public API lost shop.api.Refunds: public void refund")
    )
    val names = ArchitectureChanges.declarations("src/shop/api/Refunds.java", before).map(_.text)
    assert(names.contains("public int LIMIT"), names.mkString("\n"))
    assert(names.exists(_.startsWith("public default String why")), names.mkString("\n"))
    assert(!names.exists(name => name.contains("local") || name.contains("helper")), names.mkString("\n"))
    // Saying public where it was implied changes nothing.
    val said = before.replace("  void refund(int cents);", "  public void refund(int cents);")
    assertEquals(
      ArchitectureChanges.apiChanges(rules, "src/shop/api/Refunds.java", Some(before), Some(said)),
      Vector.empty
    )
  }

  test("the members of a Kotlin type that is not public are not public API") {
    val before =
      "package shop.api\n\ninternal class Helper {\n  fun cached(): Int = 1\n}\n\nclass Open {\n  fun kept(): Int = 1\n  private class Inner {\n    fun hidden() = 2\n  }\n}\n"
    val now = before.replace("cached", "fresh").replace("hidden", "gone")
    assertEquals(ArchitectureChanges.apiChanges(rules, "src/shop/api/Helper.kt", Some(before), Some(now)), Vector.empty)
    val names = ArchitectureChanges.declarations("src/shop/api/Helper.kt", before).map(_.text)
    assert(names.exists(_.startsWith("fun kept")), names.mkString("\n"))
  }

  test("a Kotlin signature is read past default values and over several lines") {
    val before =
      "package shop.api\n\nclass Pay {\n  fun pay(currency: String = \"USD\", cents: Int): Int = 1\n  fun split(\n    parts: Int,\n    rest: Int = 0\n  ): Int {\n    return parts\n  }\n}\n"
    val now = before.replace("cents: Int): Int", "cents: Long): Long").replace("rest: Int = 0", "rest: Long = 0")
    val said = ArchitectureChanges.apiChanges(rules, "src/shop/api/Pay.kt", Some(before), Some(now))
    assertEquals(said.size, 2, said.map(_.message).mkString("\n"))
  }

  test("what a Kotlin function declares inside itself is not public API") {
    val before = """package shop.api

class Cart(
  val owner: String
) {
  fun total(): Int {
    val subtotal = 1
    fun round(x: Int) = x
    return round(subtotal)
  }
  init { val ready = true }
  companion object {
    fun empty() = Cart("")
  }
}
"""
    val now = before.replace("subtotal", "sum").replace("round", "even").replace("ready", "done")
    assertEquals(ArchitectureChanges.apiChanges(rules, "src/shop/api/Cart.kt", Some(before), Some(now)), Vector.empty)
    val names = ArchitectureChanges.declarations("src/shop/api/Cart.kt", before).map(_.text)
    assert(names.exists(_.startsWith("fun total")) && names.exists(_.startsWith("fun empty")), names.mkString("\n"))
    assert(names.exists(_.startsWith("val owner")), names.mkString("\n"))
    assert(!names.exists(name => name.contains("subtotal") || name.contains("round") || name.contains("ready")))
  }

  test("a new library is told where it stands, an old one and an exception are not") {
    val pom = """<project><dependencies>
  <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId></dependency>
  <dependency><groupId>junit</groupId><artifactId>junit</artifactId></dependency>
</dependencies></project>""".lf
    val more = pom.replace(
      "</dependencies>",
      "  <dependency>\n    <groupId>com.squareup.okhttp3</groupId>\n    <artifactId>okhttp</artifactId>\n  </dependency>\n</dependencies>"
    )
    val said = ArchitectureChanges.newDependencies(rules, "pom.xml", Some(pom), more)
    assertEquals(
      said.map(one => one.message.takeWhile(_ != '(').trim -> one.line),
      Vector("A new library: com.squareup.okhttp3:okhttp" -> 4)
    )
    assertEquals(
      ArchitectureChanges.newDependencies(rules, "pom.xml", None, pom).map(_.message.takeWhile(_ != '(').trim),
      Vector("A new library: junit:junit")
    )
    val gradle = "dependencies {\n  implementation(\"io.ktor:ktor-client-core:2.3.0\")\n}\n"
    assertEquals(
      ArchitectureChanges.dependencies("app/build.gradle.kts", gradle),
      Vector("io.ktor:ktor-client-core" -> 2)
    )
    val json = "{\n  \"dependencies\": {\n    \"left-pad\": \"1.0.0\"\n  }\n}\n"
    assertEquals(ArchitectureChanges.dependencies("web/package.json", json), Vector("left-pad" -> 3))
    assertEquals(
      ArchitectureChanges.dependencies("go.mod", "module x\n\nrequire (\n\tgithub.com/pkg/errors v0.9.1\n)\n"),
      Vector("github.com/pkg/errors" -> 4)
    )
    val toml = "[libraries]\nweb = { module = \"io.ktor:ktor-server\", version.ref = \"k\" }\n" +
      "core = { name = \"core\", group = \"org.demo\", version = \"1\" }\n" +
      "util = { group = \"org.demo\", version = \"1\", name = \"util\" }\n" +
      "nest = { version = { ref = \"v\" }, group = \"org.demo\", name = \"nest\" }\n" +
      "odd = { group = \"org.demo\", name = \"odd\", note = \"a } b\" }\n"
    assertEquals(
      ArchitectureChanges.dependencies("gradle/libs.versions.toml", toml),
      Vector(
        "io.ktor:ktor-server" -> 2,
        "org.demo:core" -> 3,
        "org.demo:util" -> 4,
        "org.demo:nest" -> 5,
        "org.demo:odd" -> 6
      )
    )
  }

  test("waiting inside reactive code is told, in tests and in other code it is not") {
    val flux = """package shop;
import reactor.core.publisher.Mono;
class Orders {
  String one() { return Mono.just("a").map(String::trim).block(); }
  // Mono.just("b").block() in a comment
  void pause() throws Exception { Thread.sleep(10); }
}
""".lf
    val said = ArchitectureChanges.blockingCalls(rules, "src/shop/Orders.java", flux)
    assertEquals(said.map(_.line), Vector(4, 6))
    assert(said.head.message.startsWith("A call that waits, in reactive code: .block"), said.head.message)
    assertEquals(ArchitectureChanges.blockingCalls(rules, "src/test/shop/OrdersTest.java", flux), Vector.empty)
    assertEquals(
      ArchitectureChanges.blockingCalls(
        rules,
        "src/shop/Plain.java",
        "class Plain { void a() throws Exception { Thread.sleep(1); } }"
      ),
      Vector.empty
    )
  }

  test("an exception without a reason is a mistake of the rules") {
    var wrong = Vector.empty[String]
    ArchitectureChanges.parse(
      "allow dependency x:y\nallow api shop.A\napi changes need a reason\n",
      (line, message) => wrong :+= s"$line $message"
    )
    assertEquals(
      wrong,
      Vector(
        "1 An exception needs its reason after a colon",
        "2 An exception needs its reason after a colon",
        "3 Name the packages of the public API first: public api = shop.api"
      )
    )
    assert(Firewall.parse("public api = a\nno blocking calls in reactive code\n").problems.isEmpty)
  }

  test("the project is judged against where its branch left main in Git") {
    assume(PlatformTools.locate("git").nonEmpty, "git is not installed")
    val root = Files.createTempDirectory("aivrelon-architecture-git").toRealPath()
    def write(name: String, text: String): Unit =
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    def git(args: String*) =
      ToolRun(Vector("git", "-c", "user.name=t", "-c", "user.email=t@example.com") ++ args, root).result()
    git("init", "-q", "-b", "main")
    write("architecture.rules", "public api = shop.api\napi changes need a reason\nnew dependencies need a reason\n")
    write("src/main/java/shop/api/Pay.java", pay)
    write("pom.xml", "<project><dependencies></dependencies></project>\n")
    git("add", "-A")
    git("commit", "-q", "-m", "base")
    git("checkout", "-q", "-b", "feature")
    write("src/main/java/shop/api/Pay.java", pay.replace("int cents", "long cents"))
    write(
      "pom.xml",
      "<project><dependencies>\n<dependency><groupId>a</groupId><artifactId>b</artifactId></dependency>\n</dependencies></project>\n"
    )
    val project = Project.scan(root)
    val said = Firewall.of(root, project.files, project.peek).map(one =>
      one.file.getOrElse("") + " " + one.message.takeWhile(_ != '(')
    )
    assert(said.exists(_.startsWith("src/main/java/shop/api/Pay.java The public API changed")), said.mkString("\n"))
    assert(said.exists(_.startsWith("pom.xml A new library: a:b")), said.mkString("\n"))
    // A public file deleted as a whole takes its declarations away too.
    Files.delete(root.resolve("src/main/java/shop/api/Pay.java"))
    val gone = Project.scan(root)
    val after = Firewall.of(root, gone.files, gone.peek).map(one => one.file.getOrElse("") + " " + one.message)
    assert(after.exists(_.startsWith("src/main/java/shop/api/Pay.java")), after.mkString("\n"))
  }

  test("the marks of a change stand above its diff, for its files as they will be") {
    val root = Files.createTempDirectory("aivrelon-architecture-marks").toRealPath()
    Files.writeString(
      root.resolve("architecture.rules"),
      "layer web = shop.web\nlayer data = shop.data\nweb must not use data\nno cycles\nno blocking calls in reactive code\n"
    )
    val page = "package shop.web;\nimport shop.data.Dao;\nclass Page {}\n"
    val marks = Firewall.marks(root, Map("src/shop/web/Page.java" -> Some(page), "README.md" -> Some("words")))
    assertEquals(marks.map(one => one.file -> one.line), Vector(Some("src/shop/web/Page.java") -> 2))
    val text = Firewall.marked(marks)
    assert(text.startsWith("! architecture: src/shop/web/Page.java:2 web must not use data: shop.data.Dao"), text)
    assertEquals(Firewall.marked(Vector.empty), "")
    assertEquals(
      Firewall.marks(Files.createTempDirectory("aivrelon-no-rules"), Map("a.java" -> Some(page))),
      Vector.empty
    )
  }
