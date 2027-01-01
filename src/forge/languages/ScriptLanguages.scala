package forge

import java.nio.file.{Files, Path}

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

  override val running: Running = new Running:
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

  override val running: Running = new Running:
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

object JavaScriptLanguage extends NodeLanguage:
  val language = Language.JavaScript
  override val webKind = Some(WebKind.Script)
  val abilities = "Run · debug with Node.js · tests · hints from TypeScript"

object TypeScriptLanguage extends NodeLanguage:
  val language = Language.TypeScript
  // Code that is not in a file may hold tags.
  override val webKind = Some(WebKind.Tsx)
  val abilities = "Run · debug with Node.js · tests · exact hints from TypeScript"
