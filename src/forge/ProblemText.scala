package forge

/** How a problem is written and where it stands in the text (aivrelon-137). */
object ProblemText:
  /** One row of Problems, the same for every source: `Customer.java:8:9  words — what to do  (javac)`. `here` names the
    * open file, for the problems that were found in it.
    */
  def row(item: Diagnostic, here: String): String =
    val file = item.file.getOrElse(here).split('/').last
    s"$file:${item.line}:${item.column.max(1)}  ${item.message}" +
      (if item.suggestion.isEmpty then "" else " — " + item.suggestion) +
      (if item.source.isEmpty then "" else s"  (${item.source})")

  /** The part of the text to underline for a problem at this line and column (from 1): the word there, or the one
    * character, or the last character of the line when the column is past its end. None for an empty line or a line
    * that is not there.
    */
  def range(text: String, line: Int, column: Int): Option[(Int, Int)] =
    val starts = text.linesWithSeparators.scanLeft(0)(_ + _.length).toVector
    Option.when(line >= 1 && line < starts.size) {
      val begin = starts(line - 1)
      val end = begin + text.substring(begin, starts(line)).stripLineEnd.length
      (begin, end)
    }.filter((begin, end) => end > begin).map { (begin, end) =>
      val first = (begin + column.max(1) - 1).min(end - 1)
      // A space would be underlined unseen: the next character that is not one, else the last one before.
      val at = (first until end).find(i => !text.charAt(i).isWhitespace)
        .orElse((begin to first).reverse.find(i => !text.charAt(i).isWhitespace)).getOrElse(first)
      def word(char: Char) = char.isLetterOrDigit || char == '_' || char == '$'
      if word(text.charAt(at)) then
        var to = at
        while to < end && word(text.charAt(to)) do to += 1
        (at, to)
      else (at, at + 1)
    }
