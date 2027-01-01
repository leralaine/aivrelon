package forge

import java.nio.file.{Files, Path}
import Completion.snippet

// Python, C#, JavaScript and TypeScript: a program runs through its tool (python, dotnet, node), not as a file of its
// own.

object PythonLanguage extends LanguageSupport:
  val language = Language.Python
  val lexing = Lexing(slashComments = false, hashComments = true, apostropheStrings = true)
  def imports(text: String): Boolean = text.matches("(import|from)\\s.*")
  override val debugging = Some(new Debugging:
    val engine = DebugEngine.Python)
  override val folding = Folding.Indent
  val abilities = "Run · debug · tests · coverage · exact errors with tools you install"

  override val diagnostics: Diagnostics = new Diagnostics:
    override val analyzer = Some(Analyzer.Python)
    override def server(file: Path, at: HelpPlace) = at.root.flatMap(root => PythonHelp.server(root, at.trusted(root)))
    override val linter = Some(Linter.Ruff)
    override def merged(exact: Vector[Diagnostic], lint: Vector[Diagnostic]) = PythonHelp.merge(exact, lint)
    override def projectChecks = Some(ProjectChecks(
      "Python",
      "Ruff and basedpyright find mistakes before the program runs and mend many of them.\n" +
        "They are downloaded from PyPI into " + PythonHelp.home + " (about 80 MB).",
      () => PythonHelp.installed,
      PythonHelp.install,
      PythonHelp.check,
      Vector("Ruff", "basedpyright")
    ))

  override val completing: Completing = new Completing:
    override val words = Vector(
      Completion("def", "def name():\n    ", "Python function"),
      Completion("class", "class Name:\n    ", "Python class"),
      Completion("fastapi", "@app.get(\"/\")\ndef endpoint():\n    return {}", "FastAPI endpoint"),
      Completion("flask", "@app.route(\"/\")\ndef endpoint():\n    return {}", "Flask route"),
      Completion("django", "def view(request):\n    return HttpResponse(\"\")", "Django view"),
      Completion("pytest", "def test_example():\n    assert True", "Pytest test")
    )
    override val templates = Vector(snippet("main", "if __name__ == \"__main__\":\n    $END$", "Start of a program"))
  override val importing: Importing = new Importing:
    override def ending = ImportEnd.Backslash
    // It has to come first.
    override def stays(text: String): Boolean = text.contains("__future__")
    override def commentsAbove = true
    override def missing(code: String, index: ClassIndex, only: String => Boolean) =
      ImportTables.modules(language, code, only)
    // The choice is the whole line.
    override def put(code: String, path: String, limits: StarLimits): String = Imports.insertLine(language, code, path)

  override val running: Running = new Running:
    override def tests = Testing.Build
    override def traced = true
    override def runnable(file: SourceFile): Boolean =
      """(?m)^if\s+__name__\s*==\s*['"]__main__['"]\s*:""".r
        .findFirstIn(file.code.replaceAll("(?s)\"\"\".*?\"\"\"|'''.*?'''", "")).isDefined

    override def alone(file: SourceFile): List[Seq[String]] = List(Seq(PythonHome.name, "-u", Running.name(file)))

    // The nearest `.venv` above the file holds the project's packages; the program runs from there.
    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      val home = Iterator.iterate(path.getParent)(_.getParent).takeWhile(at => at != null && at.startsWith(root))
        .find(at => Files.isDirectory(at.resolve(".venv"))).getOrElse(root)
      Some(home -> Vector(Vector(PythonHome.of(home), "-u", home.relativize(path).toString)))

