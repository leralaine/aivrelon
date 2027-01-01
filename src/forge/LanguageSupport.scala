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

  /** What completion offers and what it guesses comes next. */
  def completing: Completing = Completing.Plain

  /** How its imports are read, put in order and added. */
  def importing: Importing = Importing.Lines

  /** How its code is laid out and changed: Reformat Code, declarations, Safe Delete and Change Signature. */
  def refactoring: Refactoring = Refactoring.Never

  /** How soon a file of it opens when a project opens: the lowest first. Settings and pages are rarely what somebody
    * wants to see first.
    */
  def openOrder(name: String): Int = 0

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

  /** The language of a file by the extension of its name, as in `src/Main.java`. */
  def named(name: String): Option[LanguageSupport] =
    val file = name.substring(name.lastIndexOf('/').max(name.lastIndexOf('\\')) + 1)
    Option.when(file.contains('.'))(file.substring(file.lastIndexOf('.') + 1).toLowerCase)
      .flatMap(Language.of).map(of)

  /** Whether files of the two languages see each other's classes, so a rename in one changes the other. */
  def related(one: Language, other: Language): Boolean =
    of(one).importing.classes.exists(of(other).importing.classes.contains)

  /** The titles of the languages that have something, for a message: "Java", "Java and Kotlin". */
  def titles(having: LanguageSupport => Boolean): String =
    known.filter(having).map(_.language.title) match
      case Vector()    => "no language"
      case Vector(one) => one
      case many        => many.init.mkString(", ") + " and " + many.last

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

  /** Which tests Run Tests starts when a file of the language is in front. */
  def tests: Testing = Testing.Node

  /** Whether a trace of a running program names its code by the path of the file, like `com.shop.Order` for
    * `com/shop/Order.java`.
    */
  def traced: Boolean = false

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

/** What completion offers for one language and what it guesses comes next. Every answer here is the one of a language
  * with no words of its own, where the shared ones fit.
  */
trait Completing:
  /** Pieces of code by a word. */
  def words: Vector[Completion] = Vector.empty

  /** Short names that unfold into code, as IntelliJ IDEA has them; a word of the same name gives way to them. */
  def templates: Vector[Completion] = Vector.empty

  /** Whether the shared `if`, `for` and `println` and the shared guesses fit the language. */
  def common: Boolean = true

  /** What comes after the line typed so far, given without its spaces and never empty. */
  def predict(line: String): Option[String] = if common then CompletionEngine.usual(line) else None

  /** Whether the list opens by itself while typing: code does, words and data do not. */
  def whileTyping: Boolean = true

  /** Whether the pieces for the libraries of the file's Node.js package are offered. */
  def libraries: Boolean = false

object Completing:
  /** A language with no words of its own. */
  object Plain extends Completing

/** How the imports of one language are read, put in order and added. Every answer here is the one of a language whose
  * imports are lines that stand alone and that aivrelon does not find by itself.
  */
