package forge

/** Window sizes for screens of every kind (aivrelon-137). */
class WindowSizeTest extends munit.FunSuite:
  private val screens = Vector(
    "1024×600 netbook" -> (1024.0, 576.0),
    "1920×1080 at 150 %" -> (1280.0, 680.0),
    "1366×768 (16:9)" -> (1366.0, 728.0),
    "1440×900 Mac (16:10)" -> (1440.0, 875.0),
    "1920×1080 (16:9)" -> (1920.0, 1040.0),
    "2560×1080 (21:9)" -> (2560.0, 1040.0),
    "3440×1440 (21:9)" -> (3440.0, 1400.0),
    "1080×1920 upright" -> (1080.0, 1880.0)
  )

  test("the main window is never larger than the screen, its least size neither") {
    for (name, (width, height)) <- screens; linux <- Seq(false, true) do
      val (leastWidth, leastHeight) = WindowSize.least(width, height, linux)
      val (firstWidth, firstHeight) = WindowSize.first(width, height, linux)
      assert(leastWidth <= width && leastHeight <= height, s"$name: least $leastWidth×$leastHeight")
      assert(firstWidth <= width && firstHeight <= height, s"$name: first $firstWidth×$firstHeight")
      assert(firstWidth >= leastWidth && firstHeight >= leastHeight, s"$name: first under the least")
  }

  test("a large screen gives a large window, a usual one the size of before") {
    assertEquals(WindowSize.first(1440, 875, false), (1400.0, 837.0))
    assertEquals(WindowSize.first(1920, 1040, false), (1536.0, 920.0))
    val (wide, _) = WindowSize.first(3440, 1400, false)
    assert(wide >= 2700, s"a 21:9 screen of 3440 opens $wide wide")
  }

  test("a dialog keeps to the screen") {
    assertEquals(WindowSize.dialog(1200, 900, 1024, 576), (984.0, 496.0))
    assertEquals(WindowSize.dialog(700, 500, 1920, 1040), (700.0, 500.0))
  }
