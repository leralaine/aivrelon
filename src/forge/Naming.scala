package forge

import java.util.regex.Pattern
import org.fxmisc.richtext.model.{StyleSpans, StyleSpansBuilder}

/** The naming conventions of Java and Kotlin: classes, interfaces and enums in UpperCamelCase, methods and functions in
  * lowerCamelCase. A name that breaks them is a warning, underlined in yellow, and Alt+Enter renames it. The fix
  * renames the name in this file only: other files that use it are not changed yet.
  */
object Naming:
  /** One name that breaks a convention: where it is, the warning, and the fix when there is one. */
  final case class Hit(from: Int, to: Int, diagnostic: Diagnostic)

  private val declaration =
    Pattern.compile("(?<![.\\w$])(?:class|interface|object|record|enum)[ \\t]+(?!class\\b)([A-Za-z_$][\\w$]*)")
  private val javaMethod = Pattern.compile(
    "(?m)^[ \\t]*(?:(?:public|protected|private|static|final|abstract|synchronized|native|default)[ \\t]+)*" +
      "(?:<[^>\\n]+>[ \\t]+)?([\\w$.]+(?:<[^>\\n]*>)?(?:\\[\\])*)[ \\t]+([A-Za-z_$][\\w$]*)[ \\t]*\\([^\\n]*\\{[ \\t]*$"
  )
  private val kotlinFunction =
    Pattern.compile("(?<![\\w$])fun[ \\t]+(?:<[^>\\n]*>[ \\t]*)?(?:[\\w.]+\\.)?([A-Za-z_$][\\w$]*)[ \\t]*\\(")
  private val notMethods = Set("new", "return", "else", "throw", "case", "yield")
  private val notNames = Set("if", "for", "while", "switch", "catch", "synchronized", "try", "with", "when", "do")
  private val upperCamel = "^[A-Z][A-Za-z0-9]*$".r
  private val lowerCamel = "^[a-z][A-Za-z0-9]*$".r

  /** The conventions of a language's names: how its methods are declared, and the extension of a file that must bear
    * the name of its public class.
    */
  final case class Style(methods: Methods, fileClass: Option[String] = None)

  /** How methods are declared. */
  enum Methods:
    /** The type stands before the name: `void pay()`. */
    case Typed

    /** A word declares them: `fun pay()`. */
    case Fun

  /** Finds the names that break the conventions of the language, when it has them. */
  def hits(text: String, language: Language, file: String): Vector[Hit] =
    LanguageSupport.of(language).diagnostics.naming.fold(Vector.empty[Hit])(style => hits(text, style, file))

  private def hits(text: String, style: Style, file: String): Vector[Hit] =
    // Comments and the insides of strings are blanked, so that a word in them is not a name.
    val code = Analyzer.blank(text)
    val stem = file.lastIndexOf('.') match
      case -1  => file
      case dot => file.substring(0, dot)
    val classes = Vector.newBuilder[(String, Int, Boolean)]
    val types = declaration.matcher(code)
    while types.find() do
      val lineStart = code.lastIndexOf('\n', types.start) + 1
      val isPublic = code.substring(lineStart, types.start).contains("public")
      classes += ((types.group(1), types.start(1), isPublic))
    val found = classes.result()
    val classNames = found.map(_._1).toSet
    val methods = Vector.newBuilder[(String, Int)]
    if style.methods == Methods.Typed then
      val java = javaMethod.matcher(code)
      while java.find() do
        val (kind, name) = (java.group(1), java.group(2))
        if !notMethods(kind) && !notNames(name) && !classNames(name) then methods += (name -> java.start(2))
    else
      val kotlin = kotlinFunction.matcher(code)
      while kotlin.find() do methods += (kotlin.group(1) -> kotlin.start(1))
    val classHits =
      found.filter((name, _, _) => !upperCamel.matches(name) && name.nonEmpty).map { (name, at, isPublic) =>
        val fixed = camel(name, upperFirst = true)
        // A public class may have to bear the name of its file: renaming it alone would break the file.
        val sameFile = style.fileClass.nonEmpty && isPublic && name == stem
        val message = s"Class name '$name' should use UpperCamelCase"
        hitAt(text, code, at, name, message, fixed, sameFile, style.fileClass.getOrElse(""), file)
      }
    val methodHits = methods.result().filterNot((name, _) => lowerCamel.matches(name) || name.isEmpty).map {
      (name, at) =>
        hitAt(
          text,
          code,
          at,
          name,
          s"Method name '$name' should use lowerCamelCase",
          camel(name, upperFirst = false),
          sameFile = false,
          "",
          file
        )
    }
    (classHits ++ methodHits).sortBy(_.from)

  private def hitAt(
    text: String,
    code: String,
    at: Int,
    name: String,
    message: String,
    fixed: String,
    sameFile: Boolean,
    extension: String,
    file: String
  ): Hit =
    val line = code.substring(0, at).count(_ == '\n') + 1
    val column = at - code.lastIndexOf('\n', at)
    val fix = Option.when(!sameFile && fixed != name && fixed.nonEmpty)(renamed(text, code, name, fixed))
    val suggestion =
      if sameFile then
        s"Rename the file to '$fixed$extension' with Shift+F6 on the file, so that the class and the file keep one name"
      else s"Rename to '$fixed'"
    Hit(
      at,
      at + name.length,
      Diagnostic(line, column, message, suggestion, fix, "naming", warning = true, file = Some(file))
    )

  /** Words with a dash or underscore become one CamelCase word. */
  private[forge] def camel(name: String, upperFirst: Boolean): String =
    val parts = name.split("[_$]+").filter(_.nonEmpty).toVector
    parts.zipWithIndex.map { (part, index) =>
      if index == 0 && !upperFirst then part.head.toLower.toString + part.tail
      else part.head.toUpper.toString + part.tail
    }.mkString

  /** Characters that end a line which goes on, so no `;` is due after them. */
  private val goesOn = Set(
    ';', '{', '}', ',', '(', '[', '+', '-', '*', '/', '&', '|', '=', '?', ':', '.', '<', '>', '!', '~', '^', '%', '@'
  )

  /** Words that open a block or a declaration: no `;` after them. */
  private val blockWords = Set(
    "if",
    "for",
    "while",
    "else",
    "do",
    "try",
    "catch",
    "finally",
    "switch",
    "case",
    "default",
    "class",
    "interface",
    "enum",
    "record"
  )

  /** Lines that continue the one before them. A closing brace does not: a statement before it still needs `;`. */
  private val continues = Vector(
    ".",
    "+",
    "-",
    "*",
    "/",
    "&&",
    "||",
    "?",
    ":",
    "{",
    ")",
    "]",
    "=",
    ",",
    "->",
    "throws",
    "extends",
    "implements"
  )

  /** In a language whose statements end with `;`, one that ends without it does not compile. Only lines that surely end
    * there are reported: a line that may go on, like one ending in an operator or a comma, or followed by a line that
    * continues it, is left alone.
    */
  def semicolons(text: String, language: Language, file: String): Vector[Diagnostic] =
    if !LanguageSupport.of(language).diagnostics.semicolons then Vector.empty
    else
      val code = Analyzer.blank(text)
      val lines = code.split("\n", -1)
      val starts = lines.scanLeft(0)((at, line) => at + line.length + 1).init
      // The next line that has any code, for each line.
      val next = Array.fill(lines.length)("")
      var following = ""
      for i <- lines.indices.reverse do
        next(i) = following
        if lines(i).trim.nonEmpty then following = lines(i).trim
      val found = Vector.newBuilder[Diagnostic]
      var depth = 0
      for i <- lines.indices do
        val trimmed = lines(i).trim
        if depth <= 0 && trimmed.nonEmpty && statementEnds(trimmed, next(i)) then
          val end = starts(i) + lines(i).stripTrailing.length
          found += Diagnostic(
            i + 1,
            lines(i).stripTrailing.length + 1,
            "Missing ';' at the end of the statement",
            "Add ';'",
            Some(text.substring(0, end) + ";" + text.substring(end)),
            "syntax",
            warning = false,
            file = Some(file)
          )
        depth = (depth + lines(i).count(_ == '(') - lines(i).count(_ == ')')).max(0)
      found.result()

  private def statementEnds(trimmed: String, following: String): Boolean =
    val first = trimmed.takeWhile(ch => ch.isLetterOrDigit || ch == '_' || ch == '$')
    !goesOn(trimmed.last) && !trimmed.startsWith("@") && !blockWords(first) &&
    !continues.exists(part => following.startsWith(part))

  /** The whole text with the name changed where it is code, not in a string or a comment. */
  private[forge] def renamed(text: String, code: String, name: String, to: String): String =
    val whole = Pattern.compile("(?<![\\w$])" + Pattern.quote(name) + "(?![\\w$])").matcher(code)
    val result = StringBuilder()
    var last = 0
    while whole.find() do
      result.append(text.substring(last, whole.start)).append(to)
      last = whole.end
    result.append(text.substring(last)).toString

  /** Adds the places the analyzer warned about: from its column to the end of that name. */
  def withAnalyzer(names: Vector[(Int, Int)], text: String, found: Vector[Diagnostic]): Vector[(Int, Int)] =
    if found.isEmpty then names
    else
      val starts = 0 +: text.indices.filter(text(_) == '\n').map(_ + 1)
      val places = found.flatMap { warning =>
        starts.lift(warning.line - 1).map(_ + warning.column - 1).filter(at => at >= 0 && at < text.length).map {
          from =>
            from ->
              (from + text.drop(from).takeWhile(ch =>
                ch.isLetterOrDigit || ch == '_' || ch == '$' || ch == '@'
              ).length.max(1))
        }
      }
      // The underlines must not lie on one another.
      (names ++ places).sortBy(_._1).foldLeft(Vector.empty[(Int, Int)])((done, next) =>
        if done.lastOption.exists(_._2 > next._1) then done else done :+ next
      )

  /** Yellow underline of the names with a warning, added on top of the colours of the code. */
  def overlay(
    spans: StyleSpans[java.util.Collection[String]],
    ranges: Vector[(Int, Int)],
    length: Int
  ): StyleSpans[java.util.Collection[String]] =
    marked(spans, ranges.map((from, to) => (from, to, "naming-warning")), length)

  /** Classes laid over the colours of the code in ranges of the text: `(from, until, class)`. Ranges that overlap keep
    * the earlier one, so that the builder always moves forward.
    */
  def marked(
    spans: StyleSpans[java.util.Collection[String]],
    ranges: Vector[(Int, Int, String)],
    length: Int
  ): StyleSpans[java.util.Collection[String]] =
    if ranges.isEmpty then spans
    else
      val marks = new StyleSpansBuilder[java.util.Collection[String]]()
      val nothing: java.util.Collection[String] = java.util.Collections.emptyList[String]()
      var at = 0
      ranges.sortBy(_._1).foreach { (start, end, style) =>
        val from = start.max(at)
        val to = end.min(length)
        if to > from then
          if from > at then marks.add(nothing, from - at)
          marks.add(java.util.List.of(style), to - from)
          at = to
      }
      if at == 0 then spans
      else
        if length > at then marks.add(nothing, length - at)
        spans.overlay(
          marks.create(),
          (a, b) =>
            val both = java.util.ArrayList[String](a)
            both.addAll(b)
            both
        )
