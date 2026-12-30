package forge

import java.nio.file.Path

// Swift, C++, Go and Rust: their compilers write a program beside the file, and that program runs.

private val usual = "Colours · completion of words · run · no debugger"

object SwiftLanguage extends LanguageSupport:
  val language = Language.Swift
  val lexing = Lexing(slashComments = true, nestedComments = true)
  def imports(text: String): Boolean = jvmImport(text)
  val abilities = usual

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
