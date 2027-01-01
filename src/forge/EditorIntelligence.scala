package forge

import scala.collection.mutable

case class Completion(
  label: String,
  insert: String,
  detail: String,
  fields: Vector[SnippetField] = Vector.empty,
  path: Option[String] = None,
  exact: Option[ServerCompletion] = None
)
case class Diagnostic(
  line: Int,
  column: Int,
  message: String,
  suggestion: String,
  fixedCode: Option[String],
  source: String = "",
  warning: Boolean = false,
  file: Option[String] = None
)

object Completion:
  /** A piece of code with fields to fill in: `$name$` is a field with its first value, `$END$` where the cursor ends.
    */
  def snippet(label: String, text: String, detail: String, fields: (String, String)*): Completion =
    Completion(label, text, detail, fields.map(SnippetField(_, _)).toVector)

object CompletionEngine:
  /** What every language without words of its own is offered. */
  private val common = Vector(
    Completion("if", "if condition {\n    \n}", "Conditional block"),
    Completion("for", "for item in items {\n    \n}", "Iteration"),
    Completion("println", "println(\"\")", "Console output")
  )

  /** How well a name fits what was typed, the lower the better: its beginning, the first letters of its parts ("CV" for
    * ContentView), or a piece from the middle. None when it does not fit.
    */
  def rank(name: String, typed: String): Option[Int] =
    if typed.isEmpty then Some(1)
    else if name == typed then Some(0)
    else if name.startsWith(typed) then Some(1)
    else if name.regionMatches(true, 0, typed, 0, typed.length) then Some(2)
    else if typed.length < 2 then None
    else if humps(name, typed, 0, 0) then Some(3)
    else if name.toLowerCase.contains(typed.toLowerCase) then Some(4)
    else Option.when(typed.length >= 3 && near(name, typed))(guess)
  private def humps(name: String, typed: String, at: Int, done: Int): Boolean =
    done == typed.length || {
      def starts(i: Int) = i == 0 || name(i).isUpper && !name(i - 1).isUpper || name(i - 1) == '_' || name(i - 1) == ' '
      // Either the next letter of this part, or the first letter of a later one. The first letter typed begins the name.
      (at until name.length).exists(i =>
        name(i).toLower == typed(done).toLower && (if done == 0 then i == 0 else i == at || starts(i)) &&
          humps(name, typed, i + 1, done + 1)
      )
    }

  /** The fit of a name that is only found by forgiving a typo. */
  val guess = 5

  /** One wrong, missing, extra or swapped letter; two in a long word. The first letter is right, or swapped with the
    * second.
    */
  private def near(name: String, typed: String): Boolean =
    val t = typed.toLowerCase
    val n = name.toLowerCase
    val allowed = if t.length < 7 then 1 else 2
    n.nonEmpty && (n(0) == t(0) || n.length > 1 && n(0) == t(1) && n(1) == t(0)) && {
      val beginning = n.take(t.length + allowed)
      // The distance from what was typed to every beginning of the name, swaps counted as one.
      var before = Array.empty[Int]
      var last = Array.tabulate(beginning.length + 1)(identity)
      for i <- 1 to t.length do
        val row = new Array[Int](beginning.length + 1)
        row(0) = i
        for j <- 1 to beginning.length do
          var best =
            math.min(last(j) + 1, row(j - 1) + 1).min(last(j - 1) + (if t(i - 1) == beginning(j - 1) then 0 else 1))
          if i > 1 && j > 1 && t(i - 1) == beginning(j - 2) && t(i - 2) == beginning(j - 1) then
            best = best.min(before(j - 2) + 1)
          row(j) = best
        before = last
        last = row
      last.drop((t.length - allowed).max(1)).exists(_ <= allowed)
    }
  private val identifier = "[A-Za-z_][A-Za-z0-9_]{2,}".r

  /** Names that the file already uses and that fit what is being typed, the word under the cursor left out. */
  def words(code: String, typed: String, caret: Int): Vector[Completion] =
    if typed.length < 2 then Vector.empty
    else
      identifier.findAllMatchIn(code).filterNot(found => found.start < caret && found.end >= caret).map(
        _.matched
      ).filter(word => word != typed && rank(word, typed).nonEmpty)
        .take(2000).toVector.distinct.take(30).map(word => Completion(word, word, "in this file"))

  private val declaring =
    "(^|[^\\w.])(class|object|trait|def|val|var|enum|fun|record|interface|struct|type|given|fn|func)\\s+$".r

  /** A new name is being made up, so there is nothing to offer. `before` is the line up to where the word starts. */
  def naming(before: String): Boolean = declaring.findFirstIn(before).nonEmpty

  /** Nothing is offered by itself inside a comment or a string. `before` is the line up to the cursor. */
  def inText(language: Language, before: String): Boolean =
    val rules = LanguageSupport.of(language).lexing
    var quote = 0.toChar
    var i = 0
    var comment = false
    while i < before.length && !comment do
      val char = before(i)
      if quote != 0 then
        if char == '\\' then i += 1 else if char == quote then quote = 0
      else if char == '"' || char == '\'' && rules.charQuotes then quote = char
      else
        comment = before.startsWith("//", i) || before.startsWith("/*", i) || char == '#' && rules.hashComments
      i += 1
    comment || quote != 0 || before.trim.startsWith("*")

  def completions(language: Language, prefix: String): Vector[Completion] =
    val normalized = prefix.trim.toLowerCase
    val part = LanguageSupport.of(language).completing
    val short = part.templates
    (short ++ part.words.filterNot(c => short.exists(_.label == c.label)) ++
      (if part.common then common else Vector.empty)).filter(c =>
      normalized.isEmpty || c.label.toLowerCase.startsWith(normalized) || rank(c.label, prefix.trim).contains(guess)
    )
      .distinctBy(_.label).sortBy(_.label)

  def predict(language: Language, beforeCaret: String): Option[String] =
    val trimmed = beforeCaret.linesIterator.toSeq.lastOption.getOrElse("").trim
    if trimmed.isEmpty then None else LanguageSupport.of(language).completing.predict(trimmed)

  /** The shared guesses, for the languages where they fit. */
  def usual(trimmed: String): Option[String] =
    if trimmed.endsWith("{") then Some("\n    ")
    else if trimmed == "if" then Some(" condition {\n    \n}")
    else if trimmed.endsWith("System.out.") then Some("println(\"\");")
    else if trimmed.endsWith("std::") then Some("cout << \"\";")
    else if trimmed == "if err" then Some(" != nil {\n    return err\n}")
    else if trimmed.startsWith("func ") && !trimmed.contains("{") then Some(" {\n    \n}")
    else if trimmed.startsWith("fun ") && !trimmed.contains("{") then Some(" {\n    \n}")
    else None

