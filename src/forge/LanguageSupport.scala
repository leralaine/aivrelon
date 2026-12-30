package forge

import java.nio.file.{Files, Path}

/** What aivrelon knows and does for one language, in one place. Every language has one implementation in
  * `src/forge/languages/`, and the registry below finds it by its `Language`. A new language is added there and in
  * `Language`; the readers, the imports, the debugger, the settings and Run ask this registry instead of naming
  * languages.
  */
trait LanguageSupport:
  def language: Language

  /** `//` and `/* */`. */
  def slashComments: Boolean

  /** A block comment may hold another one. */
  def nestedComments: Boolean

  /** Whether a line, without its spaces, starts the imports of a file. */
  def imports(text: String): Boolean

  /** Whether a debugger can hold a program of the language at a line. */
  def debugger: Boolean

  /** What the settings promise for the language. */
  def abilities: String

  /** How its programs start. */
  def running: Running = Running.Never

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
