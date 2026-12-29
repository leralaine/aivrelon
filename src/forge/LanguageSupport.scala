package forge

/** What aivrelon knows and does for one language, in one place: how its comments are written, what a line of an import
  * looks like, whether a debugger can hold it at a line and what the settings promise for it. A new language is added
  * here and in `Language`; the readers, the imports and the settings ask this registry instead of naming languages.
  */
final case class LanguageSupport(
  language: Language,
  /** `//` and `/* */`. */
  slashComments: Boolean,
  /** A block comment may hold another one. */
  nestedComments: Boolean,
  /** Whether a line, without its spaces, starts the imports of a file. */
  imports: String => Boolean,
  debugger: Boolean,
  abilities: String
)

object LanguageSupport:
  private val jvmImport = (text: String) => text.matches("(@\\w+\\s+)?import\\s.*")
  private val none = (_: String) => false
  private val usual = "Colours · completion of words · run · no debugger"

  private val known: Vector[LanguageSupport] = Vector(
    LanguageSupport(Language.Swift, true, true, jvmImport, false, usual),
    LanguageSupport(
      Language.Cpp,
      true,
      false,
      text => text.matches("#\\s*(include|import)\\b.*") || text.matches("import\\s+[<\"\\w].*;"),
      false,
      usual
    ),
    LanguageSupport(
      Language.Java,
      true,
      false,
      jvmImport,
      true,
      "Run · debug · tests · coverage · exact hints with a server you install"
    ),
    LanguageSupport(
      Language.Kotlin,
      true,
      true,
      jvmImport,
      true,
      "Run · debug · tests · coverage · exact hints with a server you install"
    ),
    LanguageSupport(
      Language.Scala,
      true,
      true,
      jvmImport,
      true,
      "Run · debug · worksheet · errors of the compiler with scala-cli or sbt"
    ),
    LanguageSupport(Language.Go, true, false, text => text.matches("import\\s*[(\"\\w._].*"), false, usual),
    LanguageSupport(
      Language.Rust,
      true,
      true,
      text => text.matches("(pub(\\([a-z]+\\))?\\s+)?(use|extern crate)\\s.*"),
      false,
      usual
    ),
    LanguageSupport(
      Language.Python,
      false,
      false,
      text => text.matches("(import|from)\\s.*"),
      true,
      "Run · debug · tests · coverage · exact errors with tools you install"
    ),
    LanguageSupport(
      Language.CSharp,
      true,
      false,
      text => CSharp.isUsing(text),
      false,
      "Run · tests · exact hints with a server you install · no debugger"
    ),
    LanguageSupport(
      Language.JavaScript,
      true,
      false,
      text => text.matches("import\\b\\s*[\\w$*{\"'].*"),
      true,
      "Run · debug with Node.js · tests · hints from TypeScript"
    ),
    LanguageSupport(
      Language.TypeScript,
      true,
      false,
      text => text.matches("import\\b\\s*[\\w$*{\"'].*"),
      true,
      "Run · debug with Node.js · tests · exact hints from TypeScript"
    ),
    LanguageSupport(Language.Html, false, false, none, false, "Colours and completion of words · nothing to run"),
    LanguageSupport(Language.Css, false, false, none, false, "Colours and completion of words · nothing to run"),
    LanguageSupport(Language.Json, false, false, none, false, "Colours and completion of words · nothing to run"),
    LanguageSupport(Language.Text, false, false, none, false, "Plain text")
  )
  private val byLanguage: Map[Language, LanguageSupport] = known.map(one => one.language -> one).toMap

  def of(language: Language): LanguageSupport = byLanguage(language)
  def all: Vector[LanguageSupport] = known
