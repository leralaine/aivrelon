package forge

class FindInFilesTest extends munit.FunSuite:
  test("finds lines of several files, with and without capitals") {
    val files = Vector("a" -> "Total\n  total = total + 1\n", "b" -> "нет\nИТОГ итог\n")
    assertEquals(
      FindInFiles.search(files.iterator, "total", matchCase = false).map(hit => (hit.file, hit.line, hit.column)),
      Vector(("a", 1, 1), ("a", 2, 3))
    )
    assertEquals(FindInFiles.search(files.iterator, "Total", matchCase = true).size, 1)
    assertEquals(FindInFiles.search(files.iterator, "итог", matchCase = false), Vector(Hit("b", 2, 1, "ИТОГ итог")))
    assertEquals(FindInFiles.search(files.iterator, "", matchCase = false), Vector.empty)
  }

  test("replaces every place, taking the new text as written") {
    assertEquals(FindInFiles.replace("a.b A.B axb", "a.b", "$1\\", matchCase = false), ("$1\\ $1\\ axb", 2))
  }

  test("an emptied buffer is empty, and a file changed after the count is left alone") {
    import java.nio.file.Files
    val root = Files.createTempDirectory("aivrelon-replace").toRealPath()
    Files.writeString(root.resolve("A.java"), "needle\n")
    Files.writeString(root.resolve("B.java"), "\ufeffneedle\r\n")
    val project = Project.scan(root)
    val Vector(a, _) = project.files: @unchecked
    assertEquals(project.loaded(a), None)
    project.load(a)
    a.code = ""
    assertEquals(project.loaded(a), Some(""))
    val held = project.files.map(file => file -> project.loaded(file))
    val plan = Replacement.plan(project, held, "needle", "pin", matchCase = true)
    assertEquals((plan.changes.map(_.file.name), plan.places), (Vector("B.java"), 1))
    // Somebody else writes the file while the question is on the screen.
    Files.writeString(root.resolve("B.java"), "needle and more\n")
    assertEquals(Replacement.write(project, plan.changes).map(_._1.name), Vector("B.java"))
    assertEquals(Files.readString(root.resolve("B.java")), "needle and more\n")
    Files.writeString(root.resolve("B.java"), "\ufeffneedle\r\n")
    assertEquals(Replacement.write(project, plan.changes), Vector.empty)
    assertEquals(Files.readString(root.resolve("B.java")), "\ufeffpin\r\n")
  }

  test("results are grouped by file and the match is cut out of its line") {
    val hits =
      Vector(Hit("a/A.java", 1, 5, "int price;"), Hit("a/A.java", 3, 1, "price++"), Hit("B.java", 2, 3, "a price"))
    assertEquals(FindInFiles.files(hits), Vector("a/A.java" -> 2, "B.java" -> 1))
    assertEquals(FindInFiles.parts(hits.head, 5), ("int ", "price", ";"))
    assertEquals(FindInFiles.parts(hits(1), 0), ("", "", "price++"), "a structural match has no length")
    assertEquals(FindInFiles.parts(Hit("C", 1, 40, "short"), 3), ("short", "", ""))
  }
