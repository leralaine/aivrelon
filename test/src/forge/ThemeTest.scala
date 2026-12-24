package forge

import javafx.scene.paint.Color

class ThemeTest extends munit.FunSuite:
  private val levels = Vector(0.0,.25,.5,.75,1.0)
  for (name,palette) <- Theme.palettes.toVector.sortBy(_._1) do
    test(s"$name stays readable at every glass and strength level") {
      for glass <- levels; strength <- levels; (accent,hex) <- Theme.accents do
        val t = Theme.Tokens(palette,hex,glass,strength)
        val at = s"$name $accent glass=$glass strength=$strength"
        t.stops.map(Theme.over(t.panel,_)).foreach { surface =>
          assert(Theme.contrast(t.text,surface) >= 4.5,s"text $at ${Theme.contrast(t.text,surface)}")
          assert(Theme.contrast(t.muted,surface) >= 3,s"muted $at ${Theme.contrast(t.muted,surface)}")
        }
        assert(Theme.contrast(t.onAccent,t.accentStrong) >= 4.5,s"button $at")
        assert(Theme.contrast(t.accentText,t.solid) >= 4.5,s"link $at")
        assert(Theme.contrast(t.codeText,t.code) >= 7,s"code $at")
    }
  test("strength fades colour without changing brightness") {
    val c = Color.web("#8368aa")
    val faded = Theme.fade(c,.1)
    assert(faded.getSaturation < c.getSaturation * .3)
    assertEqualsDouble(Theme.luminance(faded),Theme.luminance(c),.02)
  }
  test("zero glass is nearly opaque and full glass is translucent") {
    def panel(g: Double) = Theme.Tokens(Theme.palettes("Graphite"),"#9b8afb",g,1).panel.getOpacity
    assert(panel(0) > .9)
    assert(panel(1) < .4)
    assert(levels.map(panel).sliding(2).forall(p => p(0) > p(1)))
  }
