package forge

/** What the Problems tab says about who looks at the open file, so that an empty list is never taken for "all is well"
  * when only brackets were looked at (aivrelon-137).
  */
object CheckerState:
  /** The file and the checks it gets now. `checker` names who found the plain problems: "javac" or "aivrelon". */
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
        (language == Language.Java || language == Language.Kotlin) && !server && !installed && !later && !notepad &&
          !large
      )(language)

  /** The problems aivrelon finds in a file by itself, and who found them: the parser of javac for Java (it knows
    * brackets and strings better than the plain look, and says each once), brackets and quotes for the rest.
    */
  def look(name: String, kind: Language, text: String): (Vector[Diagnostic], String) =
    // Plain words in a page may hold any bracket or quote.
    if kind == Language.Html then (Vector.empty, "aivrelon")
    else if WebKind.of(name).nonEmpty then
      (DiagnosticsEngine.analyze(text, CodeText.mask(name, kind, text)), "aivrelon")
    else
      val semicolons = Naming.semicolons(text, kind, name)
      val rest = Naming.hits(text, kind, name).map(_.diagnostic) ++ Specs.problems(name, text)
      Option.when(kind == Language.Java)(JavaCode.syntax(text)).flatten match
        // A missing semicolon that the check of its own marks, with a fix, is not said again by javac.
        case Some(found) =>
          (
            found.filterNot(item => item.message == "';' expected" && semicolons.exists(_.line == item.line)) ++
              semicolons ++ rest,
            "javac"
          )
        case None => (DiagnosticsEngine.analyze(text, kind) ++ semicolons ++ rest, "aivrelon")

  def helpPackage(language: Language): JvmHelp.Package =
    if language == Language.Java then JvmHelp.javaServer else JvmHelp.kotlin()

  /** The line above the list, while a code help is missing. */
  def notice(seen: Seen): Option[String] = seen.missingHelp.map { language =>
    val name = if language == Language.Java then "Java" else "Kotlin"
    val now =
      if seen.checker == "javac" then "only syntax is checked (javac)" else "only brackets and quotes are checked"
    s"$name: $now. Types and names need $name Code Help (${helpPackage(language).megabytes} MB)."
  }

  /** What an empty list says: who looked and found nothing. */
  def empty(seen: Seen): String =
    if seen.notepad then "Checks are off in the Notepad profile"
    else if seen.large then "Checks are off for a file this large"
    else if seen.server then
      "No problems found by " +
        (seen.language match
          case Language.Java   => "Java Code Help"
          case Language.Kotlin => "Kotlin Code Help"
          case _               => "the language program")
    else if seen.checker == "javac" then "No problems found by javac"
    else "No problems found by aivrelon (brackets and quotes only)"
