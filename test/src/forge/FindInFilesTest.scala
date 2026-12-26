package forge

class FindInFilesTest extends munit.FunSuite:
  test("finds lines of several files, with and without capitals") {
    val files = Vector("a" -> "Total\n  total = total + 1\n", "b" -> "нет\nИТОГ итог\n")
    assertEquals(FindInFiles.search(files.iterator, "total", matchCase = false).map(hit => (hit.file, hit.line, hit.column)), Vector(("a", 1, 1), ("a", 2, 3)))
    assertEquals(FindInFiles.search(files.iterator, "Total", matchCase = true).size, 1)
    assertEquals(FindInFiles.search(files.iterator, "итог", matchCase = false), Vector(Hit("b", 2, 1, "ИТОГ итог")))
    assertEquals(FindInFiles.search(files.iterator, "", matchCase = false), Vector.empty)
  }

  test("replaces every place, taking the new text as written") {
    assertEquals(FindInFiles.replace("a.b A.B axb", "a.b", "$1\\", matchCase = false), ("$1\\ $1\\ axb", 2))
  }
