package forge

class StylesheetTest extends munit.FunSuite:
  test("each system gets letters of one width that it has") {
    val css = ".code { -fx-font-family: \"Menlo\"; }"
    assertEquals(Stylesheet.forSystem(css, mac = true, windows = false), css)
    assert(Stylesheet.forSystem(css, mac = false, windows = true).contains("\"Consolas\""))
    assert(Stylesheet.forSystem(css, mac = false, windows = false).contains("\"Monospaced\""))
  }
