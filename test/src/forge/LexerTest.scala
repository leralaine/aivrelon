package forge

class LexerTest extends munit.FunSuite:
  private def code(language: Language, text: String) =
    Lexer.mask(text, Lexer.read(language, text)).replaceAll(" +", " ").trim
  private def problems(language: Language, text: String) = DiagnosticsEngine.analyze(text, language).map(_.message)

  test("each language has its own comments and strings") {
    assertEquals(code(Language.Java, "a(\"//(\"); // )"), "a( );")
    assertEquals(code(Language.Python, "a // 2 # )\n"), "a // 2")
    assertEquals(code(Language.Scala, "/* a /* b */ ( */ x"), "x")
    assertEquals(code(Language.Java, "/* a /* b */ x"), "x")
    assertEquals(code(Language.Rust, "fn f<'a>(x: &'a str) { r#\"\"(\"# }"), "fn f<'a>(x: &'a str) { }")
    assertEquals(code(Language.Cpp, "auto s = R\"x(\"()\")x\"; int n = 1'000'000;"), "auto s = ; int n = 1'000'000;")
    assertEquals(code(Language.Go, "s := `a\n(` + 'b'").replace("\n", ""), "s :=  +")
  }

  test("strings that are not closed are found, and others are not made up") {
    assertEquals(problems(Language.CSharp, "var p = @\"C:\\\"; var q = @\"a \"\"b\"\"\n c\";"), Vector.empty)
    assertEquals(problems(Language.Python, "x = 'open\n"), Vector("Unclosed string"))
    assertEquals(problems(Language.Scala, "val a = \"\"\"never (\n"), Vector("Unclosed string"))
    assertEquals(problems(Language.Rust, "fn f<'a>() {}\n"), Vector.empty)
    assertEquals(problems(Language.Text, "// (\n"), Vector("Unclosed bracket '('"))
  }

  test("an unclosed raw string is closed with its own end, at the end of the text") {
    def fixed(language: Language, text: String) =
      DiagnosticsEngine.analyze(text, language).find(_.message == "Unclosed string").flatMap(_.fixedCode)
    assertEquals(fixed(Language.Rust, "let s = r#\"abc\nmore\n"), Some("let s = r#\"abc\nmore\n\"#"))
    assertEquals(fixed(Language.Cpp, "auto s = R\"x(abc\n"), Some("auto s = R\"x(abc\n)x\""))
    assertEquals(fixed(Language.Go, "s := `abc\n"), Some("s := `abc\n`"))
    assertEquals(fixed(Language.Java, "String s = \"abc;\nint x;\n"), Some("String s = \"abc;\"\nint x;\n"))
  }
