package forge

import java.util.Collection as Styles
import org.fxmisc.richtext.model.{StyleSpans, StyleSpansBuilder}

/** How a file of a web project is read. The name decides, because .ts and .tsx differ. */
enum WebKind:
  case Script, TypeScript, Tsx, Html, Css, Scss, Json
object WebKind:
  def of(name: String): Option[WebKind] = name.split('.').last.toLowerCase match
    // JSX is allowed in every JavaScript file: many projects write it in .js.
    case "js" | "mjs" | "cjs" | "jsx"      => Some(Script)
    case "ts" | "mts" | "cts"              => Some(TypeScript)
    case "tsx"                             => Some(Tsx)
    case "html" | "htm" | "vue" | "svelte" => Some(Html)
    case "css"                             => Some(Css)
    case "scss" | "less"                   => Some(Scss)
    case "json" | "jsonc"                  => Some(Json)
    case _                                 => None

  /** For code that is not in a file. */
  def of(language: Language): Option[WebKind] = language match
    case Language.JavaScript => Some(Script)
    case Language.TypeScript => Some(Tsx)
    case Language.Html       => Some(Html)
    case Language.Css        => Some(Scss)
    case Language.Json       => Some(Json)
    case _                   => None

/** Reads JavaScript, TypeScript, JSX, HTML, CSS and JSON well enough for colours, folding, brackets and closing tags.
  * It never fails: what it does not know stays plain.
  */