object CSharpLanguage extends LanguageSupport:
  val language = Language.CSharp
  val lexing = Lexing(slashComments = true, verbatim = true)
  def imports(text: String): Boolean = CSharp.isUsing(text)
  // Its strings hold code, which its own reader knows.
  override val masker = Some(CSharp.mask)
  override val colours = Some(CSharp.styles)
  val abilities = "Run · tests · exact hints with a server you install · no debugger"

  override val diagnostics: Diagnostics = new Diagnostics:
    // A file outside the .NET projects is not known to the server.
    override def server(file: Path, at: HelpPlace) =
      if !at.models.dotnet.exists(_.of(file).nonEmpty) then None
      else
        val root = at.root.getOrElse(file.getParent)
        at.csharp.map((title, command) => HelpProgram("csharp", title, true, () => Dotnet.startServer(root, command)))
    override def serverNotice(title: String): String =
      s"Exact hints and errors come from $title. It loads this project, and code of the project may run."

  override val completing: Completing = new Completing:
    override def common = false
    override val words = Vector(
      snippet("class", "public class $Name$\n{\n    $END$\n}", "Class", "Name" -> "Name"),
      snippet(
        "record",
        "public record $Name$($Type$ $Value$);",
        "Record",
        "Name" -> "Name",
        "Type" -> "string",
        "Value" -> "Value"
      ),
      snippet("interface", "public interface I$Name$\n{\n    $END$\n}", "Interface", "Name" -> "Name"),
      snippet("enum", "public enum $Name$\n{\n    $END$\n}", "Enum", "Name" -> "Name"),
      snippet("prop", "public $type$ $Name$ { get; set; }", "Property", "type" -> "string", "Name" -> "Name"),
      snippet("ctor", "public $Name$($input$)\n{\n    $END$\n}", "Constructor", "Name" -> "Name", "input" -> ""),
      snippet(
        "method",
        "public $void$ $Name$($input$)\n{\n    $END$\n}",
        "Method",
        "void" -> "void",
        "Name" -> "Name",
        "input" -> ""
      ),
      snippet("main", "public static void Main(string[] args)\n{\n    $END$\n}", "Entry point"),
      snippet("cw", "Console.WriteLine($value$);", "Print a value", "value" -> "value"),
      snippet("if", "if ($condition$)\n{\n    $END$\n}", "Conditional block", "condition" -> "condition"),
      snippet(
        "for",
        "for (var $i$ = 0; $i$ < $count$; $i$++)\n{\n    $END$\n}",
        "Loop with a counter",
        "i" -> "i",
        "count" -> "count"
      ),
      snippet(
        "foreach",
        "foreach (var $item$ in $items$)\n{\n    $END$\n}",
        "Every item of a list",
        "item" -> "item",
        "items" -> "items"
      ),
      snippet(
        "try",
        "try\n{\n    $END$\n}\ncatch (Exception error)\n{\n    Console.Error.WriteLine(error);\n}",
        "Catch an error"
      ),
      snippet(
        "using",
        "using var $file$ = $open$;",
        "Closes at the end of the block",
        "file" -> "file",
        "open" -> "File.OpenRead(path)"
      ),
      snippet(
        "switch",
        "$value$ switch\n{\n    $case$ => $result$,\n    _ => $other$\n}",
        "Switch expression",
        "value" -> "value",
        "case" -> "1",
        "result" -> "\"one\"",
        "other" -> "\"other\""
      ),
      snippet(
        "fact",
        "[Fact]\npublic void $Works$()\n{\n    Assert.Equal($expected$, $actual$);\n}",
        "xUnit test",
        "Works" -> "Works",
        "expected" -> "expected",
        "actual" -> "actual"
      ),
      snippet(
        "mapget",
        "app.MapGet(\"$path$\", () => $result$);",
        "Answer to GET",
        "path" -> "/users",
        "result" -> "Results.Ok()"
      )
    )
  // A .NET project starts in Program.cs.
  override def openOrder(name: String): Int = if name.endsWith("Program.cs") then -1 else 0

  override val importing: Importing = new Importing:
    override def order(text: String): String = CSharp.order(text)
    override def classes = Some(ClassSpace.Dotnet)
    override def standard: ClassIndex = CSharpNames.standard
    override def scan(code: String): ClassIndex.Found = CSharpNames.scan(code)
    // Every file sees these without a line of its own.
    override def everywhere(files: Vector[(String, () => Option[String])]) =
      Some(ClassIndex.Found(
        Set.empty,
        CSharpNames.everywhere(files.collect {
          case (name, text) if name.endsWith(".csproj") || name.endsWith(".props") => text()
        }.flatten)
      ))
    override def missing(code: String, index: ClassIndex, only: String => Boolean) =
      CSharpNames.missing(code, index, only)
    // The class is what the person chose, the namespace is what is written.
    override def put(code: String, path: String, limits: StarLimits): String =
      val text = s"using ${path.take(path.lastIndexOf('.'))};"
      if code.linesIterator.exists(_.trim == text) then code else Imports.insertLine(language, code, text)

  override val running: Running = new Running:
    override def tests = Testing.Dotnet
    override def runnable(file: SourceFile): Boolean =
      Running.found(
        Running.clean(file.code),
        """\bstatic\s+(?:async\s+)?(?:void|int|Task(?:\s*<\s*int\s*>)?)\s+Main\s*\("""
      ) ||
        // Without Main the statements themselves are the program. They come before every type.
        CSharp.mask(file.code).linesIterator.map(_.trim).filterNot(line =>
          line.isEmpty || line.startsWith("#") || line.startsWith("[") || CSharp.isUsing(line)
        ).nextOption().exists(line =>
          !line.matches(
            "(namespace|public|internal|private|protected|abstract|sealed|static|partial|file|readonly|class|struct|interface|enum|record|delegate|extern|unsafe|ref)\\b.*|[{}].*"
          )
        )

    override def alone(file: SourceFile): List[Seq[String]] = List(Seq("dotnet", "run", Running.name(file)))

    // A .NET project starts as a whole: its file with Main is not run alone.
    override def byBuild(path: Option[Path], models: ProjectModels): Boolean =
      models.dotnet.exists(all => path.forall(all.of(_).nonEmpty))

