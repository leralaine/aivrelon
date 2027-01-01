package forge

import java.nio.file.{Files, Path}

/** What aivrelon knows and does for one language, in one place. Every language has one implementation in
  * `src/forge/languages/`, and the registry below finds it by its `Language`. A new language is added there and in
  * `Language`; the readers, the imports, the debugger, the settings and Run ask this registry instead of naming
  * languages.
  */
trait LanguageSupport:
  def language: Language

  /** How the shared `Lexer` reads its comments and strings. */
  def lexing: Lexing

  /** Whether a line, without its spaces, starts the imports of a file. */
  def imports(text: String): Boolean

  /** How a debugger holds its programs at a line; None when it cannot. */
  def debugging: Option[Debugging] = None

  /** Whether a debugger can hold a program of the language at a line. */
  final def debugger: Boolean = debugging.nonEmpty

  /** What the settings promise for the language. */
  def abilities: String

  /** How its programs start. */
  def running: Running = Running.Never

  /** How the web reader reads code of the language that is not in a file; None for the shared `Lexer`. */
  def webKind: Option[WebKind] = None

  /** A reader of its own for a language with code inside its strings (C#): the code with comments and strings blanked.
    */
  def masker: Option[String => String] = None

  /** Colours of its own reader: a style for every character, null where there is none. */
  def colours: Option[String => Array[String]] = None

  /** How its blocks fold. */
  def folding: Folding = Folding.Brackets

  /** The declarations of a file with their lines, from 0, when the language has a better reader than the shared one.
    */
  def outline(name: String, text: String): Option[Vector[(String, Int)]] = None

  /** How its problems are found, and the programs that know it exactly. */
  def diagnostics: Diagnostics = Diagnostics.Plain

object LanguageSupport:
  private val known: Vector[LanguageSupport] = Vector(
    SwiftLanguage,
    CppLanguage,
    JavaLanguage,
    KotlinLanguage,
    ScalaLanguage,
    GoLanguage,
    RustLanguage,
    PythonLanguage,
    CSharpLanguage,
    JavaScriptLanguage,
    TypeScriptLanguage,
    HtmlLanguage,
    CssLanguage,
    JsonLanguage,
    TextLanguage
  )
  private val byLanguage: Map[Language, LanguageSupport] = known.map(one => one.language -> one).toMap

  def of(language: Language): LanguageSupport = byLanguage(language)
  def all: Vector[LanguageSupport] = known

/** How the shared `Lexer` reads the comments and strings of one language. */
final case class Lexing(
  /** `//` and `/* */`. */
  slashComments: Boolean,
  /** A block comment may hold another one. */
  nestedComments: Boolean = false,
  /** `#` starts a comment that ends with its line. */
  hashComments: Boolean = false,
  /** `'` starts a string, as `"` does. */
  apostropheStrings: Boolean = false,
  /** `'` quotes a character or a string; where it does not, it is code (a lifetime of Rust). */
  charQuotes: Boolean = true,
  /** Three quotes start a string of many lines. */
  tripleQuotes: Boolean = true,
  /** `@"…"`: over many lines, a quote is written twice. */
  verbatim: Boolean = false,
  /** A backtick starts a string of many lines with no escapes. */
  backticks: Boolean = false,
  raw: RawStrings = RawStrings.None
)

/** Raw strings with no escapes. */
enum RawStrings:
  case None

  /** `r#"…"#`. */
  case Hashes

  /** `R"x(…)x"`. */
  case Delimited

/** How the blocks of a language fold. */
enum Folding:
  /** From an opening bracket to its closing one. */
  case Brackets

  /** From a line that ends with `:` to the last line indented deeper. */
  case Indent

  /** Nothing folds. */
  case Never

/** The engines that hold a program at a line. */
enum DebugEngine:
  case Jvm, Python, Node

/** How a debugger holds the programs of one language. */
trait Debugging:
  def engine: DebugEngine

  /** What the question for a breakpoint's condition shows as an example. */
  def conditionHint: String = "any expression, like count > 3"

  /** Whether the debugger of the JVM is given the file to find where a program stands. */
  def places(path: Path): Boolean = false

  /** How a program of the JVM is built for the debugger and where its classes are. */
  def program(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]): Option[JavaProgram] = None

/** What the window knows of the project's builds when a file of it runs: the Node.js packages and the .NET projects. */
final case class ProjectModels(nodes: Vector[NodeProject] = Vector.empty, dotnet: Option[Dotnet] = None)