object DiagnosticsEngine:
  /** Brackets and strings of a language that the lexer reads. */
  def analyze(code: String, language: Language): Vector[Diagnostic] =
    val lexemes = Lexer.read(language, code)
    // C# also has code inside its strings, which its own masker knows.
    val read = LanguageSupport.of(language).masker.fold(Lexer.mask(code, lexemes))(_(code))
    val strings = lexemes.filter(found => found.open && !found.comment).map { found =>
      val line = code.take(found.from).count(_ == '\n') + 1
      // What closes a string of many lines goes to the end of the text, any other to the end of its line.
      val fixed = if found.lines then code + found.close else insertAtLineEnd(code, line, found.close)
      Diagnostic(line, 1, "Unclosed string", "Add a closing quote", Some(fixed))
    }
    (strings ++ analyze(code, read)).distinctBy(d => (d.line, d.column, d.message))

  /** Looks at the brackets. `read` is the code with its comments and strings turned into spaces. */
  def analyze(code: String, read: String): Vector[Diagnostic] =
    val stack = mutable.Stack.empty[(Char, Int, Int)]
    val diagnostics = mutable.ArrayBuffer.empty[Diagnostic]
    val pairs = Map(')' -> '(', '}' -> '{', ']' -> '[')
    var line = 1
    var column = 0
    var i = 0
    while i < code.length do
      val char = read.charAt(i)
      column += 1
      if char == '\n' then
        line += 1
        column = 0
      else if char == '(' || char == '{' || char == '[' then stack.push((char, line, column))
      else if pairs.contains(char) then
        if stack.nonEmpty && stack.head._1 == pairs(char) then stack.pop()
        else
          diagnostics += Diagnostic(
            line,
            column,
            s"Unexpected closing bracket '$char'",
            "Remove the character",
            Some(removeAt(code, i))
          )
      i += 1
    // Where the block was meant to end nobody can tell from the brackets: a closing bracket at the end of the line that
    // opened it once made `class A {` into `class A {}` and threw the members out (aivrelon-137). So there is no fix.
    stack.toVector.reverse.foreach((char, errorLine, errorColumn) =>
      val closing = pairs.find(_._2 == char).map(_._1).get
      diagnostics += Diagnostic(
        errorLine,
        errorColumn,
        s"Unclosed bracket '$char'",
        s"It opens here; its '$closing' is missing further down",
        None
      )
    )
    diagnostics.toVector.distinctBy(d => (d.line, d.column, d.message))

  private def removeAt(code: String, index: Int): String = code.substring(0, index) + code.substring(index + 1)

  private def insertAtLineEnd(code: String, line: Int, insertion: String): String =
    val lines = code.split("\\n", -1).toVector
    if line < 1 || line > lines.size then code + insertion
    else
      val index = line - 1
      (lines.take(index) ++ Seq(lines(index) + insertion) ++ lines.drop(index + 1)).mkString("\n")
