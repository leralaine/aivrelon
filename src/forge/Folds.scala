package forge

/** Blocks of code that can be folded, for every language. */
object Folds:
  /** From the line that stays visible to the last line that disappears, both counted from 0. */
  def of(file: String, language: Language, code: String): Map[Int, Int] =
    val lines = code.split("\n", -1)
    val masked = CodeText.mask(file, language, code)
    val starts = masked.indices.filter(masked(_) == '\n').map(_ + 1).prepended(0).toArray
    def line(at: Int): Int =
      java.util.Arrays.binarySearch(starts, at) match { case found if found >= 0 => found; case next => -next - 2 }
    val found = scala.collection.mutable.Map.empty[Int, Int]
    // The longest block of a line is the one that its mark folds.
    def add(from: Int, until: Int): Unit =
      if until > from && lines.slice(from + 1, until + 1).exists(_.trim.nonEmpty) then
        found(from) = found.getOrElse(from, 0).max(until)
    val folding = LanguageSupport.of(language).folding
    if folding == Folding.Indent then
      def indent(index: Int) = lines(index).takeWhile(_.isWhitespace).length
      lines.indices.filter(index =>
        masked.substring(
          starts(index),
          if index + 1 < starts.length then starts(index + 1) else masked.length
        ).trim.endsWith(":")
      ).foreach { from =>
        val inside =
          lines.indices.drop(from + 1).takeWhile(index => lines(index).isBlank || indent(index) > indent(from))
        inside.findLast(index => !lines(index).isBlank).foreach(add(from, _))
      }
    else if folding == Folding.Brackets then
      val open = scala.collection.mutable.Stack.empty[(Char, Int)]
      val pairs = Map('}' -> '{', ')' -> '(', ']' -> '[')
      masked.indices.foreach { at =>
        val char = masked(at)
        if char == '{' || char == '(' || char == '[' then open.push(char -> at)
        else if pairs.contains(char) then
          while open.nonEmpty && open.head._1 != pairs(char) do open.pop()
          if open.nonEmpty then add(line(open.pop()._2), line(at) - 1)
      }
      WebKind.of(file).orElse(WebKind.of(language)).foreach(kind =>
        WebCode.elements(kind, code).foreach((from, until) => add(line(from), line(until - 1) - 1))
      )
    found.toMap
