package forge

import javafx.scene.paint.Color

class ThemeTest extends munit.FunSuite:
  private val levels = Vector(0.0, .25, .5, .75, 1.0)
  for (name, palette) <- Theme.palettes.toVector.sortBy(_._1) do
    test(s"$name stays readable at every glass and strength level") {
      for glass <- levels; strength <- levels; (accent, hex) <- Theme.accents do
        val t = Theme.Tokens(palette, hex, glass, strength)
        val at = s"$name $accent glass=$glass strength=$strength"
        t.stops.map(Theme.over(t.panel, _)).foreach { surface =>
          assert(Theme.contrast(t.text, surface) >= 4.5, s"text $at ${Theme.contrast(t.text, surface)}")
          assert(Theme.contrast(t.muted, surface) >= 3, s"muted $at ${Theme.contrast(t.muted, surface)}")
        }
        // The list of sections of Settings: a panel over the window, its words soft, the chosen one on the selection.
        for stop <- t.backgrounds do
          val side = Theme.over(t.panel, stop)
          val soft = Theme.contrast(t.soft, side)
          val chosen = Theme.contrast(t.text, Theme.over(t.selection, side))
          assert(soft >= 4.5, f"soft words on a side panel $at $soft%.2f")
          assert(chosen >= 4.5, f"the chosen row $at $chosen%.2f")
          assert(t.selection.getOpacity >= .12, s"the chosen row is still seen $at ${t.selection.getOpacity}")
        assert(Theme.contrast(t.onAccent, t.accentStrong) >= 4.5, s"button $at")
        if palette.light then
          t.backgrounds.foreach(surface =>
            assert(Theme.contrast(t.text, surface) >= 4.5, s"text on the window $at ${Theme.contrast(t.text, surface)}")
          )
        val danger =
          "-forge-danger: ([^;]+);".r.findFirstMatchIn(t.variables).map(found => Color.web(found.group(1))).get
        t.surfaces.foreach(surface =>
          assert(Theme.contrast(danger, surface) >= 4.5, s"a warning $at ${Theme.contrast(danger, surface)}")
        )
        t.surfaces.foreach(surface =>
          assert(Theme.contrast(t.accentText, surface) >= 4.5, s"link $at ${Theme.contrast(t.accentText, surface)}")
        )
        t.consoleSurfaces.foreach(surface =>
          assert(
            Theme.contrast(t.consoleText, surface) >= 4.5,
            s"terminal $at ${Theme.contrast(t.consoleText, surface)}"
          )
        )
        assert(Theme.contrast(t.codeText, t.code) >= 7, s"code $at")
    }
  test("strength fades colour without changing brightness") {
    val c = Color.web("#8368aa")
    val faded = Theme.fade(c, .1)
    assert(faded.getSaturation < c.getSaturation * .3)
    assertEqualsDouble(Theme.luminance(faded), Theme.luminance(c), .02)
  }
  test("zero glass is nearly opaque and full glass is translucent") {
    def panel(g: Double) = Theme.Tokens(Theme.palettes("Graphite"), "#9b8afb", g, 1).panel.getOpacity
    assert(panel(0) > .9)
    assert(panel(1) < .4)
    assert(levels.map(panel).sliding(2).forall(p => p(0) > p(1)))
  }

class LinuxThemeTest extends munit.FunSuite:
  test("the desktop says dark or light") {
    assertEquals(SystemTheme.portalSays("(<<uint32 1>>,)"), Some(true))
    assertEquals(SystemTheme.portalSays("(<<uint32 2>>,)"), Some(false))
    assertEquals(SystemTheme.portalSays("(<<uint32 0>>,)"), None)
  }
  test("the icon of the menu is only touched after a change") {
    val home = java.nio.file.Files.createTempDirectory("aivrelon-home")
    val look = AppIcon.look(None, false, 1, 0)
    val file = home.resolve(".local/share/icons/hicolor/512x512/apps/aivrelon.png")
    AppIcon.keepInMenu(look, false, home)
    assert(!java.nio.file.Files.exists(file))
    AppIcon.keepInMenu(look, true, home)
    assert(java.nio.file.Files.size(file) > 1000)
  }
