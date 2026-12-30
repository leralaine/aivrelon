package forge

/** HTML, CSS, JSON and plain text: colours and words, nothing to run. */
abstract class PlainLanguage(val language: Language, val abilities: String) extends LanguageSupport:
  val slashComments = false
  val nestedComments = false
  def imports(text: String): Boolean = false
  val debugger = false

private val markup = "Colours and completion of words · nothing to run"

object HtmlLanguage extends PlainLanguage(Language.Html, markup)
object CssLanguage extends PlainLanguage(Language.Css, markup)
object JsonLanguage extends PlainLanguage(Language.Json, markup)
object TextLanguage extends PlainLanguage(Language.Text, "Plain text")
