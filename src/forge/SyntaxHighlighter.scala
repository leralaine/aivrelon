package forge

import javafx.application.Platform
import org.fxmisc.richtext.model.StyleSpans
import java.util.Collection
import java.util.concurrent.{CompletableFuture, ConcurrentHashMap}
import java.util.regex.Pattern

object SyntaxHighlighter:
  private val keywords = Pattern.compile(
    "\\b(" +
      "import|package|struct|class|record|interface|enum|fun|func|val|var|let|const|auto|" +
      "public|private|internal|final|static|override|data|sealed|return|if|else|for|while|" +
      "guard|throws|throw|try|catch|new|this|self|true|false|null|nil|def|type|go|defer|" +
      "fn|impl|match|use|pub|mod|crate|mut|where|async|await|move|dyn|box|" +
      "object|trait|given|using|extends|extension|then|implicit|lazy|derives|opaque|inline|export|end|with|case|match|" +
      "def|from|as|lambda|yield|with|elif|except|finally|pass|raise|global|nonlocal|is|in|not|and|or" +
      ")\\b"
  )
  private val strings = Pattern.compile("(\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|'[^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+')")
  private val comments = Pattern.compile("(//[^\\n]*|/\\*[\\s\\S]*?\\*/|#include)")
  private val numbers = Pattern.compile("\\b(\\d+(?:\\.\\d+)?)\\b")
  private val types = Pattern.compile("\\b[A-Z][A-Za-z0-9_]*\\b")
  private val calls = Pattern.compile("\\b[a-zA-Z_][a-zA-Z0-9_]*(?=\\()")
  private val cache = new ConcurrentHashMap[String, StyleSpans[Collection[String]]]()

  def clear(): Unit = cache.clear()

  def compute(code: String): StyleSpans[Collection[String]] =
    cache.computeIfAbsent(
      code,
      source => {
        val spans = new org.fxmisc.richtext.model.StyleSpansBuilder[Collection[String]]()
        val marks = Array.fill(source.length)(0)
        def mark(pattern: Pattern, bit: Int): Unit =
          val matcher = pattern.matcher(source)
          while matcher.find() do
            var i = matcher.start()
            while i < matcher.end() do
              marks(i) = marks(i) | bit
              i += 1
        mark(comments, 1)
        mark(strings, 2)
        mark(keywords, 4)
        mark(numbers, 8)
        mark(types, 16)
        mark(calls, 32)
        if source.isEmpty then spans.add(java.util.Collections.emptyList(), 0)
        else
          var start = 0
          var i = 1
          while i <= source.length do
            if i == source.length || marks(i) != marks(start) then
              val styles = new java.util.ArrayList[String]()
              if (marks(start) & 1) != 0 then styles.add("comment")
              if (marks(start) & 2) != 0 then styles.add("string")
              if (marks(start) & 4) != 0 then styles.add("keyword")
              if (marks(start) & 8) != 0 then styles.add("number")
              if styles.isEmpty then
                if (marks(start) & 32) != 0 then styles.add("call")
                else if (marks(start) & 16) != 0 then styles.add("type-name")
              spans.add(styles, i - start)
              start = i
            i += 1
        spans.create()
      }
    )

  /** The file name decides how web languages are read; other languages share one set of rules. */
  def compute(file: String, language: Language, code: String): StyleSpans[Collection[String]] =
    LanguageSupport.of(language).colours match
      case Some(colours) =>
        cache.computeIfAbsent(language.extension + 0.toChar + code, _ => spans(colours(code)))
      case None => WebKind.of(file).orElse(WebKind.of(language)) match
          case Some(kind) =>
            cache.computeIfAbsent(kind.ordinal.toString + 0.toChar + code, _ => WebCode.colours(kind, code))
          case None => compute(code)

  /** Colours from a plugin: patterns with a style, the first match wins. */
  def compute(code: String, rules: Vector[(Pattern, String)]): StyleSpans[Collection[String]] =
    val styles = Array.fill[String](code.length)(null)
    rules.foreach { (pattern, style) =>
      val matcher = pattern.matcher(code)
      while matcher.find() do
        (matcher.start() until matcher.end()).foreach(i => if styles(i) == null then styles(i) = style)
    }
    spans(styles)
  private def spans(styles: Array[String]): StyleSpans[Collection[String]] =
    val spans = new org.fxmisc.richtext.model.StyleSpansBuilder[Collection[String]]()
    var start = 0
    if styles.isEmpty then spans.add(java.util.Collections.emptyList(), 0)
    (1 to styles.length).foreach { i =>
      if i == styles.length || styles(i) != styles(start) then
        spans.add(
          Option(styles(start)).fold(java.util.Collections.emptyList[String]())(java.util.List.of(_)),
          i - start
        )
        start = i
    }
    spans.create()

  def spans(
    file: String,
    language: Language,
    code: String,
    rules: Option[Vector[(Pattern, String)]]
  ): StyleSpans[Collection[String]] =
    rules.fold(compute(file, language, code))(compute(code, _))

  /** The part of a text of `length` whose colours differ, as from and to. None when nothing does. */
  def changed(old: StyleSpans[Collection[String]], made: StyleSpans[Collection[String]]): Option[(Int, Int)] =
    def same(fromEnd: Boolean, most: Int): Int =
      def span(spans: StyleSpans[Collection[String]], i: Int) =
        spans.getStyleSpan(if fromEnd then spans.getSpanCount - 1 - i else i)
      var (count, i, going) = (0, 0, true)
      while going && i < old.getSpanCount && i < made.getSpanCount do
        val (one, two) = (span(old, i), span(made, i))
        if one.getStyle != two.getStyle then going = false
        else
          count += one.getLength.min(two.getLength)
          going = one.getLength == two.getLength
        i += 1
      count.min(most)
    val before = same(false, made.length)
    Option.when(before < made.length)(before -> (made.length - same(true, made.length - before)))

  def applyAsync(
    file: String,
    language: Language,
    code: String,
    generation: Long,
    current: () => Long,
    apply: StyleSpans[Collection[String]] => Unit,
    rules: Option[Vector[(Pattern, String)]] = None
  ): Unit =
    CompletableFuture.supplyAsync(() => spans(file, language, code, rules)).thenAccept(spans =>
      Platform.runLater(() => if generation == current() then apply(spans))
    )
