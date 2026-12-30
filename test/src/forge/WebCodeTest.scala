package forge

import munit.FunSuite

class WebCodeTest extends FunSuite:
  private def styles(kind: WebKind, code: String): Vector[(String, String)] =
    var at = 0
    val result = Vector.newBuilder[(String, String)]
    WebCode.colours(kind, code).forEach { span =>
      result +=
        code.substring(at, at + span.getLength) -> (if span.getStyle.isEmpty then "" else span.getStyle.iterator.next())
      at += span.getLength
    }
    assertEquals(at, code.length)
    result.result()
  private def has(kind: WebKind, code: String)(parts: (String, String)*): Unit =
    val found = styles(kind, code)
    parts.foreach(part => assert(found.contains(part), s"$part is not in $found"))

  test("JavaScript: words, strings, comments, regular expressions") {
    has(WebKind.Script, "const n = 1_000; // it's\nlog(`a ${b(\"x\")} c`)")(
      "const" -> "keyword",
      "1_000" -> "number",
      "// it's" -> "comment",
      "log" -> "call",
      "`a " -> "string",
      "b" -> "call",
      "\"x\"" -> "string",
      " c`" -> "string"
    )
    has(WebKind.Script, "x = /[/\"]+/g.test(s); y = a / b / c")("/[/\"]+/g" -> "string", "test" -> "call")
    assert(!styles(WebKind.Script, "y = a / b / c").exists(_._2 == "string"))
    has(WebKind.Script, "x.default(1)")("default" -> "call")
  }
  test("tags in JSX and TSX") {
    val code = "const a = <App.Bar title=\"it\" on={() => go(1)}>Don't {name} <br/></App.Bar>;\nconst b = 1 < 2;"
    has(WebKind.Script, code)(
      "<App.Bar" -> "keyword",
      "title" -> "type-name",
      "\"it\"" -> "string",
      "go" -> "call",
      "Don't {name} " -> "",
      "<br/></App.Bar>" -> "keyword"
    )
    assertEquals(WebCode.mask(WebKind.Script, "f(<p>don't (</p>)"), "f(<p>       </p>)")
    // Types in <> are no tags.
    Vector(
      "const f = <T,>(x: T) => x; const s = \"a\"",
      "const f = <T extends A>(x: T) => x; const s = \"a\"",
      "const m = new Map<string, number>(); const s = \"a\""
    ).foreach(code => has(WebKind.Tsx, code)("\"a\"" -> "string", "const" -> "keyword"))
    has(
      WebKind.TypeScript,
      "const x = <string>value; type A = 1; const type = 2"
    )("string" -> "keyword", "type" -> "keyword", "const" -> "keyword")
  }
  test("HTML with script and style, CSS and JSON") {
    has(
      WebKind.Html,
      "<!-- a --><p class=\"b\">it's (</p><script>const a = 1</script><style>.x { color: #fff }</style>"
    )(
      "<!-- a -->" -> "comment",
      "<p" -> "keyword",
      "class" -> "type-name",
      "</p><script>const" -> "keyword",
      "1" -> "number",
      "color" -> "type-name",
      "#fff" -> "number"
    )
    has(WebKind.Scss, "$a: 1px; // c\n@media (min-width: 2px) { a:hover { margin: calc(1px) } }")(
      "$a" -> "type-name",
      "// c" -> "comment",
      "@media" -> "keyword",
      "1px" -> "number",
      "margin" -> "type-name",
      "calc" -> "call"
    )
    has(
      WebKind.Json,
      "{\"a\": [true, \"b\", 1.5]} // c"
    )("\"a\"" -> "type-name", "true" -> "keyword", "\"b\"" -> "string", "1.5" -> "number", "// c" -> "comment")
  }
  test("the end tag comes only where it is missing") {
    def close(kind: WebKind, code: String) = {
      val at = code.indexOf('|'); WebCode.closing(kind, code.replace("|", ""), at)
    }
    assertEquals(close(WebKind.Tsx, "return <div>|;"), Some("</div>"))
    assertEquals(close(WebKind.Tsx, "return <a><b>|</a>"), Some("</b>"))
    assertEquals(close(WebKind.Tsx, "return <>|"), Some("</>"))
    assertEquals(close(WebKind.Tsx, "return <a href={() => 1}>|"), Some("</a>"))
    assertEquals(close(WebKind.Tsx, "return <a>|</a>"), None)
    assertEquals(close(WebKind.Tsx, "const f = a =>|"), None)
    assertEquals(close(WebKind.Tsx, "const m = new Map<string>|"), None)
    assertEquals(close(WebKind.Tsx, "if (a <b && c >| d)"), None)
    assertEquals(close(WebKind.TypeScript, "const x = <string>|"), None)
    assertEquals(close(WebKind.Html, "<ul><li>|</ul>"), Some("</li>"))
    assertEquals(close(WebKind.Html, "<p>a<br>|</p>"), None)
  }
  test("nothing makes the reader stop, even half of a file") {
    val code =
      "import a, { type B } from \"b\";\nconst x = `a ${`b ${c}`} /`;\nexport default () => <A b={<C/>} {...d}>{e.map(f => <G key={f}>h</G>)}</A>;\n// é\n/* z"
    for kind <- WebKind.values; end <- 0 to code.length do
      WebCode.mask(kind, code.take(end))
      WebCode.mask(kind, code.drop(end))
    assertEquals(WebCode.mask(WebKind.Tsx, "<a>" * 5000).length, 15000)
  }
  test("real files of a project have no false problems") {
    sys.env.get("AIVRELON_WEB_PROJECT").foreach { root =>
      val files = Project.scan(java.nio.file.Path.of(root))
      files.files.filter(file => WebKind.of(file.name).nonEmpty && !file.name.endsWith("lock.json")).foreach { file =>
        val code = files.peek(file)
        if file.language != Language.Html then
          assertEquals(
            DiagnosticsEngine.analyze(code, CodeText.mask(file.name, file.language, code)),
            Vector.empty,
            file.name
          )
        Folds.of(file.name, file.language, code)
      }
    }
  }
  test("folding") {
    assertEquals(
      Folds.of("a.ts", Language.TypeScript, "function a() {\n  b({\n    c\n  })\n}\nconst x = {\n}"),
      Map(0 -> 3, 1 -> 2)
    )
    assertEquals(Folds.of("a.html", Language.Html, "<ul>\n  <li>a</li>\n  <li>b</li>\n</ul>"), Map(0 -> 2))
    assertEquals(Folds.of("a.py", Language.Python, "def a():\n    b\n\n    c\n\nd = 1"), Map(0 -> 3))
    assertEquals(Folds.of("a.css", Language.Css, "a {\n  b: c;\n}"), Map(0 -> 1))
  }
  test("imports of JavaScript") {
    val code =
      "\"use client\";\nimport z from \"z\";\nimport a from \"a\";\nimport \"./style.css\";\nimport {\n  b,\n} from \"b\";\n\nimport(\"c\");"
    assertEquals(Imports.block(Language.JavaScript, code), Some(ImportBlock(1, 6, 4)))
    assertEquals(
      Imports.organize(Language.JavaScript, code).linesIterator.toVector.slice(1, 4),
      Vector("import a from \"a\";", "import z from \"z\";", "import \"./style.css\";")
    )
  }
  test("comments in formats without a line mark") {
    val lines = Vector("  <p>a</p>", "", "  <b/>")
    val pair = TextTools.commentPair("a.html").get
    assertEquals(TextTools.toggleComment(lines, pair), Vector("  <!-- <p>a</p> -->", "", "  <!-- <b/> -->"))
    assertEquals(TextTools.toggleComment(TextTools.toggleComment(lines, pair), pair), lines)
    assertEquals(TextTools.commentMark("a.scss", Language.Css), Some("//"))
    assertEquals(TextTools.commentPair("a.css"), Some("/* " -> " */"))
  }
  test("Node.js runs files without tags and without a page") {
    assert(EntryPoint.runnable(SourceFile("src/a.ts", Language.TypeScript, "console.log(1)")))
    assert(!EntryPoint.runnable(SourceFile("src/a.tsx", Language.TypeScript, "console.log(1)")))
    assert(!EntryPoint.runnable(SourceFile("a.js", Language.JavaScript, "document.title = 1")))
    assert(!EntryPoint.runnable(SourceFile("a.js", Language.JavaScript, "const a = <A/>")))
  }
