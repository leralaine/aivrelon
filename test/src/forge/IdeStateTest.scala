package forge

import java.util.prefs.Preferences

/** The settings of the window are kept and read back without a window. */
class IdeStateTest extends munit.FunSuite:
  private def node(name: String) =
    val found = Preferences.userRoot().node("aivrelon-test-state-" + name + "-" + ProcessHandle.current.pid)
    found.clear()
    found

  test("what is kept is read back, with the theme the person made") {
    val preferences = node("round")
    val kept = IdeState()
    kept.theme.set("Custom")
    kept.accent.set("Green")
    kept.fontSize.set("15")
    kept.glass.set(40)
    kept.autoImports.set(false)
    kept.starClasses.set(7)
    kept.aiTerminalAccess.set(false)
    val made = ThemeDefinition("mine", "Mine", "dark", "#101218", "#181b24", "#f4f5f7", "#a9afbd", "#c6f45d", "#11141c")
    kept.save(preferences, Some(made))
    val read = IdeState()
    assertEquals(read.load(preferences), Some(made))
    assertEquals(
      (read.theme.get(), read.accent.get(), read.fontSize.get(), read.glass.get()),
      ("Custom", "Green", "15", 40)
    )
    assertEquals((read.autoImports.get(), read.starClasses.get(), read.aiTerminalAccess.get()), (false, 7, false))
    preferences.removeNode()
  }

  test("a made theme that is gone falls back to Graphite, and a first start gets the simple view without AI") {
    val gone = node("gone")
    Settings.aivrelonDesign(gone) = true
    Settings.theme(gone) = "Custom"
    val state = IdeState()
    assertEquals(state.load(gone), None)
    assertEquals(state.theme.get(), "Graphite")
    gone.removeNode()
    val fresh = node("fresh")
    val first = IdeState()
    first.load(fresh)
    assertEquals(first.aiEnabled.get(), false)
    assertEquals(Settings.setupAsked(fresh), "no")
    fresh.removeNode()
  }
