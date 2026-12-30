package forge

/** HTML, CSS, JSON and plain text: colours and words, nothing to run. */
abstract class PlainLanguage(
  val language: Language,
  val abilities: String,
  override val webKind: Option[WebKind] = None,
  override val folding: Folding = Folding.Brackets
) extends LanguageSupport:
  val lexing = Lexing(slashComments = false)
  def imports(text: String): Boolean = false

private val markup = "Colours and completion of words · nothing to run"

object HtmlLanguage extends PlainLanguage(Language.Html, markup, Some(WebKind.Html))
// Code that is not in a file may be SCSS.
object CssLanguage extends PlainLanguage(Language.Css, markup, Some(WebKind.Scss))
object JsonLanguage extends PlainLanguage(Language.Json, markup, Some(WebKind.Json))
object TextLanguage extends PlainLanguage(Language.Text, "Plain text", folding = Folding.Never)
