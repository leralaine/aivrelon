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

  test("Run names no language outside the registry") {
    val language = raw"\bLanguage\.(?!of\b|values\b)[A-Z]\w*".r
    Vector("Launch.scala", "FindMain.scala").foreach { name =>
      val text = Files.readString(Path.of("src/forge", name))
      assertEquals(language.findAllIn(text).toVector, Vector.empty, name)
    }
    val running = Files.readString(Path.of("src/forge/IdeRunning.scala"))
    val runParts = Vector("def runProgram", "def run(", "def runWorksheet").map(start =>
      running.drop(running.indexOf(start)).split("\n  private").head
    )
    runParts.foreach(part => assertEquals(language.findAllIn(part).toVector, Vector.empty, part.linesIterator.next()))
  }
