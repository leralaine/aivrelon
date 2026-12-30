package forge

import java.util.regex.{Matcher, Pattern}

/** A line with the searched text. `line` and `column` start at 1. */
final case class Hit(file: String, line: Int, column: Int, text: String)

object FindInFiles:
  val limit = 1000

  /** The files of the hits in their order, each with how many lines it has: one header a file, as the results are
    * grouped (aivrelon-137).
    */
  def files(hits: Vector[Hit]): Vector[(String, Int)] =
    val counts = hits.groupMapReduce(_.file)(_ => 1)(_ + _)
    hits.map(_.file).distinct.map(file => file -> counts(file))

  /** A line of a hit cut into the text before the match, the match and the rest. `length` is the length of the match;
    * the column starts at 1.
    */
  def parts(hit: Hit, length: Int): (String, String, String) =
    val from = (hit.column - 1).max(0).min(hit.text.length)
    val to = (from + length.max(0)).min(hit.text.length)
    (hit.text.substring(0, from), hit.text.substring(from, to), hit.text.substring(to))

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
