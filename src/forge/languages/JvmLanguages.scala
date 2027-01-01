package forge

import java.nio.file.{Files, Path}
import scala.util.Try

// Java, Kotlin and Scala: the languages of the JVM. Their compilers' internals stay in `JavaCode` and `KotlinParser`;
// here is how their programs start.
/** An import of Java, Kotlin, Scala and Swift, with an annotation before it or without. */
private[forge] def jvmImport(text: String): Boolean = text.matches("(@\\w+\\s+)?import\\s.*")

object JavaLanguage extends LanguageSupport:
  val language = Language.Java
  val lexing = Lexing(slashComments = true)
  def imports(text: String): Boolean = jvmImport(text)
  override val debugging = Some(JvmDebugging(".java", JavaProgram.javac))

  // The parser of the compiler reads methods too.
  override def outline(name: String, text: String): Option[Vector[(String, Int)]] =
    val found = JavaCode.symbols(Vector(Analyzer.Source(name, language, text)))
    Option.when(found.nonEmpty)(found.map(symbol =>
      (
        if symbol.isClass then symbol.name
        else symbol.label.substring(symbol.label.lastIndexOf('.', symbol.label.indexOf('(')) + 1),
        symbol.line
      )
    ))
  val abilities = "Run · debug · tests · coverage · exact hints with a server you install"

  override val diagnostics: Diagnostics = new JvmChecks:
    override val naming = Some(Naming.Style(Naming.Methods.Typed, fileClass = Some(".java")))
    override def semicolons = true
    override val parser = Some(Parser("javac", JavaCode.syntax))
    override val jvm = Some(JvmAnalysis(JavaLazy.find(_, _), javac = true, identity = true))
    override val download = Some(HelpDownload(
      "Java",
      () => JvmHelp.javaServer,
      "It comes from download.eclipse.org under the Eclipse Public License.",
      JvmHelp.javaInstalled
    ))
    override def server(file: Path, at: HelpPlace) = at.root.flatMap(JvmHelp.javaProgram(_))
    override val packages = Some(PackageSyntax.Semicolons)

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean = Running.found(
      Running.clean(file.code),
      """\bvoid\s+main\s*\(\s*(?:(?:final\s+)?(?:java\.lang\.)?String\s*(?:\[\s*\]|\.\.\.)\s*\w+)?\s*\)\s*(?:throws\s+[\w., ]+)?\s*\{"""
    )

    override def alone(file: SourceFile): List[Seq[String]] =
      val n = Running.name(file)
      val src = Running.clean(file.code)
      val pkg = """(?m)^\s*package\s+([\w.]+)\s*;""".r.findFirstMatchIn(src).map(_.group(1) + ".").getOrElse("")
      val cls = """\b(?:class|record|enum|interface)\s+(\w+)""".r.findFirstMatchIn(src).map(_.group(1))
        .getOrElse(n.stripSuffix(".java"))
      List(Seq("javac", "-d", ".", n), Running.java ++ Seq("-cp", ".", pkg + cls))

    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      JvmBuild.inProject(file, path, root)

    override def together(file: SourceFile, sources: Vector[String], built: () => Path) =
      val out = built()
      Some(Vector(
        Vector("javac", "-d", out.toString) ++ sources,
        Running.java ++ Vector("-cp", out.toString, JvmMain.name(file))
      ))

    override def mainClass(file: SourceFile): Option[String] = Some(JvmMain.declared(file))

object KotlinLanguage extends LanguageSupport:
  val language = Language.Kotlin
  val lexing = Lexing(slashComments = true, nestedComments = true)
  def imports(text: String): Boolean = jvmImport(text)
  override val debugging = Some(JvmDebugging(
    ".kt",
    (root, sources, temp, main) =>
      val jar = temp.resolve("program.jar").toString
      JavaProgram(root, Vector(KotlinHome.compile(sources ++ Vector("-include-runtime", "-d", jar))), () => jar, main)
  ))
  val abilities = "Run · debug · tests · coverage · exact hints with a server you install"

  override val diagnostics: Diagnostics = new JvmChecks:
    override val naming = Some(Naming.Style(Naming.Methods.Fun))
    override val jvm = Some(JvmAnalysis(KotlinLazy.find(_, _), properties = true, constructorOnly = true))
    override val download = Some(HelpDownload(
      "Kotlin",
      () => JvmHelp.kotlin(),
      "It comes from download.jetbrains.com. It is an alpha version, a part of it is closed source, and it takes about 1.1 GB on disk. No statistics are sent.",
      JvmHelp.kotlinInstalled
    ))
    override def server(file: Path, at: HelpPlace) = at.root.flatMap(JvmHelp.kotlinProgram(_))
    override val packages = Some(PackageSyntax.Lines)

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean = Running.found(
      Running.clean(file.code),
      """\bfun\s+main\s*\(\s*(?:\w+\s*:\s*Array\s*<\s*String\s*>)?\s*\)\s*(?::\s*Unit\s*)?[={]"""
    )

    override def alone(file: SourceFile): List[Seq[String]] = List(
      KotlinHome.compile(Seq(Running.name(file), "-include-runtime", "-d", "program.jar")),
      Running.java ++ Seq("-jar", "program.jar")
    )

    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      JvmBuild.inProject(file, path, root)

    // Build scripts are not a part of the program.
    override def compiled(name: String): Boolean = !name.endsWith(".kts")

    override def together(file: SourceFile, sources: Vector[String], built: () => Path) =
      val jar = built().resolve("program.jar").toString
      Some(Vector(
        KotlinHome.compile(sources ++ Vector("-include-runtime", "-d", jar)),
        Running.java ++ Vector("-cp", jar, JvmMain.name(file))
      ))

    override def mainClass(file: SourceFile): Option[String] =
      Some(JvmMain.packageOf(JvmMain.clean(file.code)) + JvmMain.base(file).capitalize + "Kt")

