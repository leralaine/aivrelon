package forge

/** What aivrelon really does for a language, as the settings tell it. */
object Abilities:
  def of(language: Language): String = language match
    case Language.Java | Language.Kotlin => "Run · debug · tests · coverage · exact hints with a server you install"
    case Language.Scala                  => "Run · debug · worksheet · colours and completion of words"
    case Language.Python                 => "Run · debug · tests · coverage · exact errors with tools you install"
    case Language.TypeScript             => "Run · debug with Node.js · tests · exact hints from TypeScript"
    case Language.JavaScript             => "Run · debug with Node.js · tests · hints from TypeScript"
    case Language.CSharp                 => "Run · tests · exact hints with a server you install · no debugger"
    case Language.Html | Language.Css | Language.Json => "Colours and completion of words · nothing to run"
    case Language.Text                                => "Plain text"
    case _                                            => "Colours · completion of words · run · no debugger"
