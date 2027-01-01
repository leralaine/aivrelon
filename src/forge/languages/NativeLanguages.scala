package forge

import java.nio.file.Path

// Swift, C++, Go and Rust: their compilers write a program beside the file, and that program runs.

private val usual = "Colours · completion of words · run · no debugger"

object SwiftLanguage extends LanguageSupport:
  val language = Language.Swift
  val lexing = Lexing(slashComments = true, nestedComments = true)
  def imports(text: String): Boolean = jvmImport(text)
  val abilities = usual

  override val completing: Completing = new Completing:
    override val words = Vector(
      Completion("func", "func name() -> Void {\n    \n}", "Swift function"),
      Completion("guard", "guard condition else {\n    return\n}", "Early exit"),
      Completion("struct", "struct Name {\n    \n}", "Value type"),
      Completion("print", "print(\"\")", "Standard output")
    )

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean =
      val text = Running.clean(file.code)
      Running.found(text, """@main\b""") ||
      (Running.name(file) == "main.swift" &&
        Running.found(text, """(?m)^(?:try\b|await\b|(?:let|var)\s+|\w+(?:\.\w+)*\s*\()"""))

    override def alone(file: SourceFile): List[Seq[String]] = List(
      Seq("swiftc") ++ (if file.code.contains("@main") then Seq("-parse-as-library") else Nil) ++
        Seq(Running.name(file), "-o", Running.program.stripPrefix("./")),
      Seq(Running.program)
    )

    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      Running.above(path.getParent, root, "Package.swift").map(_ -> Vector(Vector("swift", "run")))

object CppLanguage extends LanguageSupport:
  val language = Language.Cpp
  val lexing = Lexing(slashComments = true, tripleQuotes = false, raw = RawStrings.Delimited)
  def imports(text: String): Boolean =
    text.matches("#\\s*(include|import)\\b.*") || text.matches("import\\s+[<\"\\w].*;")
  val abilities = usual

  override val completing: Completing = new Completing:
    override val words = Vector(
      Completion("for", "for (const auto& item : items) {\n    \n}", "Range-based for"),
      Completion("cout", "std::cout << \"\" << std::endl;", "Standard output"),
      Completion("struct", "struct Name {\n    \n};", "C++ struct"),
      Completion("vector", "std::vector<T>", "Dynamic array")
    )
  override val importing: Importing = new Importing:
    // `#include <a>` has no brackets that go on.
    override def brackets = false
    override def missing(code: String, index: ClassIndex, only: String => Boolean) =
      ImportTables.headers(language, code, only)
    override def put(code: String, path: String, limits: StarLimits): String =
      Imports.insertLine(language, code, s"#include <$path>")

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean = Running.found(
      Running.clean(file.code),
      """\b(?:int|auto|signed)\s+main\s*\([^)]*\)\s*(?:->\s*int\s*)?\{"""
    )

    override def alone(file: SourceFile): List[Seq[String]] = List(
      Seq("c++", "-std=c++17", Running.name(file), "-o", Running.program.stripPrefix("./")),
      Seq(Running.program)
    )

    // The other programs of C++ have a main of their own.
    override def companions(file: SourceFile, path: Path, same: Vector[(SourceFile, Path)]) =
      same.filter((other, at) => at.getParent == path.getParent && (at == path || !runnable(other)))

    override def compiled(name: String): Boolean = !name.endsWith(".h") && !name.endsWith(".hpp")

    override def together(file: SourceFile, sources: Vector[String], built: () => Path) =
      val program = built().resolve(if PlatformTools.windows then "program.exe" else "program").toString
      Some(Vector(Vector("c++", "-std=c++17") ++ sources ++ Vector("-o", program), Vector(program)))

object GoLanguage extends LanguageSupport:
  val language = Language.Go
  val lexing = Lexing(slashComments = true, tripleQuotes = false, backticks = true)
  def imports(text: String): Boolean = text.matches("import\\s*[(\"\\w._].*")
  val abilities = usual

  override val completing: Completing = new Completing:
    override val words = Vector(
      Completion("func", "func name() {\n    \n}", "Go function"),
      Completion("if err", "if err != nil {\n    return err\n}", "Error handling"),
      Completion("go", "go func() {\n    \n}()", "Goroutine"),
      Completion("fmt.Println", "fmt.Println(\"\")", "Standard output")
    )
    override val templates = Vector(Completion.snippet("main", "func main() {\n    $END$\n}", "func main"))
  override val importing: Importing = new Importing:
    override def lists = true
    override def missing(code: String, index: ClassIndex, only: String => Boolean) =
      ImportTables.packages(language, code, only)
    override def put(code: String, path: String, limits: StarLimits): String =
      ImportTables.addPackage(language, code, path)
    override def removeUnused(code: String): String = Imports.removeUnusedPackages(language, code)
    override def removesUnused = true

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean =
      val text = Running.clean(file.code)
      Running.found(text, """(?m)^\s*package\s+main\b""") && Running.found(text, """\bfunc\s+main\s*\(\s*\)\s*\{""")

    override def alone(file: SourceFile): List[Seq[String]] = List(
      Seq("go", "build", "-o", Running.program.stripPrefix("./"), Running.name(file)),
      Seq(Running.program)
    )

    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      Running.above(path.getParent, root, "go.mod").map(_ => path.getParent -> Vector(Vector("go", "run", ".")))

object RustLanguage extends LanguageSupport:
  val language = Language.Rust
  val lexing = Lexing(
    slashComments = true,
    nestedComments = true,
    charQuotes = false,
    tripleQuotes = false,
    raw = RawStrings.Hashes
  )
  def imports(text: String): Boolean = text.matches("(pub(\\([a-z]+\\))?\\s+)?(use|extern crate)\\s.*")
  val abilities = usual

  override val completing: Completing = new Completing:
    override val words = Vector(
      Completion("fn", "fn name() {\n    \n}", "Rust function"),
      Completion("match", "match value {\n    _ => {}\n}", "Pattern matching"),
      Completion("impl", "impl Type {\n    \n}", "Implementation block"),
      Completion("println!", "println!(\"{}\");", "Standard output")
    )
  override val importing: Importing = new Importing:
    override def ending = ImportEnd.Semicolon

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean =
      Running.found(Running.clean(file.code), """\bfn\s+main\s*\(\s*\)""")

    override def alone(file: SourceFile): List[Seq[String]] = List(
      Seq("rustc", Running.name(file), "-o", Running.program.stripPrefix("./")),
      Seq(Running.program)
    )

    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      Running.above(path.getParent, root, "Cargo.toml").filter(_.resolve("src/main.rs") == path).map(_ ->
        Vector(Vector("cargo", "run")))
