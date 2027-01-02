package forge

import java.util.prefs.Preferences

/** Full test runs may go at once in several worktrees only because no test writes the preferences store of the system:
  * this suite fails at once when the option of `project.scala` is lost.
  */
class PreferencesIsolationTest extends munit.FunSuite:
  test("tests keep Java preferences in the memory of their JVM, not in the person's store") {
    assertEquals(sys.props.get("java.util.prefs.PreferencesFactory"), Some("forge.MemoryPreferencesFactory"))
    assert(Preferences.userRoot().isInstanceOf[MemoryPreferences], Preferences.userRoot().getClass.getName)
    assert(Preferences.systemRoot().isInstanceOf[MemoryPreferences], Preferences.systemRoot().getClass.getName)
    assert(Preferences.userRoot() ne Preferences.systemRoot())
  }

  test("a removed node made again under its name starts empty") {
    val name = "aivrelon-test-isolation-" + System.nanoTime()
    Preferences.userRoot().node(name).put("kept", "yes")
    Preferences.userRoot().node(name).removeNode()
    assert(!Preferences.userRoot().nodeExists(name))
    assertEquals(Preferences.userRoot().node(name).get("kept", "gone"), "gone")
  }
