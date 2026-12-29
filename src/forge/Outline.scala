package forge

/** The declarations shown under the project tree. It reads plain text, so it can work beside the window. */
object Outline:
  private val declaration =
    """\b(?:class|struct|record(?:\s+(?:class|struct))?|func|fun|fn|def|enum|interface|type)\s+(\w+)""".r
  private val webDeclaration =
    """^\s*(?:export\s+)?(?:default\s+)?(?:abstract\s+|async\s+|declare\s+)*(?:(?:class|function\s*\*?|interface|enum|type)\s+([\w$]+)|(?:const|let|var)\s+([\w$]+)[^=]*=\s*(?:async\s*)?(?:\([^)]*\)\s*(?::[^=]+)?=>|\w+\s*=>|function\b|\(\s*$|(?:React\.)?(?:memo|forwardRef)\b))""".r

  /** Names with their lines, from 0. Java is read by the parser of its compiler, so methods are there too. */
  def of(name: String, text: String, most: Int = shown): Vector[(String, Int)] =
    if name.endsWith(".java") then
      val found = JavaCode.symbols(Vector(Analyzer.Source(name, Language.Java, text)))
      if found.nonEmpty then
        found.map(symbol =>
          (
            if symbol.isClass then symbol.name
            else symbol.label.substring(symbol.label.lastIndexOf('.', symbol.label.indexOf('(')) + 1),
            symbol.line
          )
        ).take(most)
      else plain(name, text, most)
    else plain(name, text, most)

  /** How many the tree shows at most. */
  val shown = 200

  private def plain(name: String, text: String, most: Int): Vector[(String, Int)] =
    val web = WebKind.of(name).nonEmpty
    text.linesIterator.zipWithIndex.flatMap { case (line, index) =>
      // A line of minified code is not a place to jump to.
      if line.length > 2000 then None
      else
        (if web then webDeclaration else declaration).findFirstMatchIn(line).map(m =>
          (Option(m.group(1)).getOrElse(m.group(2)), index)
        )
    }.take(most).toVector
