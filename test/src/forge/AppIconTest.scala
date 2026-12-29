package forge

import javafx.scene.paint.Color

class AppIconTest extends munit.FunSuite:
  private def colors(look: AppIcon.Look): Set[Int] =
    val image = AppIcon.draw(128, look)
    (for x <- 0 until 128; y <- 0 until 128; c = image.getRGB(x, y) if (c >>> 24) == 255 yield c).groupBy(identity)
      .collect { case (color, points) if points.size > 40 => color }.toSet
  private def tokens(name: String) =
    Theme.Tokens(Theme.palettes(name), Theme.palettes(name).accent.getOrElse("#9b8afb"), .75, 1)

  test("A flat icon has only three plain colours and depth adds shading"):
    assertEquals(colors(AppIcon.violet).size, 3)
    assertNotEquals(colors(AppIcon.violet.copy(depth = 1)), colors(AppIcon.violet))

  test("Corners are transparent at every depth"):
    for depth <- Seq(0.0, .5, 1.0) do
      val image = AppIcon.draw(64, AppIcon.violet.copy(depth = depth))
      assertEquals(image.getRGB(0, 0) >>> 24, 0)
      assertEquals(image.getRGB(7, 7) >>> 24, 0)

  test("Muted icons lose colour"):
    def saturation(vivid: Double) =
      Color.web(f"#${AppIcon.draw(64, AppIcon.violet.copy(vivid = vivid)).getRGB(32, 9) & 0xffffff}%06x").getSaturation
    assert(saturation(0) < saturation(.5))
    assert(saturation(.5) < saturation(1))

  test("The ribbon stays visible in every theme and follows it"):
    val looks = Theme.palettes.map((name, palette) => name -> AppIcon.look(Some(tokens(name)), palette.light, 1, 0))
    looks.foreach((name, look) => assert(Theme.contrast(look.tile, look.mark) >= 3, name))
    assertEquals(looks.values.map(_.tile).toSet.size, looks.size)
    assertEquals(AppIcon.look(None, light = false, 1, 0), AppIcon.violet)
