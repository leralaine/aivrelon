package forge

import java.nio.file.{Files, Path}

/** Every language has its support, and what it says is what the readers, the imports and the settings do. */
class LanguageSupportTest extends munit.FunSuite:
  test("every language has exactly one entry") {
    assertEquals(LanguageSupport.all.map(_.language).sortBy(_.ordinal), Language.values.toVector)
  }

  test("comments, imports and the debugger follow the entry") {
    assert(Lexer.read(Language.Kotlin, "/* a /* b */ c */ x").head.to > 12, "Kotlin nests comments")
    assertEquals(Lexer.read(Language.Java, "/* a /* b */ c */ x").head.to, 12)
    assert(Lexer.read(Language.Python, "// not a comment").forall(!_.comment))
    assert(LanguageSupport.of(Language.Rust).imports("pub(crate) use std::io;"))
    assert(!LanguageSupport.of(Language.Json).imports("import x"))
    assertEquals(
      Language.values.toVector.filter(LanguageSupport.of(_).debugger).map(_.title),
      Vector("Java", "Kotlin", "Scala", "Python", "JavaScript", "TypeScript")
    )
    assertEquals(Abilities.of(Language.Go), "Colours · completion of words · run · no debugger")
  }

  test("every language walks through the registry to its own implementation and its way to run") {
    val samples = Map(
      Language.Swift -> ("main.swift", "@main struct App { static func main() {} }"),
      Language.Cpp -> ("a.cpp", "int main() { return 0; }"),
      Language.Java -> ("A.java", "class A { public static void main(String[] args) {} }"),
      Language.Kotlin -> ("a.kt", "fun main() {}"),
      Language.Scala -> ("a.scala", "@main def go(): Unit = ()"),
      Language.Go -> ("a.go", "package main\nfunc main() {}"),
      Language.Rust -> ("a.rs", "fn main() {}"),
      Language.Python -> ("a.py", "if __name__ == '__main__':\n    pass"),
      Language.CSharp -> ("Program.cs", "System.Console.WriteLine(1);"),
      Language.JavaScript -> ("main.js", "console.log(1)"),
      Language.TypeScript -> ("main.ts", "console.log(1)")
    )
    Language.values.foreach { language =>
      val support = LanguageSupport.of(language)
      assertEquals(support.language, language)
      assert(LanguageSupport.all.count(_ eq support) == 1, language.title + " shares its implementation")
      val running = support.running
      samples.get(language) match
        case Some((name, code)) =>
          val file = SourceFile(name, language, code)
          assert(running.runnable(file) && running.starts(file), language.title + " sees its main")
          assert(EntryPoint.commands(file).nonEmpty, language.title + " runs alone")
          assert(!running.runnable(SourceFile(name, language, "")), language.title + " runs an empty file")
        case None =>
          val file = SourceFile("a." + language.extension, language, "fun main() {} int main() {}")
          assert(running eq Running.Never, language.title + " has something to run")
          assert(!EntryPoint.runnable(file))
          intercept[IllegalArgumentException](EntryPoint.commands(file))
    }
    val jvm = Language.values.toVector.filter(language =>
      LanguageSupport.of(language).running.mainClass(SourceFile("a", language, "")).nonEmpty
    )
    assertEquals(jvm, Vector(Language.Java, Language.Kotlin, Language.Scala))
    assertEquals(
      Language.values.toVector.filter(LanguageSupport.of(_).running.worksheet.nonEmpty),
      Vector(Language.Scala)
    )
  }

  test("a script runs in its Node.js package, a .NET file through its project") {
    val root = Files.createTempDirectory("aivrelon-node-").toRealPath()
    val script = root.resolve("web/src/main.js")
    val file = SourceFile("web/src/main.js", Language.JavaScript, "console.log(1)")
    val node = NodeProject(root.resolve("web"), "web", Vector.empty, Vector.empty, PackageManager.Npm)
    assertEquals(
      InPlace.of(file, script, root, models = ProjectModels(nodes = Vector(node))),
      Some(root.resolve("web") -> Vector(Vector("node", "src/main.js")))
    )
    assertEquals(InPlace.of(file, script, root), Some(root -> Vector(Vector("node", "web/src/main.js"))))
    assertEquals(LanguageSupport.of(Language.TypeScript).running.title(file), "node web/src/main.js")
    val csharp = LanguageSupport.of(Language.CSharp).running
    assert(!csharp.byBuild(None, ProjectModels()))
    assert(csharp.byBuild(None, ProjectModels(dotnet = Some(Dotnet(root, None, Vector.empty)))))
    val javaRuns = LanguageSupport.of(Language.Java).running
    assert(!javaRuns.byBuild(None, ProjectModels(dotnet = Some(Dotnet(root, None, Vector.empty)))))
  }

  test("the moved parts name no language outside the registry") {
    val language = raw"\bLanguage\.(?!of\b|values\b)[A-Z]\w*".r
    Vector(
      "Launch",
      "FindMain",
      "JavaProgram",
      "IdeDebugging",
      "Debuggers",
      "Lexer",
      "Folds",
      "WebCode",
      "SyntaxHighlighter",
      "Outline",
      "Structural",
      "Replacement",
      "AppMenu",
      "JvmHelp"
    ).foreach { name =>
      val text = Files.readString(Path.of("src/forge", name + ".scala"))
      assertEquals(language.findAllIn(text).toVector, Vector.empty, name)
    }
    // Diagnostics (aivrelon-151): neither a language nor the extension of its files.
    val extension = raw""""\.(java|kts?|py|scala|[cm]?[jt]sx?|cs)"""".r
    Vector(
      "Analyzer",
      "CheckerState",
      "Naming",
      "Firewall",
      "ArchitectureChanges",
      "IdeCodeNavigation",
      "IdeMenus",
      "IdeRunning",
      "IdeEditor",
      "IdeBottomPanel",
      "Workflow",
      // Completion and imports (aivrelon-153).
      "EditorIntelligence",
      "IdeCompletion",
      "WebSnippets",
      "Imports",
      "EditorImports",
      // Formatting and refactoring (aivrelon-154).
      "Reformat",
      "SymbolIndex",
      "JavaCode"
    ).foreach { name =>
      val text = Files.readString(Path.of("src/forge", name + ".scala"))
      assertEquals((language.findAllIn(text) ++ extension.findAllIn(text)).toVector, Vector.empty, name)
    }
    // The window asks the registry: a language is added without editing it (R1 2.3, done in aivrelon-154).
    val window = Files.list(Path.of("src/forge")).toArray.toVector.map(_.asInstanceOf[Path])
      .filter(path => path.getFileName.toString.matches("(Ide\\w*|ForgeIde)\\.scala"))
    // The files are found at all; R1 2.1 moves parts of the window out of them into components, so their number falls.
    assert(window.size > 10, window)
    window.foreach { path =>
      val text = Files.readString(path)
      assertEquals((language.findAllIn(text) ++ extension.findAllIn(text)).toVector, Vector.empty, path.toString)
    }
    def parts(file: String, starts: String*) =
      val text = Files.readString(Path.of("src/forge", file))
      starts.map { start =>
        assert(text.contains(start), file + " has no " + start)
        text.drop(text.indexOf(start)).split("\n  (private|override|def )").head
      }
    (parts("IdeRunning.scala", "def runProgram", "def run(", "def runWorksheet") ++
      parts("IdeEditor.scala", "def askCondition") ++
      parts("IdeProjects.scala", "def program(file: Path)") ++
      parts("Cli.scala", "case (\"problems\", Vector())", "case (\"symbols\", _)"))
      .foreach(part => assertEquals(language.findAllIn(part).toVector, Vector.empty, part.linesIterator.next()))
  }

  test("formatting and refactoring come from each language") {
    def having(part: LanguageSupport => Boolean) = Language.values.toVector.filter(one => part(LanguageSupport.of(one)))
    assertEquals(having(_.refactoring.layout.nonEmpty), Vector(Language.Java, Language.Kotlin))
    assertEquals(having(_.refactoring.symbols.nonEmpty), Vector(Language.Java))
    assertEquals(having(_.refactoring.deletes.nonEmpty), Vector(Language.Java))
    assertEquals(having(_.refactoring.signatures.nonEmpty), Vector(Language.Java))
    assertEquals(having(!_.refactoring.duplicates), Vector(Language.Text))
    assertEquals(having(_.importing.removesUnused), Vector(Language.Java, Language.Kotlin, Language.Go))
    // A language that says it removes nothing indeed leaves the imports as they are.
    val unused = "import java.util.List;\nimport os\nimport \"fmt\"\nclass A {}\n"
    Language.values.filterNot(LanguageSupport.of(_).importing.removesUnused).foreach(one =>
      assertEquals(LanguageSupport.of(one).importing.removeUnused(unused), unused, one.title)
    )
    assertEquals(LanguageSupport.titles(_.refactoring.layout.nonEmpty), "Java and Kotlin")
    assertEquals(LanguageSupport.titles(_ => false), "no language")
    assert(Reformat(
      Analyzer.Source("a.py", Language.Python, "x=1"),
      Vector.empty
    ).left.exists(_.endsWith("Java and Kotlin")))
    // A rename reaches the files that see each other's classes.
    assert(LanguageSupport.related(Language.Java, Language.Kotlin))
    assert(!LanguageSupport.related(Language.Java, Language.Scala) &&
      !LanguageSupport.related(Language.Java, Language.CSharp))
    assert(!LanguageSupport.related(Language.Python, Language.Python))
    // Run Tests, the backend map and the first file of a project.
    assertEquals(having(_.running.tests == Testing.Build), Vector(Language.Java, Language.Kotlin, Language.Python))
    assertEquals(having(_.running.tests == Testing.Dotnet), Vector(Language.CSharp))
    assertEquals(having(_.running.traced), Vector(Language.Java, Language.Kotlin, Language.Scala, Language.Python))
    assertEquals(LanguageSupport.named("src/a/Main.java").map(_.language), Some(Language.Java))
    assertEquals(LanguageSupport.named("C:\\app\\Program.CS").map(_.language), Some(Language.CSharp))
    assertEquals(LanguageSupport.named("src.d/Makefile"), None)
    // Plain text has no extension of its own in `Language.of`: a project reads it as the file's fallback.
    val order = Vector("README.txt", "package.json", "index.html", "Main.java", "Program.cs")
      .map(name => name -> LanguageSupport.named(name).getOrElse(TextLanguage).openOrder(name))
    assertEquals(
      order.sortBy(_._2).map(_._1),
      Vector("Program.cs", "Main.java", "package.json", "index.html", "README.txt")
    )
  }

  test("diagnostics and code servers come from each language") {
    def having(part: Diagnostics => Boolean) =
      Language.values.toVector.filter(one => part(LanguageSupport.of(one).diagnostics))
    assertEquals(
      having(_.analyzed),
      Vector(Language.Java, Language.Kotlin, Language.Python, Language.JavaScript, Language.TypeScript)
    )
    assertEquals(having(_.analyzer.contains(Analyzer.Jvm)), Vector(Language.Java, Language.Kotlin))
    assertEquals(having(_.live), Vector(Language.Java, Language.Kotlin))
    assertEquals(having(_.download.nonEmpty), Vector(Language.Java, Language.Kotlin))
    assertEquals(having(_.parser.nonEmpty), Vector(Language.Java))
    assertEquals(having(_.semicolons), Vector(Language.Java))
    assertEquals(having(_.naming.nonEmpty), Vector(Language.Java, Language.Kotlin))
    assertEquals(having(!_.brackets), Vector(Language.Html))
    assertEquals(having(_.projectChecks.nonEmpty), Vector(Language.Python))
    assertEquals(having(_.compilerCheck.nonEmpty), Vector(Language.Scala))
    assertEquals(having(_.packages.nonEmpty), Vector(Language.Java, Language.Kotlin))
    assertEquals(
      Language.values.toVector.flatMap(one => LanguageSupport.of(one).diagnostics.linter.map(one -> _)),
      Vector(Language.Python -> Linter.Ruff, Language.JavaScript -> Linter.Eslint, Language.TypeScript -> Linter.Eslint)
    )
    assertEquals(LanguageSupport.of(Language.Html).diagnostics.definition, Definition.Tag(Language.TypeScript))
    assertEquals(LanguageSupport.of(Language.Java).diagnostics.download.map(_.title), Some("Java Code Help"))
    // A program is started only with what the project has.
    val file = Files.createTempFile("aivrelon-help", ".cs")
    val place = HelpPlace(None, ProjectModels(), _ => true, () => None, Some("C# server" -> Vector("server")))
    assertEquals(LanguageSupport.of(Language.CSharp).diagnostics.server(file, place), None)
    assertEquals(LanguageSupport.of(Language.Java).diagnostics.server(file, place), None)
    assertEquals(LanguageSupport.of(Language.Text).diagnostics.server(file, place), None)
    // Analyze Project, the agents and the workflows ask one place.
    assert(Analyzer.reads(Language.Python) && !Analyzer.reads(Language.Scala))
    // The architecture checks read sources of Java and Kotlin, not build scripts.
    assert(Firewall.source("src/a/B.java") && Firewall.source("src/a/B.kt"))
    assert(!Firewall.source("build.gradle.kts") && !Firewall.source("a/b.py") && !Firewall.source("java"))
    assertEquals(Firewall.syntax("build.gradle.kts"), Some(PackageSyntax.Lines))
  }

  test("debugging, lexing, folds and web readers come from each language") {
    assertEquals(IdeDebugging.debuggable, "Java, Kotlin, Scala, Python, JavaScript and TypeScript")
    def engine(language: Language) = LanguageSupport.of(language).debugging.map(_.engine)
    assertEquals(
      Language.values.toVector.filter(engine(_).contains(DebugEngine.Jvm)),
      Vector(Language.Java, Language.Kotlin, Language.Scala)
    )
    assertEquals(engine(Language.Python), Some(DebugEngine.Python))
    assertEquals(engine(Language.TypeScript), Some(DebugEngine.Node))
    assert(LanguageSupport.of(Language.Kotlin).debugging.get.places(Path.of("a/B.kt")))
    assert(!LanguageSupport.of(Language.Kotlin).debugging.get.places(Path.of("build.gradle.kts")))
    assert(!LanguageSupport.of(Language.Scala).debugging.get.places(Path.of("A.scala")))
    assert(LanguageSupport.of(Language.Scala).debugging.get.conditionHint.contains("order.name"))
    assertEquals(
      Language.values.toVector.map(language => language -> LanguageSupport.of(language).webKind).collect {
        case (language, Some(kind)) => language -> kind
      },
      Vector(
        Language.JavaScript -> WebKind.Script,
        Language.TypeScript -> WebKind.Tsx,
        Language.Html -> WebKind.Html,
        Language.Css -> WebKind.Scss,
        Language.Json -> WebKind.Json
      )
    )
    assertEquals(Language.values.toVector.filter(LanguageSupport.of(_).masker.nonEmpty), Vector(Language.CSharp))
    assertEquals(Language.values.toVector.filter(LanguageSupport.of(_).colours.nonEmpty), Vector(Language.CSharp))
    assertEquals(
      Language.values.toVector.filter(LanguageSupport.of(_).folding != Folding.Brackets),
      Vector(Language.Python, Language.Text)
    )
    assertEquals(Language.values.toVector.filter(LanguageSupport.of(_).lexing.hashComments), Vector(Language.Python))
    assertEquals(
      Language.values.toVector.filterNot(LanguageSupport.of(_).lexing.tripleQuotes),
      Vector(Language.Cpp, Language.Go, Language.Rust)
    )
    assertEquals(Outline.of("A.java", "class A { void go() {} }").map(_._1), Vector("A", "go()"))
    assertEquals(CompletionEngine.inText(Language.Rust, "fn a<'a>("), false)
  }

  test("completion and imports come from each language") {
    def completing(part: Completing => Boolean) =
      Language.values.toVector.filter(one => part(LanguageSupport.of(one).completing))
    def importing(part: Importing => Boolean) =
      Language.values.toVector.filter(one => part(LanguageSupport.of(one).importing))
    assertEquals(
      completing(!_.common),
      Vector(Language.CSharp, Language.JavaScript, Language.TypeScript, Language.Html, Language.Css, Language.Json)
    )
    assertEquals(completing(!_.whileTyping), Vector(Language.Json, Language.Text))
    assertEquals(completing(_.libraries), Vector(Language.JavaScript, Language.TypeScript))
    assertEquals(
      completing(_.templates.nonEmpty),
      Vector(Language.Java, Language.Kotlin, Language.Scala, Language.Go, Language.Python)
    )
    assertEquals(completing(_.words.isEmpty), Vector(Language.Json, Language.Text))
    // TypeScript has the words of JavaScript and its own.
    val script = LanguageSupport.of(Language.JavaScript).completing.words.map(_.label)
    val typed = LanguageSupport.of(Language.TypeScript).completing.words.map(_.label)
    assertEquals(typed.take(script.size), script)
    assertEquals(typed.drop(script.size), Vector("interface", "type", "enum"))
    assertEquals(CompletionEngine.predict(Language.TypeScript, "if (ready)"), Some(" {\n    \n}"))
    assertEquals(CompletionEngine.predict(Language.CSharp, "System.out."), None)
    assertEquals(CompletionEngine.predict(Language.Kotlin, "fun go()"), Some(" {\n    \n}"))
    assertEquals(CompletionEngine.completions(Language.Text, "prin").map(_.label), Vector("println"))

    assertEquals(importing(!_.written), Vector(Language.Html, Language.Css, Language.Json, Language.Text))
    assertEquals(importing(_.classImports), Vector(Language.Java, Language.Kotlin))
    assertEquals(importing(_.semicolon), Vector(Language.Java))
    assertEquals(importing(!_.brackets), Vector(Language.Cpp))
    assertEquals(importing(_.lists), Vector(Language.Go))
    assertEquals(importing(_.commentsAbove), Vector(Language.Python))
    assertEquals(importing(_.ending == ImportEnd.Backslash), Vector(Language.Python))
    assertEquals(importing(_.ending == ImportEnd.Semicolon), Vector(Language.Rust))
    assertEquals(
      Language.values.toVector.flatMap(one => LanguageSupport.of(one).importing.classes.map(one -> _)),
      Vector(Language.Java -> ClassSpace.Jvm, Language.Kotlin -> ClassSpace.Jvm, Language.CSharp -> ClassSpace.Dotnet)
    )
    assert(LanguageSupport.of(Language.Kotlin).importing.builtIn("MutableList"))
    assert(!LanguageSupport.of(Language.Java).importing.builtIn("MutableList"))
    assert(ClassIndex.standard(Language.Kotlin).find("Random").contains("kotlin.random.Random"))
    assert(ClassIndex.standard(Language.Java).find("Random") == Vector("java.util.Random"))
    assert(ClassIndex.standard(Language.CSharp).find("List").exists(_.startsWith("System.")))
    assertEquals(ClassIndex.standard(Language.Go), ClassIndex.empty)
    // Only the build files of .NET tell what every C# file sees.
    val builds =
      Vector("app.csproj" ->
        (() => Some("<Project Sdk=\"Microsoft.NET.Sdk.Web\"><ImplicitUsings>enable</ImplicitUsings>")))
    assert(LanguageSupport.of(Language.CSharp).importing.everywhere(builds).exists(_.imported.nonEmpty))
    assertEquals(LanguageSupport.of(Language.Java).importing.everywhere(builds), None)
    // Nothing in a page is an import, however it starts.
    assertEquals(Imports.block(Language.Text, "import a.b.C\nimport d.E"), None)
    assertEquals(Imports.put(Language.Swift, "let a = 1", "Foundation", StarLimits()), "let a = 1")
    // React pieces know typed files by their kind.
    val react = Vector(WebLibrary.React)
    def component(file: String) =
      WebSnippets.of(react, TestRunner.Node, file).find(_.label == "component").map(_.insert.contains("Props"))
    assertEquals(component("src/App.tsx"), Some(true))
    assertEquals(component("src/App.jsx"), Some(false))
    assertEquals(component("src/App.js"), Some(false))
    assertEquals(component("src/useThing.ts"), Some(true))
    assertEquals(component("src/App.ts"), None)
  }
