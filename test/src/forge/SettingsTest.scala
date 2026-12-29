package forge

import java.util.prefs.Preferences

/** Settings keep the keys people already have, and a renamed key still gives what was chosen under its old name. */
class SettingsTest extends munit.FunSuite:
  private val node = Preferences.userRoot().node("aivrelon-test-settings-" + ProcessHandle.current.pid)
  override def afterAll(): Unit = { node.removeNode(); Preferences.userRoot().flush() }

  test("every fixed key is used once and keeps its old name") {
    assertEquals(Settings.keys.distinct.size, Settings.keys.size)
    assert(Settings.keys.contains("theme") && Settings.keys.contains("imports.star.static"))
    assertEquals(Settings.language("Kotlin").key, "lang.Kotlin")
    assertEquals(Settings.aiPath("claude").key, "ai.path.claude")
  }

  test("a value is read with its default, written, and read back in its type") {
    assertEquals(Settings.glass(node), 75)
    Settings.glass(node) = 40
    assertEquals(Settings.glass(node), 40)
    assertEquals(node.getInt("glass", 0), 40)
    assertEquals(Settings.completeAuto(node), true)
    Settings.completeAuto(node) = false
    assertEquals(node.get("complete.auto", ""), "false")
  }

  test("a renamed key gives the old choice until the new one is written") {
    assertEquals(Settings.aivrelonDesign(node), false)
    node.putBoolean("lumaDesign", true)
    assertEquals(Settings.aivrelonDesign(node), true)
    Settings.aivrelonDesign(node) = false
    assertEquals(Settings.aivrelonDesign(node), false)
  }
