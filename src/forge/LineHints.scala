package forge

/** The names of parameters and the types that a language program knows, written as one short line. IntelliJ puts them
  * inside of the code; aivrelon writes those of the current line after its end.
  */
object LineHints:
  private def part(char: Char) = char.isLetterOrDigit || char == '_' || char == '$'

  /** The argument that begins at `from`, up to the comma or bracket that ends it. */
  private def argument(line: String, from: Int): String =
    var depth = 0
    val found = line.drop(from).takeWhile { char =>
      if "([{".contains(char) then depth += 1
      else if ")]}".contains(char) then depth -= 1
      depth >= 0 && !(depth == 0 && char == ',')
    }.trim
    if found.length > 24 then found.take(23) + "…" else found

  def text(line: String, hints: Vector[(Int, String)]): String = hints.sortBy(_._1).map { (column, hint) =>
    val at = column.max(0).min(line.length)
    if hint.startsWith(":") then
      val name = line.take(at).reverse.takeWhile(part).reverse
      if name.nonEmpty then name + hint else "returns " + hint.drop(1).trim
    else s"${hint.replaceAll("[\\s:=]+$", "")}: ${argument(line, at)}"
  }.mkString("   ")
