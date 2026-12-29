package forge

import Conflicts.Part

class ConflictsTest extends munit.FunSuite:
  private val text =
    "a\n<<<<<<< HEAD\nmine\n=======\ntheirs\n>>>>>>> feature\nb\n<<<<<<< HEAD\n||||||| base\nold\n=======\nnew\n>>>>>>> feature\n"

  test("reads the differences and puts the choice in their place") {
    val parts = Conflicts.read(text).get
    assertEquals(
      parts,
      Vector(
        Part.Same("a\n"),
        Part.Differ("mine\n", "theirs\n", None),
        Part.Same("b\n"),
        Part.Differ("", "new\n", Some("old\n"))
      )
    )
    assertEquals(Conflicts.join(parts, Vector("mine\ntheirs\n", "")), "a\nmine\ntheirs\nb\n")
    assertEquals(Conflicts.join(parts, Vector("typed", "new\n")), "a\ntyped\nb\nnew\n")
  }

  test("a file without conflicts or with a missing mark is left alone") {
    assertEquals(Conflicts.read("a\n=======\nb\n"), None)
    assertEquals(Conflicts.read("<<<<<<< HEAD\nmine\n=======\n"), None)
    assertEquals(Conflicts.read(""), None)
  }
