package forge

import java.nio.file.Files

/** The points of the comparison with IntelliJ IDEA of 27.12.2026. */
class ReportTest extends munit.FunSuite:
  private def source(text: String) = Analyzer.Source("src/Main.java", Language.Java, text)

  private val sample = source("""import java.util.List;
import java.util.Map;

public class Main {
  static int Count_items(Order order) { return 0; }
  private void helper() {}
  public static void main(String[] args) {
    int total = 0;
    String unused = "x";
    String name = null;
    System.out.println(name.length());
    Map<String, String> map = null;
    if (map != null) map.size();
    String other = null;
    other = "y";
    other.length();
    String last = null;
    if (args.length > 0) last = args[0];
    last.length();
  }
}
""")

  test("a call on null and names that nothing uses, and no more") {
    val found = JavaCode.problems(Vector(sample)).map(item => item.line -> item.message.takeWhile(_ != ',')).sorted
    assertEquals(
      found,
      Vector(
        1 -> "The import of 'List' is never used",
        5 -> "The method 'Count_items' is never used",
        6 -> "The method 'helper' is never used",
        8 -> "The variable 'total' is never used",
        9 -> "The variable 'unused' is never used",
        11 -> "'name' is null here"
      )
    )
    assert(found.forall((_, message) =>
      Inspections.rules.exists(_.message.findFirstIn(message + " is null here").nonEmpty)
    ))
    val checked = source("class A { void f(String name) { String x = null; if (name != null) name.length(); } }")
    assertEquals(JavaCode.problems(Vector(checked)).filter(_.message.contains("null here")), Vector.empty)
  }

  test("classes and methods are found by name, and the outline shows them") {
    val found = JavaCode.symbols(Vector(sample)).filter(_.name == "Count_items")
    assertEquals(found.map(symbol => (symbol.label, symbol.line)), Vector(("Main.Count_items(Order)", 4)))
    assertEquals(
      Outline.of("Main.java", sample.text),
      Vector("Main" -> 3, "Count_items(Order)" -> 4, "helper()" -> 5, "main(String[])" -> 6)
    )
  }

  test("a project chooses what each rule says") {
    val preferences =
      java.util.prefs.Preferences.userRoot().node("aivrelon-test-inspections-" + java.util.UUID.randomUUID())
    try
      val profile = Inspections.Profile(preferences)
      val found = Analyzer.find(Vector(sample))
      val nothing = found.filter(item => Inspections.of(item).exists(_.id == "null"))
      assertEquals(nothing.size, 1)
      assert(nothing.forall(Inspections.stopsRun) &&
        found.filter(_.message.contains("never used")).forall(!Inspections.stopsRun(_)))
      profile.set("null", Inspections.Level.Off)
      assert(!profile.apply(found).exists(_.message.contains("is null here")))
      profile.set("null", Inspections.Level.Hint)
      assert(profile.apply(found).exists(item => item.message.startsWith("Hint: ") && !Inspections.stopsRun(item)))
    finally preferences.removeNode()
  }

  test("the .editorconfig files that speak about a file, and code colours of their own") {
    val root = Files.createTempDirectory("aivrelon-rules")
    Files.writeString(root.resolve(".editorconfig"), "root = true\n[*]\nindent_size = 4\n")
    Files.createDirectories(root.resolve("src"))
    Files.writeString(root.resolve("src/.editorconfig"), "[*.java]\nindent_size = 2\n")
    assertEquals(
      EditorConfig.sources(root.resolve("src/A.java")),
      Vector(root.resolve("src/.editorconfig"), root.resolve(".editorconfig")).map(_.toAbsolutePath)
    )
    assertEquals(CodeColours.of(CodeColours.fromTheme, light = false), Map.empty[String, String])
    CodeColours.names.tail.foreach(name => assertEquals(CodeColours.of(name, light = true).size, 6))
  }