/** How the programs of one language start. Every answer here is the one of a language that does not run. */
trait Running:
  /** Whether the file holds the start of a program (a `main`). */
  def runnable(file: SourceFile): Boolean = false

  /** Whether Run, looking for the programs of a whole project, takes the file. */
  def starts(file: SourceFile): Boolean = runnable(file)

  /** The commands that build and run the file alone, in a folder that holds only it. Empty when it cannot. */
  def alone(file: SourceFile): List[Seq[String]] = Nil

  /** The folder and the commands when the project says how the file runs: a build file, a `.venv`, a Node.js package.
    */
  def inProject(
    file: SourceFile,
    path: Path,
    root: Path,
    models: ProjectModels
  ): Option[(Path, Vector[Vector[String]])] = None

  /** The files of the language, in the project, that are built with the file when no build tool says how. */
  def companions(file: SourceFile, path: Path, same: Vector[(SourceFile, Path)]): Vector[(SourceFile, Path)] = same

  /** Whether a file of the language goes to its compiler; headers and build scripts do not. */
  def compiled(name: String): Boolean = true

  /** The commands for several files without a build tool. `sources` are relative to the project's root; `built` makes a
    * folder for what the compiler writes.
    */
  def together(file: SourceFile, sources: Vector[String], built: () => Path): Option[Vector[Vector[String]]] = None

  /** The class that holds `main`, with its package, for a language of the JVM. */
  def mainClass(file: SourceFile): Option[String] = None

  /** Whether a build of the project starts the program instead of the file (a .NET project). With no path: whether such
    * a build is there at all.
    */
  def byBuild(path: Option[Path], models: ProjectModels): Boolean = false

  /** The title of a program that runs in its project. */
  def title(file: SourceFile): String = file.name

  /** Shows what every line of a file gives: the file and the project's folder in, the output or the error out. */
  def worksheet: Option[(Path, Path) => Either[String, String]] = None

