package forge

class DuplicatesTest extends munit.FunSuite:
  private val piece = (1 to 8).map(n => s"  total += price($n);").mkString("\n")

  test("a repeated piece is found once, as long as it is, with its places") {
    val one = "class A {\n  // about\n" + piece + "\n}\n"
    val two = "import x.y;\nclass B {\n  int first;\n\n" + piece.replace("\n", "\n\n") + "\n  int last;\n}\n"
    val found = Duplicates.find(Vector("A.java" -> one, "B.java" -> two))
    assertEquals(
      found,
      Vector(Duplicates.Group(8, Vector(Duplicates.Place("A.java", 2, 9), Duplicates.Place("B.java", 4, 18))))
    )
    assertEquals(Duplicates.find(Vector("A.java" -> one)), Vector.empty)
    assertEquals(Duplicates.find(Vector("A.java" -> (piece + "\nx();\n" + piece))).map(_.places.size), Vector(2))
  }
