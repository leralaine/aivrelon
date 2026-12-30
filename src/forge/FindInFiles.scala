package forge

import java.util.regex.{Matcher, Pattern}

/** A line with the searched text. `line` and `column` start at 1. */
final case class Hit(file: String, line: Int, column: Int, text: String)

object FindInFiles:
  val limit = 1000

  private def pattern(query: String, matchCase: Boolean): Pattern =
    Pattern.compile(Pattern.quote(query), if matchCase then 0 else Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)

  /** One hit for a line, at its first place. */
  def search(files: Iterator[(String, String)], query: String, matchCase: Boolean, most: Int = limit): Vector[Hit] =
    if query.isEmpty then Vector.empty
    else
      val wanted = pattern(query, matchCase)
      files.flatMap((name, text) =>
        text.linesIterator.zipWithIndex.flatMap { (line, index) =>
          val found = wanted.matcher(line)
          Option.when(found.find())(Hit(name, index + 1, found.start + 1, line.strip.take(200)))
        }
      ).take(most).toVector

  /** Replaces every place in a text and counts them. The new text is taken as it is written. */
  def replacer(query: String, replacement: String, matchCase: Boolean): String => (String, Int) =
    if query.isEmpty then text => (text, 0)
    else
      val wanted = pattern(query, matchCase)
      val written = Matcher.quoteReplacement(replacement)
      text =>
        var count = 0
        val result = wanted.matcher(text).replaceAll(_ => { count += 1; written })
        (result, count)

  def replace(text: String, query: String, replacement: String, matchCase: Boolean): (String, Int) =
    replacer(query, replacement, matchCase)(text)
