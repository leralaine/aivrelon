package forge

import com.facebook.ktfmt.format.{Formatter as KotlinFormatter, ParseError}
import com.google.googlejavaformat.java.{Formatter, FormatterException, JavaFormatterOptions}
import java.util.regex.Pattern
import scala.util.control.NonFatal

/** Brings code to the usual conventions: names, indents, line breaks at 100 characters and the order of imports.
  * The layout of Java is that of google-java-format with indents of four spaces (its AOSP style); the layout of Kotlin is that
  * of ktfmt in the style of kotlinlang.org.
  */
object Reformat:
  /** `text` is the open file; `others` are the other files that a rename changes, by name. */
  final case class Result(text: String, others: Map[String, String], renamed: Vector[(String, String)], kept: Vector[String])

  def apply(open: Analyzer.Source, others: Vector[Analyzer.Source]): Either[String, Result] =
    if open.language != Language.Java && open.language != Language.Kotlin then Left("Reformat Code works for Java and Kotlin")
    else
      def tidied(code: String) = if open.language == Language.Kotlin then kotlin(code) else layout(code)
      // Names are found line by line, so the lines are laid out first, and again after the names change their length.
      tidied(open.text).flatMap { tidy =>
        val (text, changed, renamed, kept) = names(open.copy(text = tidy), others)
        tidied(text).map(Result(_, changed, renamed, kept))
      }

  /** Left when the code cannot be read: then nothing is changed. */
  def layout(code: String): Either[String, String] =
    guarded(Formatter(JavaFormatterOptions.builder().style(JavaFormatterOptions.Style.AOSP).build()).formatSourceAndFixImports(code))

  def kotlin(code: String): Either[String, String] =
    guarded(KotlinFormatter.format(KotlinFormatter.KOTLINLANG_FORMAT, code.replace("\r\n", "\n")))

  private def guarded(format: => String): Either[String, String] =
    def first(error: Throwable) = Option(error.getMessage).flatMap(_.linesIterator.nextOption()).getOrElse("")
    try Right(format)
    catch
      case error: FormatterException => Left("Fix the mistake in the code first: " + first(error))
      case error: ParseError => Left("Fix the mistake in the code first: " + first(error))
      case NonFatal(error) => Left("The formatter failed: " + error)
      case error: LinkageError => Left("This Java does not let the formatter read its compiler: " + error.getMessage)

  private def names(open: Analyzer.Source, others: Vector[Analyzer.Source]) =
    var text = open.text
    var rest = others.filter(file => file.language == Language.Java || file.language == Language.Kotlin)
    var renamed = Vector.empty[(String, String)]
    var kept = Vector.empty[String]
    val code = Analyzer.blank(open.text)
    // Spring Data makes queries out of the names in a repository: find_By_Name must stay as it is written.
    val repository = """\binterface\s+\w+[^{]*\bextends\b[^{]*Repository\b""".r.findFirstIn(code).nonEmpty
    Naming.hits(open.text, open.language, open.name).map(hit => (open.text.substring(hit.from, hit.to), hit)).distinctBy(_._1).foreach { (name, hit) =>
      val upper = hit.diagnostic.message.startsWith("Class")
      val to = Naming.camel(name, upperFirst = upper)
      val whole = Pattern.compile("(?<![\\w$])" + Pattern.quote(to) + "(?![\\w$])")
      val taken = (text +: rest.map(_.text)).exists(other => whole.matcher(Analyzer.blank(other)).find())
      val overrides = ("@Override[^{;]*\\b" + Pattern.quote(name) + "\\s*\\(|\\boverride\\s+fun\\s+" + Pattern.quote(name) + "\\b").r.findFirstIn(code).nonEmpty
      if hit.diagnostic.fixedCode.isEmpty then kept :+= s"$name: ${hit.diagnostic.suggestion}"
      else if repository then kept :+= s"$name: a repository makes its query from the name"
      else if overrides then kept :+= s"$name: it overrides a method of another class"
      else if taken then kept :+= s"$name: the name $to is already used"
      else
        text = Naming.renamed(text, Analyzer.blank(text), name, to)
        rest = rest.map(file => file.copy(text = Naming.renamed(file.text, Analyzer.blank(file.text), name, to)))
        renamed :+= name -> to
    }
    val before = others.map(file => file.name -> file.text).toMap
    (text, rest.filter(file => before(file.name) != file.text).map(file => file.name -> file.text).toMap, renamed, kept)
