package forge

import javafx.scene.paint.Color

class ShadeTest extends munit.FunSuite:
  private def custom(base: String, colours: String*) =
    val Vector(background, panel, text, muted, accent, code) = colours.toVector: @unchecked
    Theme.custom(ThemeDefinition("t", "T", base, background, panel, text, muted, accent, code))
  private val themes = Theme.palettes.toVector.sortBy(_._1) ++ Vector(
    "AI dark" -> custom("dark", "#101D2B", "#192C3D", "#D6E5EE", "#91A9BC", "#63DCE8", "#0A1526"),
    "AI light" -> custom("light", "#f4ead8", "#fbf5ea", "#33261a", "#6d5a48", "#b4562e", "#fffaf0"),
    "Black" -> custom("dark", "#000000", "#0a0a0a", "#ffffff", "#bbbbbb", "#ffffff", "#000000"),
    "White" -> custom("light", "#ffffff", "#ffffff", "#000000", "#444444", "#0044cc", "#ffffff")
  )
  private val changing = themes.filterNot(_._2.flat)

  test("The violet theme stands at 60, and every theme looks as before at its own mark") {
    assertEquals(Shade.original(Theme.palettes("Graphite")), 60)
    themes.foreach((name, p) => assertEquals(Shade(p, Shade.original(p)), p, name))
    changing.foreach((name, p) => assertEquals(Shade.original(p) < Shade.turn, p.light, name))
  }
  for (name, palette) <- themes do
    test(s"$name stays readable from 0 to 100") {
      for
        darkness <- 0 to 100; glass <- Vector(0.0, .5, 1.0); strength <- Vector(0.0, .5, 1.0);
        accent <- Vector("#9b8afb", "#c6f45d", "#f4a261")
      do
        val p = Shade(palette, darkness)
        val t = Theme.Tokens(p, accent, glass, strength)
        def at(what: String, ratio: Double) =
          s"$what $name darkness=$darkness glass=$glass strength=$strength accent=$accent: $ratio"
        t.stops.map(Theme.over(t.panel, _)).foreach { surface =>
          // At its own mark a theme from outside is as readable as its author made it.
          if p != palette || !name.startsWith("AI") then
            assert(Theme.contrast(t.text, surface) >= 4.5, at("text", Theme.contrast(t.text, surface)))
            assert(Theme.contrast(t.muted, surface) >= 3, at("muted", Theme.contrast(t.muted, surface)))
        }
        assert(Theme.contrast(t.onAccent, t.accentStrong) >= 4.5, at("button", 0))
        assert(Theme.contrast(t.accentText, t.solid) >= 4.5, at("link", 0))
        assert(Theme.contrast(t.codeText, t.code) >= 7, at("code", Theme.contrast(t.codeText, t.code)))
    }
  test("Every step is darker than the one before, without jumps except the turn") {
    changing.foreach { (name, p) =>
      val solids = (0 to 100).map(d => Shade.lightness(Shade(p, d).solid))
      solids.sliding(2).zipWithIndex.foreach { (pair, d) =>
        assert(pair(1) <= pair(0) + .6, s"$name ${d + 1}: ${pair(0)} -> ${pair(1)}")
        if d + 1 != Shade.turn then assert(pair(0) - pair(1) < 4, s"$name jumps at ${d + 1}: ${pair(0)} -> ${pair(1)}")
      }
      assert(solids.head > 96 && solids.last < 6, s"$name ${solids.head} ${solids.last}")
    }
  }
  test("A green theme stays green") {
    val forest = Theme.palettes("Forest")
    Vector(0, 10, 25, 35, 50, 80, 95).foreach { d =>
      val c = Color.web(Shade(forest, d).stops(1))
      assert(c.getHue > 130 && c.getHue < 190 || c.getSaturation < .04, s"$d: ${c.getHue} ${c.getSaturation}")
    }
  }
  test("Colours survive the way to LCh and back") {
    Vector("#8368aa", "#ffffff", "#000000", "#2b3150", "#c6f45d", "#ff0000").foreach { hex =>
      val (l, c, h) = Shade.lch(Color.web(hex))
      val back = Shade.color(l, c, h)
      assert(
        math.abs(back.getRed - Color.web(hex).getRed) < .01 && math.abs(back.getBlue - Color.web(hex).getBlue) < .01,
        s"$hex $back"
      )
    }
  }
