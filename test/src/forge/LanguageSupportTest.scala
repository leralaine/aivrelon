package forge

/** Every language has its support, and what it says is what the readers, the imports and the settings do. */
class LanguageSupportTest extends munit.FunSuite:
  test("every language has exactly one entry") {
    assertEquals(LanguageSupport.all.map(_.language).sortBy(_.ordinal), Language.values.toVector)
  }

  test("comments, imports and the debugger follow the entry") {
    assert(Lexer.read(Language.Kotlin, "/* a /* b */ c */ x").head.to > 12, "Kotlin nests comments")
    assertEquals(Lexer.read(Language.Java, "/* a /* b */ c */ x").head.to, 12)
    assert(Lexer.read(Language.Python, "// not a comment").forall(!_.comment))
    assert(LanguageSupport.of(Language.Rust).imports("pub(crate) use std::io;"))
    assert(!LanguageSupport.of(Language.Json).imports("import x"))
    assertEquals(
      Language.values.toVector.filter(LanguageSupport.of(_).debugger).map(_.title),
      Vector("Java", "Kotlin", "Scala", "Python", "JavaScript", "TypeScript")
    )
    assertEquals(Abilities.of(Language.Go), "Colours · completion of words · run · no debugger")
  }