/** JavaScript and TypeScript run with Node.js. */
abstract class NodeLanguage extends LanguageSupport:
  val lexing = Lexing(slashComments = true)
  def imports(text: String): Boolean = text.matches("import\\b\\s*[\\w$*{\"'].*")
  override val debugging = Some(new Debugging:
    val engine = DebugEngine.Node)

  override val diagnostics: Diagnostics = new Diagnostics:
    override val analyzer = Some(Analyzer.Scripts)
    override val linter = Some(Linter.Eslint)
    // The TypeScript of the file's package, else the one of the computer.
    override def server(file: Path, at: HelpPlace) =
      val choice = TypeScript.choose(NodeProject.of(at.models.nodes, file), at.typescript())
      val root = at.root.getOrElse(file.getParent)
      choice match
        case TypeScript.Choice.Own(folder, version) =>
          Some(HelpProgram(folder.toString, "TypeScript " + version, true, () => TypeScript.start(choice, root)))
        case TypeScript.Choice.Shared(program) =>
          Some(HelpProgram(program, "TypeScript", false, () => TypeScript.start(choice, root)))
        case TypeScript.Choice.Missing => None

  override val completing: Completing = new Completing:
    override def common = false
    override val words = NodeLanguage.words ++ extra
    // `if (ready)` is followed by its block.
    override def predict(line: String): Option[String] =
      Option.when(line.startsWith("if ") && line.endsWith(")"))(" {\n    \n}")
    override def libraries = true

  /** The words of the language on top of those of JavaScript. */
  protected def extra: Vector[Completion] = Vector.empty
  override val importing: Importing = new Importing:
    // An import without a name runs the file, so its place matters.
    override def stays(text: String): Boolean = !text.contains(" from ")

  override val running: Running = new Running:
    // Code for a browser and tags need the project's own scripts.
    override def runnable(file: SourceFile): Boolean =
      val raw = file.code
      val text = Running.clean(raw)
      !Set("jsx", "tsx")(file.name.split('.').last) && raw.trim.nonEmpty && !file.name.endsWith(".d.ts") &&
      !Running.found(text, """\b(?:document|window)\s*\.""") &&
      !(file.name.endsWith(".js") && Running.found(text, """<[A-Za-z][^>]*/>|</[A-Za-z]"""))

    // Almost every script runs, so only the usual names of a start count.
    override def starts(file: SourceFile): Boolean =
      file.name.split('/').last.matches("(index|main|app|server)\\.[cm]?[jt]s") && runnable(file)

    override def alone(file: SourceFile): List[Seq[String]] = List(Seq("node", Running.name(file)))

    // It may use its neighbours and packages, so it runs where it lies: in its package, else in the project.
    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      val folder = NodeProject.of(models.nodes, path).map(_.folder).getOrElse(root)
      Some(folder -> Vector(Vector("node", folder.relativize(path).toString)))

    override def title(file: SourceFile): String = "node " + file.name

object NodeLanguage:
  private val words = Vector(
    snippet("function", "function $name$($input$) {\n    $END$\n}", "Function", "name" -> "name", "input" -> ""),
    snippet("arrow", "const $name$ = ($input$) => {\n    $END$\n};", "Arrow function", "name" -> "name", "input" -> ""),
    snippet("class", "class $Name$ {\n    constructor() {\n        $END$\n    }\n}", "Class", "Name" -> "Name"),
    snippet("if", "if ($condition$) {\n    $END$\n}", "Conditional block", "condition" -> "condition"),
    snippet(
      "for",
      "for (const $item$ of $items$) {\n    $END$\n}",
      "Every item of a list",
      "item" -> "item",
      "items" -> "items"
    ),
    snippet("try", "try {\n    $END$\n} catch (error) {\n    console.error(error);\n}", "Catch an error"),
    snippet("clog", "console.log($value$);", "Print a value", "value" -> "value"),
    snippet("import", "import { $name$ } from \"$module$\";", "Import", "name" -> "name", "module" -> "./module"),
    snippet(
      "fetch",
      "const response = await fetch(\"$address$\");\nconst $data$ = await response.json();",
      "Load JSON",
      "address" -> "/api",
      "data" -> "data"
    )
  )

object JavaScriptLanguage extends NodeLanguage:
  val language = Language.JavaScript
  override val webKind = Some(WebKind.Script)
  val abilities = "Run · debug with Node.js · tests · hints from TypeScript"

object TypeScriptLanguage extends NodeLanguage:
  val language = Language.TypeScript
  // Code that is not in a file may hold tags.
  override val webKind = Some(WebKind.Tsx)
  val abilities = "Run · debug with Node.js · tests · exact hints from TypeScript"
  override protected def extra = Vector(
    snippet("interface", "interface $Name$ {\n    $END$\n}", "TypeScript interface", "Name" -> "Name"),
    snippet("type", "type $Name$ = $value$;", "TypeScript type", "Name" -> "Name", "value" -> "string"),
    snippet("enum", "enum $Name$ {\n    $END$\n}", "TypeScript enum", "Name" -> "Name")
  )