object ScalaLanguage extends LanguageSupport:
  val language = Language.Scala
  val lexing = Lexing(slashComments = true, nestedComments = true)
  def imports(text: String): Boolean = jvmImport(text)
  override val debugging = Some(new Debugging:
    val engine = DebugEngine.Jvm
    override def conditionHint: String = JvmDebugging.hint
    override def program(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]) =
      Some(JavaProgram.ofScala(file, path, root, files)))
  val abilities = "Run · debug · worksheet · errors of the compiler with scala-cli or sbt"

  override val diagnostics: Diagnostics = new Diagnostics:
    override val compilerCheck = Some(CompilerCheck(
      Checks.scalaCommands(_),
      (root, result) => Checks.scalac(root, root, result.all),
      "Scala needs scala-cli, or sbt for build.sbt: Tools → AI Setup lists how to get them"
    ))

  override val running: Running = new Running:
    override def runnable(file: SourceFile): Boolean =
      val text = Running.clean(file.code)
      Running.found(text, """@main\b""") ||
      Running.found(text, """\bdef\s+main\s*\(\s*\w+\s*:\s*Array\s*\[\s*String\s*\]""") ||
      Running.found(text, """\bobject\s+\w+\s+extends\s+App\b""")

    // The Java on this computer runs the program; without --jvm system Scala CLI downloads its own JDK first.
    override def alone(file: SourceFile): List[Seq[String]] =
      List(Seq(ScalaHome.name, "run", Running.name(file), "--server=false", "--jvm", "system"))

    // A build of sbt knows the whole project. Without it, Scala CLI takes the folder as it is.
    override def inProject(file: SourceFile, path: Path, root: Path, models: ProjectModels) =
      Running.above(path.getParent, root, "build.sbt").map(_ -> Vector(Vector("sbt", "run"))).orElse(
        Running.above(path.getParent, root, "project.scala").map(_ ->
          Vector(Vector(ScalaHome.name, "run", ".", "--server=false", "--jvm", "system")))
      )

    override def together(file: SourceFile, sources: Vector[String], built: () => Path) =
      Some(Vector(Vector(ScalaHome.name, "run") ++ sources ++
        Vector("--main-class", JvmMain.name(file), "--server=false", "--jvm", "system")))

    override def mainClass(file: SourceFile): Option[String] =
      val code = JvmMain.clean(file.code)
      Some(JvmMain.packageOf(code) + JvmMain.first(code, """@main\s+def\s+(\w+)""")
        .orElse(JvmMain.first(code, """\bobject\s+(\w+)""")).getOrElse(JvmMain.base(file)))

    override val worksheet: Option[(Path, Path) => Either[String, String]] =
      Some((file, folder) => Worksheet.run(file, folder))

/** The debugger of the JVM for Java and Kotlin: Gradle or Maven builds the program, else the language's compiler.
  * `extension` names the files that show where a program stands.
  */
/** Java and Kotlin share one analyzer, which reads them together, and read the build when their server starts. */
abstract class JvmChecks extends Diagnostics:
  override val analyzer = Some(Analyzer.Jvm)
  override def live = true
  override def serverNotice(title: String): String =
    s"Exact hints and errors come from the $title. It reads the build of this project, and code of the build may run."

final class JvmDebugging(extension: String, compile: JavaProgram.Compile) extends Debugging:
  val engine = DebugEngine.Jvm
  override def conditionHint: String = JvmDebugging.hint
  override def places(path: Path): Boolean = path.toString.endsWith(extension)
  override def program(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]) =
    Some(JavaProgram.built(file, path, root, files, compile))

object JvmDebugging:
  val hint = "count > 3, order.name == \"tea\", ready"

/** How Gradle and Maven run a program of Java or Kotlin. */
private object JvmBuild:
  def inProject(file: SourceFile, path: Path, root: Path): Option[(Path, Vector[Vector[String]])] =
    val gradle = if PlatformTools.windows then "gradlew.bat" else "gradlew"
    Running.above(path.getParent, root, "build.gradle.kts", "build.gradle").filter(at =>
      Vector("build.gradle.kts", "build.gradle").map(at.resolve).filter(Files.isRegularFile(_)).exists(script =>
        Try(Files.readString(script)).toOption.exists(text =>
          "\\bapplication\\b".r.findFirstIn(text).nonEmpty && "mainClass".r.findFirstIn(text).nonEmpty
        )
      )
    ).map { at =>
      val wrapper = Running.above(at, root, gradle).map(_.resolve(gradle).toString)
      // The wrapper of a downloaded project may have lost its right to run.
      at -> Vector(wrapper.fold(Vector("gradle"))(script =>
        if PlatformTools.windows then Vector(script) else Vector("sh", script)
      ) ++ Vector("--console=plain", "run"))
    }.orElse(Running.above(path.getParent, root, "pom.xml").map(at =>
      at -> Vector(Vector("mvn", "-q", "compile", "exec:java", "-Dexec.mainClass=" + JvmMain.name(file)))
    ))
