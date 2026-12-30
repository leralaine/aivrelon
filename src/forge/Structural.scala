package forge

import java.util.regex.Pattern

/** Search by the shape of code: spaces, line ends and comments do not matter, and `$name$` stands for a part of an
  * expression with its brackets balanced. A part does not reach over a comma or a semicolon of its own level; `$*name$`
  * does, and may be empty. The same name twice must stand for the same code.
  */
object Structural:
  /** Whether `#` starts a comment in the file, by the language of its extension. */
  private def hash(file: String): Boolean =
    Language.of(file.split('.').last).exists(LanguageSupport.of(_).lexing.hashComments)

  private final case class Token(text: String, start: Int, end: Int)
  final case class Found(start: Int, end: Int, parts: Map[String, String])

  private val piece = Pattern.compile(
    "(?<space>\\s+|//[^\\n]*|/\\*.*?\\*/)|(?<word>\\$\\*?[A-Za-z_]\\w*\\$|\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`|[\\p{L}\\p{N}_$]+)|(?<sign>.)",
    Pattern.DOTALL
  )

  /** `hash` is for languages where `#` starts a comment. */
  private def tokens(text: String, hash: Boolean): Vector[Token] =
    val found = Vector.newBuilder[Token]
    val matcher = piece.matcher(text)
    var from = 0
    while matcher.find(from) do
      if hash && matcher.group() == "#" then
        val line = text.indexOf('\n', matcher.start())
        from = if line < 0 then text.length else line
      else
        if matcher.group("space") == null then found += Token(matcher.group(), matcher.start(), matcher.end())
        from = matcher.end()
    found.result()

  private def hole(token: String): Option[(String, Boolean)] =
    if token.length > 2 && token.startsWith("$") && token.endsWith("$") then
      val name = token.substring(1, token.length - 1)
      Some(if name.startsWith("*") then name.drop(1) -> true else name -> false)
    else None

  private val opening = Set("(", "[", "{")
  private val closing = Set(")", "]", "}")

  def find(text: String, pattern: String, hash: Boolean = false): Vector[Found] =
    val wanted = tokens(pattern, hash)
    val code = tokens(text, hash)
    if wanted.isEmpty || wanted.forall(token => hole(token.text).nonEmpty) then return Vector.empty
    var steps = 0

    def same(parts: Map[String, Vector[String]], name: String, part: Vector[String]) = parts.get(name).forall(_ == part)

    /** The token after the match, when the rest of the pattern fits from `at`. */
    def fit(want: Int, at: Int, parts: Map[String, Vector[String]]): Option[(Int, Map[String, Vector[String]])] =
      steps += 1
      if want == wanted.size then Some(at -> parts)
      else if steps > 20000 then None
      else
        hole(wanted(want).text) match
          case None =>
            if at < code.size && code(at).text == wanted(want).text then fit(want + 1, at + 1, parts) else None
          case Some((name, many)) =>
            // The shortest part that lets the rest fit.
            var end = at
            var depth = 0
            var result = Option.empty[(Int, Map[String, Vector[String]])]
            var stop = false
            while result.isEmpty && !stop do
              if depth == 0 && (many || end > at) then
                val part = code.slice(at, end).map(_.text)
                if same(parts, name, part) then
                  // At the end of the pattern a part takes as much as belongs to it.
                  if want + 1 < wanted.size || end >= code.size || closing(code(end).text) ||
                    !many && Set(",", ";")(code(end).text)
                  then
                    result = fit(want + 1, end, parts.updated(name, part))
              if end >= code.size then stop = true
              else
                val next = code(end).text
                if depth == 0 && (closing(next) || !many && (next == "," || next == ";")) then stop = true
                else
                  if opening(next) then depth += 1
                  else if closing(next) then depth -= 1
                  end += 1
            result

    val found = Vector.newBuilder[Found]
    var at = 0
    while at < code.size do
      steps = 0
      fit(0, at, Map.empty) match
        case Some((end, parts)) if end > at =>
          val written = parts.map { (name, part) =>
            // The part as it is written, taken from the place where it stands in this match.
            val first = (at to end - part.size).find(i => code.slice(i, i + part.size).map(_.text) == part)
            name ->
              first.filter(_ => part.nonEmpty).fold("")(i => text.substring(code(i).start, code(i + part.size - 1).end))
          }
          found += Found(code(at).start, code(end - 1).end, written)
          at = end
        case _ => at += 1
    found.result()

  private val name = Pattern.compile("\\$\\*?([A-Za-z_]\\w*)\\$")
  def replace(text: String, pattern: String, template: String, hash: Boolean = false): (String, Int) =
    val found = find(text, pattern, hash)
    val result = found.reverse.foldLeft(text) { (current, one) =>
      val written = name.matcher(template).replaceAll(part =>
        java.util.regex.Matcher.quoteReplacement(one.parts.getOrElse(part.group(1), part.group()))
      )
      current.substring(0, one.start) + written + current.substring(one.end)
    }
    result -> found.size

  /** One hit for every place, at its first line. */
  def search(files: Iterator[(String, String)], pattern: String): Vector[Hit] =
    files.flatMap { (file, text) =>
      find(text, pattern, hash = Structural.hash(file)).map { one =>
        val before = text.substring(0, one.start)
        val line = before.count(_ == '\n') + 1
        Hit(
          file,
          line,
          one.start - before.lastIndexOf('\n'),
          text.substring(before.lastIndexOf('\n') + 1).takeWhile(_ != '\n').strip.take(200)
        )
      }
    }.take(FindInFiles.limit).toVector