trait Importing:
  /** Whether the language has imports at all. */
  def written: Boolean = true

  /** Whether a bracket opened in an import carries it on to the line that closes it. */
  def brackets: Boolean = true

  /** What else carries an import on to the next line. */
  def ending: ImportEnd = ImportEnd.Line

  /** Whether the lines inside `import (` … `)` are imports of their own and are sorted as such. */
  def lists: Boolean = false

  /** Whether an import keeps its place when the others are sorted: it runs code, or it has to come first. */
  def stays(text: String): Boolean = false

  /** What the imports are sorted by. */
  def order(text: String): String = text.trim.stripSuffix(";")

  /** Whether a comment right above the first code belongs to that code, so that a first import goes above it, while one
    * at the very top belongs to the file.
    */
  def commentsAbove: Boolean = false

  /** Whether an import names one class, `import a.b.C`, with stars, statics and aliases, which aivrelon sorts and
    * shortens itself.
    */
  def classImports: Boolean = false

  /** Whether such an import ends with `;`. */
  def semicolon: Boolean = false

  /** The family of languages whose files see each other's classes; None when the classes of a project are not read. */
  def classes: Option[ClassSpace] = None

  /** The classes of the standard library. */
  def standard: ClassIndex = ClassIndex.empty

  /** Whether the language brings a class of this name by itself, without an import. */
  def builtIn(name: String): Boolean = false

  /** What a file declares and imports, for the classes of its project. */
  def scan(code: String): ClassIndex.Found = ClassIndex.Found(Set.empty, Set.empty)

  /** What every file of a project sees without an import, from its files by name and their texts, read when asked for
    * (None when a file cannot be read); None when nothing.
    */
  def everywhere(files: Vector[(String, () => Option[String])]): Option[ClassIndex.Found] = None

  /** Names that the code uses but that come from nowhere, with the places they could come from. */
  def missing(code: String, index: ClassIndex, only: String => Boolean): Vector[Imports.Missing] = Vector.empty

  /** The code with the import of `path`, one of the choices of `missing`. */
  def put(code: String, path: String, limits: StarLimits): String = code

  /** The code without the imports that nothing uses. */
  def removeUnused(code: String): String = code

  /** Whether `removeUnused` does anything, so the settings offer it on save. */
  def removesUnused: Boolean = false

object Importing:
  /** Imports are lines that stand alone. */
  object Lines extends Importing

  /** A language without imports. */
  object Never extends Importing:
    override def written = false

/** The tests of a project that Run Tests starts for a file in front. */
enum Testing:
  /** Those of the project's build: Maven, Gradle or pytest (`ProjectTests`). */
  case Build

  /** Those of the .NET project. */
  case Dotnet

  /** Those of the Node.js project, when there is one. */
  case Node

/** What carries an import on to the next line, besides its brackets. */
enum ImportEnd:
  /** Nothing: it ends with its line. */
  case Line

  /** A backslash at the end of the line. */
  case Backslash

  /** It goes on up to its `;`. */
  case Semicolon

/** Languages whose files see each other's classes. */
enum ClassSpace(
  /** Whether the libraries of the project's build bring classes too. */
  val libraries: Boolean
):
  case Jvm extends ClassSpace(true)
  case Dotnet extends ClassSpace(false)

/** How the code of one language is laid out and changed. */
trait Refactoring:
  /** Lays the code out: indents, spaces, line breaks and the order of imports. Left, with the reason, when the code
    * cannot be read; then nothing changes. None: Reformat Code does not work for the language.
    */
  def layout: Option[String => Either[String, String]] = None

  /** The classes and methods of several files at once; None: the shared `Outline` reads them one by one. */
  def symbols: Option[SymbolReader] = None

  /** The method around a line (from 0) for Safe Delete: its name and the text to take away. None: Safe Delete does not
    * work for the language.
    */
  def deletes: Option[(Analyzer.Source, Int) => Option[(String, Int, Int)]] = None

  /** Change Signature; None when it does not work for the language. */
  def signatures: Option[Signatures] = None

  /** Whether repeated pieces of its files count in Find Duplicates: not in plain text. */
  def duplicates: Boolean = true

object Refactoring:
  /** A language whose code is left as it is written. */
  object Never extends Refactoring

/** Reads the declarations of several files in one run, as a compiler does. One reader is asked once for all files of
  * its languages.
  */
final case class SymbolReader(name: String, read: Vector[Analyzer.Source] => Vector[JavaCode.Symbol])

/** Change Signature: the method around a line (from 0), and the texts of the files after its parameters change, as in
  * `String b, int a, int limit = 10`. `change` gets the open file and every file that sees its classes.
  */
final case class Signatures(
  find: (Analyzer.Source, Int) => Option[JavaCode.Signature],
  change: (Vector[Analyzer.Source], String, Int, String) => Either[String, JavaCode.Changed]
)