final class WebCode(kind: WebKind, code: String):
  import WebCode.*
  private val length = code.length
  private val marks = new Array[Byte](length)

  /** Start tags that never got their end: where the tag ends and its name. */
  private val open = Vector.newBuilder[(Int, String)]

  /** Elements with an end tag: from where to where. */
  private val whole = Vector.newBuilder[(Int, Int)]
  private var i = 0
  private def at(index: Int): Char = if index < length then code.charAt(index) else 0.toChar
  private def mark(from: Int, until: Int, value: Byte): Unit =
    var index = from
    val end = until.min(length)
    while index < end do
      marks(index) = value
      index += 1
  private def skipTo(text: String): Unit =
    i = code.indexOf(text, i) match { case -1 => length; case found => found + text.length }

  private def comment(): Boolean =
    val from = i
    if code.startsWith("/*", i) then
      i += 2
      skipTo("*/")
      mark(from, i, Comment)
      true
    else if code.startsWith("//", i) && kind != WebKind.Css then
      i = code.indexOf('\n', i) match { case -1 => length; case found => found }
      mark(from, i, Comment)
      true
    else false
  private def quoted(lines: Boolean = false): Unit =
    val from = i
    val quote = at(i)
    i += 1
    while i < length && at(i) != quote && (lines || at(i) != '\n') do i += (if at(i) == '\\' && !lines then 2 else 1)
    i = (if at(i) == quote && i < length then i + 1 else i).min(length)
    mark(from, i, Text)
  private def number(): Unit =
    val from = i
    while i < length && (at(i).isLetterOrDigit || at(i) == '.' || at(i) == '_') do i += 1
    mark(from, i, Number)
  private def isName(char: Char) = char.isLetterOrDigit || char == '_' || char == '$'
  private def depthGuard = 200

  // JavaScript and TypeScript

  /** Code until the bracket that closes it, or until the end. The bracket itself is not read. */
  private def script(until: Char, depth: Int, limit: Int = Int.MaxValue): Unit =
    val end = limit.min(length)
    var level = 0
    // What came before decides whether a slash starts a regular expression and < starts a tag.
    var value = false
    var word = ""
    var done = false
    while i < end && !done do
      val char = at(i)
      if char.isWhitespace then i += 1
      else if char == '/' && comment() then ()
      else if char == '"' || char == '\'' then
        quoted()
        value = true
        word = ""
      else if char == '`' then
        template(depth)
        value = true
        word = ""
      else if char.isDigit then
        number()
        value = true
        word = ""
      else if isName(char) || char == '#' && isName(at(i + 1)) then
        val from = i
        i += 1
        while i < end && isName(at(i)) do i += 1
        val name = code.substring(from, i)
        val member = lastSolid(from) == '.' && !(from >= 3 && code.startsWith("...", from - 3))
        val key = !member && (keywords(name) || kind != WebKind.Script && typeWords(name) && typeWordHere(name))
        var next = i
        while next < end && (at(next) == ' ') do next += 1
        if key then mark(from, i, Keyword)
        else if at(next) == '(' || at(next) == '`' then mark(from, i, Call)
        else if name.head.isUpper then mark(from, i, Type)
        value = !key || valueWords(name)
        word = if key then name else ""
      else if char == '/' && !value && regex(end) then
        value = true
        word = ""
      else if char == '<' && kind != WebKind.TypeScript && kind != WebKind.Json && !value && depth < depthGuard &&
        (at(i + 1).isLetter || at(i + 1) == '>' || at(i + 1) == '_') && !generic(end)
      then
        element(depth + 1, end)
        value = true
        word = ""
      else if char == until && level == 0 && until != 0 then done = true
      else
        if char == '{' || char == '(' || char == '[' then level += 1
        else if (char == '}' || char == ')' || char == ']') && level > 0 then level -= 1
        // After } a slash or a tag can start a new statement; after ) and ] it is a division or a comparison.
        value = char == ')' || char == ']'
        word = ""
        i += 1
  private def lastSolid(before: Int): Char =
    var index = before - 1
    while index >= 0 && at(index).isWhitespace do index -= 1
    if index >= 0 then at(index) else 0.toChar

  /** Words such as `type` and `of` are also usual names, so they count only where they fit. */
  private def typeWordHere(name: String): Boolean =
    var next = i
    while next < length && at(next) == ' ' do next += 1
    if typeNames(name) then
      lastSolid(i - name.length) match {
        case ':' | '|' | '<' | '&' | ',' | '=' | '(' => true;
        case _                                       => at(next) == '[' || lastWord(i - name.length) == "as"
      }
    else isName(at(next)) || at(next) == '{' || at(next) == '"' || at(next) == '\'' || at(next) == '['
  private def lastWord(before: Int): String =
    code.substring((before - 20).max(0), before).trim.reverseIterator.takeWhile(isName).mkString.reverse

  /** `<T,>(x: T) => x` and `<T extends A>` in .tsx are types, not tags. */
  private def generic(end: Int): Boolean =
    var index = i + 1
    while index < end && isName(at(index)) do index += 1
    while index < end && at(index) == ' ' do index += 1
    at(index) == ',' || code.startsWith("extends ", index) && kind == WebKind.Tsx ||
    at(index) == '=' && at(index + 1) == ' '
  private def regex(end: Int): Boolean =
    var index = i + 1
    var group = false
    while index < end && at(index) != '\n' && (at(index) != '/' || group) do
      if at(index) == '\\' then index += 1
      else if at(index) == '[' then group = true
      else if at(index) == ']' then group = false
      index += 1
    if index < end && at(index) == '/' && index > i + 1 then
      index += 1
      while index < end && at(index).isLetter do index += 1
      mark(i, index, Text)
      i = index
      true
    else false
  private def template(depth: Int): Unit =
    var from = i
    i += 1
    var done = false
    while i < length && !done do
      if at(i) == '\\' then i += 2
      else if at(i) == '`' then
        i += 1
        done = true
      else if at(i) == '$' && at(i + 1) == '{' && depth < depthGuard then
        mark(from, i, Text)
        i += 2
        script('}', depth + 1)
        if i < length then i += 1
        from = i
      else i += 1
    i = i.min(length)
    mark(from, i, Text)

  // Tags

  private def tagName(): String =
    val from = i
    while i < length && (isName(at(i)) || at(i) == '-' || at(i) == '.' || at(i) == ':') do i += 1
    code.substring(from, i)

  /** Attributes up to and with the end of the tag. True when the tag closes itself. */
  private def attributes(depth: Int, end: Int): Boolean =
    val html = kind == WebKind.Html
    while i < end do
      val char = at(i)
      if char == '>' then
        mark(i, i + 1, Tag)
        i += 1
        return false
      else if char == '/' && at(i + 1) == '>' then
        mark(i, i + 2, Tag)
        i += 2
        return true
      else if char == '"' || char == '\'' then quoted(lines = true)
      else if char == '{' && !html then
        i += 1
        script('}', depth + 1, end)
        if i < end then i += 1
      else if char == '/' && !html && comment() then ()
      else if char == '<' then return false
      else if char.isWhitespace || char == '=' then i += 1
      else
        val from = i
        while i < end && !at(i).isWhitespace && !"=>/\"'{<".contains(at(i)) do i += 1
        if i == from then i += 1 else mark(from, i, Attribute)
    false

  /** Starts at <. Reads one element with everything inside of it. */
  private def element(depth: Int, end: Int): Unit =
    val from = i
    i += 1
    val name = tagName()
    mark(from, i, Tag)
    if !attributes(depth, end) && at(i - 1) == '>' then
      val inside = i
      if children(name, depth, end) then whole += ((from, i)) else open += ((inside, name))

  /** The text and the elements in a tag. False when the end tag is missing. */
  private def children(name: String, depth: Int, end: Int): Boolean =
    val html = kind == WebKind.Html
    var from = i
    def words(): Unit = if !html then mark(from, i, Words)
    while i < end do
      if at(i) == '<' && at(i + 1) == '/' then
        words()
        val start = i
        i += 2
        val closing = tagName()
        if closing == name then
          while i < end && at(i) != '>' do i += 1
          if i < end then i += 1
          mark(start, i, Tag)
          return true
        // The end of a tag further out: this one was never closed.
        i = start
        return false
      else if html && code.startsWith("<!--", i) then
        val start = i
        skipTo("-->")
        mark(start, i, Comment)
      else if at(i) == '<' && (at(i + 1).isLetter || !html && at(i + 1) == '>') && depth < depthGuard then
        words()
        val before = i
        if html then htmlTag(depth + 1) else element(depth + 1, end)
        if i == before then i += 1
        from = i
      else if at(i) == '{' && !html then
        words()
        i += 1
        script('}', depth + 1, end)
        if i < end then i += 1
        from = i
      else i += 1
    words()
    false

  private def htmlTag(depth: Int): Unit =
    val from = i
    i += 1
    val name = tagName()
    mark(from, i, Tag)
    val closed = attributes(depth, length)
    if !closed && at(i - 1) == '>' && !voidTags(name.toLowerCase) then
      if name == "script" || name == "style" then
        val end = code.indexOf("</" + name, i) match { case -1 => length; case found => found }
        val inner = WebCode(if name == "script" then WebKind.Tsx else WebKind.Scss, code.substring(i, end))
        inner.read()
        System.arraycopy(inner.marks, 0, marks, i, end - i)
        val inside = i
        i = end
        if children(name, depth, length) then whole += ((from, i)) else open += ((inside, name))
      else
        val inside = i
        if children(name, depth, length) then whole += ((from, i)) else open += ((inside, name))
  private def html(): Unit =
    while i < length do
      if code.startsWith("<!--", i) then
        val from = i
        skipTo("-->")
        mark(from, i, Comment)
      else if code.startsWith("<!", i) || at(i) == '<' && at(i + 1) == '/' then
        val from = i
        skipTo(">")
        mark(from, i, Tag)
      else if at(i) == '<' && at(i + 1).isLetter then htmlTag(0)
      else i += 1

  // CSS

  private def css(): Unit =
    var level = 0
    while i < length do
      val char = at(i)
      if char == '/' && comment() then ()
      else if char == '"' || char == '\'' then quoted()
      else if char == '@' then
        val from = i
        i += 1
        while i < length && (at(i).isLetter || at(i) == '-') do i += 1
        mark(from, i, Keyword)
      else if char == '#' && at(i + 1) == '{' then i += 2
      else if char.isDigit || char == '#' && colour then
        val from = i
        i += 1
        while i < length && (at(i).isLetterOrDigit || at(i) == '.' || at(i) == '%') do i += 1
        mark(from, i, Number)
      else if char.isLetter || char == '-' || char == '_' || char == '$' || char == '.' || char == '#' || char == '&'
      then
        val from = i
        i += 1
        while i < length && (at(i).isLetterOrDigit || at(i) == '-' || at(i) == '_') do i += 1
        var next = i
        while next < length && at(next) == ' ' do next += 1
        if char == '$' || code.startsWith("--", from) then mark(from, i, Type)
        else if at(next) == ':' && level > 0 && property(next) then mark(from, i, Attribute)
        else if at(i) == '(' then mark(from, i, Call)
        else if selector(i) then mark(from, i, Tag)
      else
        if char == '{' then level += 1
        else if char == '}' && level > 0 then level -= 1
        i += 1
  private def colour: Boolean =
    var index = i + 1
    while index < length && "0123456789abcdefABCDEF".contains(at(index)) do index += 1
    (index - i - 1 == 3 || index - i - 1 == 4 || index - i - 1 == 6 || index - i - 1 == 8) && !isName(at(index)) &&
    at(index) != '-' && !selector(index)

  /** The next sign that ends a part of CSS says what the part was. */
  private def stop(from: Int): Char =
    var index = from
    while index < length && !"{;}".contains(at(index)) do index += 1
    at(index)
  private def selector(from: Int): Boolean = stop(from) == '{'
  private def property(from: Int): Boolean = stop(from) != '{'

  private def json(): Unit = while i < length do
    val char = at(i)
    if char == '/' && comment() then ()
    else if char == '"' then
      val from = i
      quoted()
      var next = i
      while next < length && at(next).isWhitespace do next += 1
      if at(next) == ':' then mark(from, i, Attribute)
    else if char.isDigit then number()
    else if char.isLetter then
      val from = i
      while i < length && at(i).isLetter do i += 1
      if Set("true", "false", "null")(code.substring(from, i)) then mark(from, i, Keyword)
    else i += 1

  private def read(): Unit =
    if code.startsWith("#!") then
      skipTo("\n")
      mark(0, i, Comment)
    kind match
      case WebKind.Html               => html()
      case WebKind.Css | WebKind.Scss => css()
      case WebKind.Json               => json()
      case _                          => while i < length do { script(0.toChar, 0); if i < length then i += 1 }

