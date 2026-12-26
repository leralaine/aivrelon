package forge

import java.nio.file.Path
import java.util.prefs.Preferences

class PlacesTest extends munit.FunSuite:
  private val node = Preferences.userRoot().node("aivrelon-test-places-" + System.nanoTime())
  override def afterAll(): Unit = node.removeNode()

  test("recent files come newest first, without the one in front") {
    val places = Places(node)
    Vector("a", "b", "c", "a").foreach(places.opened)
    assertEquals(places.recent("a"), Vector("c", "b"))
  }

  test("a bookmark is set, kept and taken away") {
    val project = Path.of("/project")
    assert(Places(node).toggle(project, Bookmark("src/b.py", 7)))
    assert(Places(node).toggle(project, Bookmark("a.py", 3)))
    assertEquals(Places(node).bookmarks(project), Vector(Bookmark("a.py", 3), Bookmark("src/b.py", 7)))
    assert(!Places(node).toggle(project, Bookmark("a.py", 3)))
    assertEquals(Places(node).bookmarks(project), Vector(Bookmark("src/b.py", 7)))
    assertEquals(Places(node).bookmarks(Path.of("/other")), Vector.empty)
  }
