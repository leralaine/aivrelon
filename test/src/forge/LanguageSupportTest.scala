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
      "Workflow"
    ).foreach { name =>
      val text = Files.readString(Path.of("src/forge", name + ".scala"))
      assertEquals((language.findAllIn(text) ++ extension.findAllIn(text)).toVector, Vector.empty, name)
    }
    def parts(file: String, starts: String*) =
      val text = Files.readString(Path.of("src/forge", file))
      starts.map { start =>
        assert(text.contains(start), file + " has no " + start)
        text.drop(text.indexOf(start)).split("\n  (private|override|def )").head
      }
    (parts("IdeRunning.scala", "def runProgram", "def run(", "def runWorksheet") ++
      parts("IdeEditor.scala", "def askCondition") ++
      parts("EditorIntelligence.scala", "def inText", "def analyze(code: String, language") ++
      parts("Imports.scala", "object CodeText") ++
      parts("IdeProjects.scala", "def program(file: Path)") ++
      parts("Cli.scala", "case (\"problems\", Vector())"))
      .foreach(part => assertEquals(language.findAllIn(part).toVector, Vector.empty, part.linesIterator.next()))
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