object WebCode:
  private val Comment: Byte = 1
  private val Text: Byte = 2
  private val Number: Byte = 3
  private val Keyword: Byte = 4
  private val Type: Byte = 5
  private val Call: Byte = 6
  private val Tag: Byte = 7
  private val Attribute: Byte = 8

  /** Plain words between tags. */
  private val Words: Byte = 9
  private val styles =
    Vector("", "comment", "string", "number", "keyword", "type-name", "call", "keyword", "type-name", "")
  private val keywords = Set(
    "import",
    "export",
    "from",
    "default",
    "const",
    "let",
    "var",
    "function",
    "return",
    "if",
    "else",
    "for",
    "while",
    "do",
    "switch",
    "case",
    "break",
    "continue",
    "new",
    "class",
    "extends",
    "super",
    "this",
    "try",
    "catch",
    "finally",
    "throw",
    "typeof",
    "instanceof",
    "in",
    "of",
    "void",
    "delete",
    "yield",
    "await",
    "async",
    "static",
    "null",
    "undefined",
    "true",
    "false",
    "debugger",
    "with"
  )
  private val typeNames = Set("string", "number", "boolean", "any", "unknown", "never", "object", "symbol", "bigint")
  private val typeWords = Set(
    "type",
    "interface",
    "enum",
    "namespace",
    "declare",
    "abstract",
    "implements",
    "readonly",
    "public",
    "private",
    "protected",
    "as",
    "satisfies",
    "keyof",
    "infer",
    "is",
    "override",
    "asserts"
  ) ++ typeNames

  /** Keywords after which the expression is complete. */
  private val valueWords = Set("this", "super", "null", "undefined", "true", "false")
  private val voidTags = Set(
    "area",
    "base",
    "br",
    "col",
    "embed",
    "hr",
    "img",
    "input",
    "link",
    "meta",
    "param",
    "source",
    "track",
    "wbr",
    "!doctype"
  )

  private def read(kind: WebKind, code: String): WebCode =
    val result = WebCode(kind, code)
    result.read()
    result

  /** Comments, strings and words between tags become spaces. Everything keeps its place. */
  def mask(kind: WebKind, code: String): String =
    val marks = read(kind, code).marks
    val out = code.toCharArray
    out.indices.foreach(index =>
      if (marks(index) == Comment || marks(index) == Text || marks(index) == Words ||
          kind == WebKind.Json && marks(index) == Attribute) && out(index) != '\n'
      then out(index) = ' '
    )
    String(out)

  /** Elements with an end tag: from where to where. */
  def elements(kind: WebKind, code: String): Vector[(Int, Int)] = read(kind, code).whole.result()
  def colours(kind: WebKind, code: String): StyleSpans[Styles[String]] =
    val marks = read(kind, code).marks
    val spans = StyleSpansBuilder[Styles[String]]()
    if code.isEmpty then spans.add(java.util.Collections.emptyList(), 0)
    var start = 0
    (1 to code.length).foreach { index =>
      if index == code.length || marks(index) != marks(start) then
        val style = styles(marks(start))
        spans.add(if style.isEmpty then java.util.Collections.emptyList() else java.util.List.of(style), index - start)
        start = index
    }
    spans.create()

  /** The end tag for the start tag that has just been finished with > at this place. */
  def closing(kind: WebKind, code: String, caret: Int): Option[String] =
    if caret < 2 || caret > code.length || code(caret - 1) != '>' || code(caret - 2) == '/' || code(caret - 2) == '='
    then None
    else read(kind, code).open.result().find(_._1 == caret).map((_, name) => s"</$name>")
