package forge

import java.util.regex.{Matcher, Pattern}

/** A line with the searched text. `line` and `column` start at 1. */
final case class Hit(file: String, line: Int, column: Int, text: String)

object FindInFiles:
  val limit = 1000

  private def pattern(query: String, matchCase: Boolean): Pattern =
    Pattern.compile(Pattern.quote(query), if matchCase then 0 else Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)

  /** One hit for a line, at its first place. */
  def search(files: Iterator[(String, String)], query: String, matchCase: Boolean): Vector[Hit] =
    if query.isEmpty then Vector.empty
    else
      val wanted = pattern(query, matchCase)
      files.flatMap((name, text) => text.linesIterator.zipWithIndex.flatMap { (line, index) =>
        val found = wanted.matcher(line)
        Option.when(found.find())(Hit(name, index + 1, found.start + 1, line.strip.take(200)))
      }).take(limit).toVector

  /** The text with every place replaced, and how many there were. The new text is taken as it is written. */
  def replace(text: String, query: String, replacement: String, matchCase: Boolean): (String, Int) =
    if query.isEmpty then (text, 0)
    else
      val found = pattern(query, matchCase).matcher(text)
      val count = Iterator.continually(found.find()).takeWhile(identity).size
      (found.reset().replaceAll(Matcher.quoteReplacement(replacement)), count)
