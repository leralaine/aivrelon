package forge

import java.nio.file.{Files, Path}
import java.util.UUID
import java.util.prefs.Preferences
import munit.FunSuite

class SessionMemoryTest extends FunSuite:
  private def node(): Preferences = Preferences.userRoot().node("aivrelon-test-" + UUID.randomUUID())
  private def folder(): Path = Files.createTempDirectory("aivrelon-session-")

  test("A saved project comes back with its tabs and the one in front") {
    val prefs = node()
    val dir = folder()
    SessionMemory(prefs).save(Some(dir), Vector("src/Main.java", "README.md"), Some("README.md"))
    assertEquals(
      SessionMemory(prefs).load,
      Some(SavedSession(dir, Vector("src/Main.java", "README.md"), Some("README.md")))
    )
  }

  test("Demo open last means nothing is restored") {
    val prefs = node()
    val dir = folder()
    SessionMemory(prefs).save(Some(dir), Vector("a.txt"), Some("a.txt"))
    SessionMemory(prefs).save(None, Vector.empty, None)
    assertEquals(SessionMemory(prefs).load, None)
  }

  test("A folder that no longer exists is not restored") {
    val prefs = node()
    val dir = folder()
    SessionMemory(prefs).save(Some(dir), Vector("a.txt"), None)
    Files.delete(dir)
    assertEquals(SessionMemory(prefs).load, None)
  }

  test("No tab in front is kept as no tab in front") {
    val prefs = node()
    val dir = folder()
    SessionMemory(prefs).save(Some(dir), Vector.empty, None)
    assertEquals(SessionMemory(prefs).load, Some(SavedSession(dir, Vector.empty, None)))
  }

class NewWindowTest extends FunSuite:
  test("The main class is the first word of sun.java.command") {
    assertEquals(NewWindow.mainClassOf("forge.Main --check-plugin x"), Some("forge.Main"))
    assertEquals(NewWindow.mainClassOf("forge.Main"), Some("forge.Main"))
  }

  test("A jar run and an empty command give no class to repeat") {
    assertEquals(NewWindow.mainClassOf("aivrelon.jar"), None)
    assertEquals(NewWindow.mainClassOf(""), None)
  }

  test("The command keeps the JVM options and the class path, then the main class and the folder") {
    assertEquals(
      NewWindow.command(
        "java",
        Seq("-Dx=1", "--enable-native-access=ALL-UNNAMED"),
        "a.jar;b.jar",
        "forge.Main",
        "C:/p"
      ),
      Seq("java", "-Dx=1", "--enable-native-access=ALL-UNNAMED", "-cp", "a.jar;b.jar", "forge.Main", "C:/p")
    )
  }

  test("A new window gets the file and the line to open, and reads them back") {
    val file = java.nio.file.Path.of("/p/src/app.txt")
    val more = NewWindow.at(file, Some(12))
    assertEquals(NewWindow.command("java", Nil, "a.jar", "forge.Main", "/p", more).takeRight(3), Seq("/p") ++ more)
    assertEquals(NewWindow.at(Seq("/p") ++ more), Some(file -> Some(12)))
    assertEquals(NewWindow.at(Seq("/p") ++ NewWindow.at(file, None)), Some(file -> None))
    assertEquals(NewWindow.at(Seq("/p", "--line=3")), None)
  }

  test("Each project keeps its own tabs, whatever another window saved after it") {
    val prefs = java.util.prefs.Preferences.userRoot().node("aivrelon-test-" + System.nanoTime())
    try
      val (one, two) = (java.nio.file.Files.createTempDirectory("one"), java.nio.file.Files.createTempDirectory("two"))
      SessionMemory(prefs).save(Some(one), Vector("a"), Some("a"))
      SessionMemory(prefs).save(Some(two), Vector("b", "x" * 9000), None)
      assertEquals(SessionMemory(prefs).of(one), Some(SavedSession(one, Vector("a"), Some("a"))))
      assertEquals(SessionMemory(prefs).of(two).map(_.files), Some(Vector("b")))
      assertEquals(SessionMemory(prefs).load.map(_.project), Some(two))
    finally prefs.removeNode()
  }
