package forge

import Completion.snippet

/** HTML, CSS, JSON and plain text: colours and words, nothing to run. */
abstract class PlainLanguage(
  val language: Language,
  val abilities: String,
  override val webKind: Option[WebKind] = None,
  override val folding: Folding = Folding.Brackets
) extends LanguageSupport:
  val lexing = Lexing(slashComments = false)
  def imports(text: String): Boolean = false
  override def importing: Importing = Importing.Never
  override def openOrder(name: String): Int = 2

private val markup = "Colours and completion of words · nothing to run"

object HtmlLanguage extends PlainLanguage(Language.Html, markup, Some(WebKind.Html)):
  // Plain words in a page may hold any bracket or quote; a tag of Angular leads to the component that draws it.
  override val diagnostics: Diagnostics = new Diagnostics:
    override def brackets = false
    override def definition = Definition.Tag(Language.TypeScript)
  override val completing: Completing = new Completing:
    override def common = false
    override val words = Vector(
      snippet(
        "html5",
        "<!doctype html>\n<html lang=\"en\">\n<head>\n    <meta charset=\"utf-8\">\n    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n    <title>$Title$</title>\n</head>\n<body>\n    $END$\n</body>\n</html>",
        "New page",
        "Title" -> "Title"
      ),
      snippet("link", "<link rel=\"stylesheet\" href=\"$file$\">", "Style sheet", "file" -> "style.css"),
      snippet("script", "<script type=\"module\" src=\"$file$\"></script>", "Script", "file" -> "main.js")
    )

// Code that is not in a file may be SCSS.
object CssLanguage extends PlainLanguage(Language.Css, markup, Some(WebKind.Scss)):
  override val completing: Completing = new Completing:
    override def common = false
    override val words = Vector(
      snippet("media", "@media (max-width: $width$) {\n    $END$\n}", "For small screens", "width" -> "600px"),
      snippet(
        "flex",
        "display: flex;\nalign-items: $items$;\ngap: $gap$;",
        "Row of elements",
        "items" -> "center",
        "gap" -> "8px"
      ),
      snippet(
        "grid",
        "display: grid;\ngrid-template-columns: repeat($columns$, 1fr);\ngap: $gap$;",
        "Grid",
        "columns" -> "3",
        "gap" -> "8px"
      )
    )

object JsonLanguage extends PlainLanguage(Language.Json, markup, Some(WebKind.Json)):
  // Data: nothing opens by itself.
  override val completing: Completing = new Completing:
    override def common = false
    override def whileTyping = false

object TextLanguage extends PlainLanguage(Language.Text, "Plain text", folding = Folding.Never):
  override def openOrder(name: String): Int = 3
  override val refactoring: Refactoring = new Refactoring:
    override def duplicates = false
  override val completing: Completing = new Completing:
    override def whileTyping = false