object Running:
  /** A language with nothing to run. */
  object Never extends Running

  private val noise = """(?s)/\*.*?\*/|//[^\n]*|"[^"\\]*+(?:\\.[^"\\]*+)*+"|'[^'\\]*+(?:\\.[^'\\]*+)*+'""".r

  /** The code without comments and strings, so that a word in them does not count. */
  def clean(code: String): String = noise.replaceAllIn(code, " ")

  /** Whether a pattern is found in a text, usually one that `clean` gave. */
  def found(text: String, pattern: String): Boolean = pattern.r.findFirstIn(text).isDefined

  /** The name of the file without its folders. */
  def name(file: SourceFile): String = Path.of(file.name).getFileName.toString

  /** The program a compiler writes beside the file, as it is started. */
  def program: String = if PlatformTools.windows then "./program.exe" else "./program"

  /** The nearest folder from `folder` up to `root` that holds one of the files. */
  def above(folder: Path, root: Path, files: String*): Option[Path] =
    Iterator.iterate(folder)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).find(at =>
      files.exists(name => Files.isRegularFile(at.resolve(name)))
    )

  /** Java writes its output in UTF-8 whatever the computer's language. */
  val java: Vector[String] = Vector("java", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")

/** How the problems of one language are found: aivrelon's own look at the open file, the analyzer of the project, the
  * programs that check it and the code server that knows it exactly. Every answer here is the one of a language where
  * only brackets and quotes are looked at.
  */
trait Diagnostics:
  /** Whether brackets and quotes are looked at: plain words in a page may hold any of them. */
  def brackets: Boolean = true

  /** The conventions of its names, when it has them. */
  def naming: Option[Naming.Style] = None

  /** Whether a statement ends with `;`, so that a line that surely ends without it is a mistake. */
  def semicolons: Boolean = false

  /** The parser of its compiler, which says the syntax errors exactly, and its name. */
  def parser: Option[Parser] = None

  /** The analyzer that reads its files in Analyze Project and for the agents; languages that read each other share one.
    */
  def analyzer: Option[Analyzer.Reader] = None

  /** Whether Analyze Project reads its files. */
  final def analyzed: Boolean = analyzer.nonEmpty

  /** Whether the analyzer looks at the open file while it is written. */
  def live: Boolean = false

  /** How the analyzer of the JVM reads it. */
  def jvm: Option[JvmAnalysis] = None

  /** The code help that is downloaded when the person agrees. */
  def download: Option[HelpDownload] = None

  /** The program that knows the open file exactly, when it is there. `CodeServer` is the shared service; a language
    * only says which program starts it.
    */
  def server(file: Path, at: HelpPlace): Option[HelpProgram] = None

  /** What the line above the code says before the program first runs in a project. */
  def serverNotice(title: String): String =
    s"Exact hints and errors come from $title. It is a part of this project and runs on your computer."

  /** Where Go to Definition looks. */
  def definition: Definition = Definition.Server

  /** The program that looks at the open text beside the code server. */
  def linter: Option[Linter] = None

  /** What the problems of the code server and of the linter make together. */
  def merged(exact: Vector[Diagnostic], lint: Vector[Diagnostic]): Vector[Diagnostic] = exact ++ lint

  /** Programs that check the whole project and are installed when the person agrees. */
  def projectChecks: Option[ProjectChecks] = None

  /** The check of the whole project by its compiler, in Code → Check … Project. */
  def compilerCheck: Option[CompilerCheck] = None

  /** How the architecture checks read its packages, imports and public declarations; None: they do not read it. */
  def packages: Option[PackageSyntax] = None

object Diagnostics:
  /** A language where only brackets and quotes are looked at. */
  object Plain extends Diagnostics

/** The parser of a compiler: its name and the syntax errors of a text, None when it cannot read it. */
final case class Parser(name: String, read: String => Option[Vector[Diagnostic]])

/** How the analyzer of the JVM reads one of its languages. */
final case class JvmAnalysis(
  /** Lazy loading of Hibernate by the parser of the language's compiler; None when it cannot read the files. The flag
    * says whether Spring keeps the session open in the view.
    */
  lazyLoading: (Vector[Analyzer.Source], Boolean) => Option[Vector[Diagnostic]],
  /** The parser of javac reads it for unused names and nulls. */
  javac: Boolean = false,
  /** A field is read by its name, without a getter. */
  properties: Boolean = false,
  /** A class may be only its constructor in round brackets. */
  constructorOnly: Boolean = false,
  /** `==` between strings compares the objects, not the letters. */
  identity: Boolean = false
)

/** A code help that is downloaded when the person agrees. `name` is the language in sentences. */
final case class HelpDownload(
  name: String,
  wanted: () => JvmHelp.Package,
  terms: String,
  installed: Path => Boolean
):
  def title: String = name + " Code Help"

/** What the window knows when it asks for the code server of the open file. */
final case class HelpPlace(
  root: Option[Path],
  models: ProjectModels,
  trusted: Path => Boolean,
  /** The TypeScript of the computer, when there is one. */
  typescript: () => Option[String],
  /** The title and the command of the C# server, when one is found. */
  csharp: Option[(String, Vector[String])]
)

/** Where Go to Definition looks. */
enum Definition:
  /** The code server. */
  case Server

  /** The component whose selector is the tag under the cursor, in the files of a language. */
  case Tag(in: Language)

/** Programs that look at the open text beside the code server. */
enum Linter:
  /** Ruff, installed by the project checks. */
  case Ruff

  /** ESLint of the project's Node.js package. */
  case Eslint

/** Programs that check the whole project, installed into aivrelon's own folder when the person agrees. */
final case class ProjectChecks(
  /** The language, as in "Install Python Checks". */
  name: String,
  /** What they do and where they come from, for the question before the download. */
  offer: String,
  installed: () => Boolean,
  install: Vector[Vector[String]],
  /** The problems of the project; the flag says whether the project is trusted. */
  check: (Path, Boolean) => Vector[Diagnostic],
  /** The sources of their problems, so that an older check is replaced. */
  sources: Vector[String]
)

/** The check of a whole project by its compiler. */
final case class CompilerCheck(
  /** The commands that compile the project, with their names; empty when no compiler is found. */
  commands: Path => Vector[(String, Vector[String])],
  /** The problems in what a command wrote. */
  read: (Path, ToolRun.Result) => Vector[Diagnostic],
  /** What is said when no compiler is found. */
  missing: String
)

/** How the architecture checks read the code of a language. */
enum PackageSyntax:
  /** A statement ends with `;` and a declaration starts with its type. */
  case Semicolons

  /** A statement may end with its line; `fun`, `val` and `var` declare, and block comments nest. */
  case Lines
