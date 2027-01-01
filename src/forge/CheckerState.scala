package forge

/** What the Problems tab says about who looks at the open file, so that an empty list is never taken for "all is well"
  * when only brackets were looked at (aivrelon-137).
  */
object CheckerState:
  /** The file and the checks it gets now. `checker` names who found the plain problems: the parser of the compiler
    * ("javac") or "aivrelon".
    */
  case class Seen(
    language: Language,
    checker: String,
    server: Boolean,
    installed: Boolean,
    later: Boolean,
    notepad: Boolean,
    large: Boolean = false
  ):
    /** The language whose code help would check more, while it is not there. */
    def missingHelp: Option[Language] =
      Option.when(
        LanguageSupport.of(language).diagnostics.download.nonEmpty && !server && !installed && !later && !notepad &&
          !large
      )(language)

  /** The problems aivrelon finds in a file by itself, and who found them: the parser of the compiler where the language
    * has one (javac knows brackets and strings better than the plain look, and says each once), brackets and quotes for
    * the rest.
    */
  def look(name: String, kind: Language, text: String): (Vector[Diagnostic], String) =
    val language = LanguageSupport.of(kind).diagnostics
    // Plain words in a page may hold any bracket or quote.
    if !language.brackets then (Vector.empty, "aivrelon")
    else if WebKind.of(name).nonEmpty then
      (DiagnosticsEngine.analyze(text, CodeText.mask(name, kind, text)), "aivrelon")
    else
      val semicolons = Naming.semicolons(text, kind, name)
      val rest = Naming.hits(text, kind, name).map(_.diagnostic) ++ Specs.problems(name, text)
      language.parser.flatMap(parser => parser.read(text).map(_ -> parser.name)) match
        // A missing semicolon that the check of its own marks, with a fix, is not said again by the parser.
        case Some((found, parser)) =>
          (
            found.filterNot(item => item.message == "';' expected" && semicolons.exists(_.line == item.line)) ++
              semicolons ++ rest,
            parser
          )
        case None => (DiagnosticsEngine.analyze(text, kind) ++ semicolons ++ rest, "aivrelon")

  /** The line above the list, while a code help is missing. */
  def notice(seen: Seen): Option[String] =
    seen.missingHelp.flatMap(LanguageSupport.of(_).diagnostics.download).map { help =>
      val now = if seen.checker != "aivrelon" then s"only syntax is checked (${seen.checker})"
      else "only brackets and quotes are checked"
      s"${help.name}: $now. Types and names need ${help.title} (${help.wanted().megabytes} MB)."
    }

  /** What an empty list says: who looked and found nothing. */
  def empty(seen: Seen): String =
    if seen.notepad then "Checks are off in the Notepad profile"
    else if seen.large then "Checks are off for a file this large"
    else if seen.server then
      "No problems found by " +
        LanguageSupport.of(seen.language).diagnostics.download.fold("the language program")(_.title)
    else if seen.checker != "aivrelon" then "No problems found by " + seen.checker
    else "No problems found by aivrelon (brackets and quotes only)"
