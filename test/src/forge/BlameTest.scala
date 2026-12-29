package forge

import java.nio.file.Files

class BlameTest extends munit.FunSuite:
  test("every line gets its author, a changed one is not committed") {
    val root = Files.createTempDirectory("aivrelon-blame-").toRealPath()
    val vc = VersionControl(root, Vcs.Git)
    vc.init()
    List(
      "user.name" -> "Test",
      "user.email" -> "test@example.invalid",
      "commit.gpgsign" -> "false",
      "core.hooksPath" -> root.resolve("no-hooks").toString
    )
      .foreach((key, value) => vc.invoke("config", key, value))
    val file = root.resolve("a.txt")
    Files.writeString(file, "one\ntwo\n")
    vc.invoke("add", "a.txt")
    vc.commit("first")
    val found = Blame.of(file, "one\nchanged\n")
    assertEquals(found.map(_.committed), Vector(true, false))
    assertEquals(found.head.author -> found.head.title, "Test" -> "first")
    assert(found.head.short.endsWith("Test"), found.head.short)
  }
