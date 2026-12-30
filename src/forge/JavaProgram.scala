package forge

import java.io.File
import java.nio.file.{Files, Path}
import scala.util.Try

/** How a program of Java, Kotlin or Scala is built and started for the debugger. `classpath` is asked when the build is
  * done.
  */
final case class JavaProgram(folder: Path, build: Vector[Vector[String]], classpath: () => String, main: String)

object JavaProgram:
  private def above(folder: Path, root: Path, names: String*): Option[Path] =
    Iterator.iterate(folder)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).find(at =>
      names.exists(name => Files.isRegularFile(at.resolve(name)))
    )

  private def tool(folder: Path, root: Path, wrapper: String, name: String): Vector[String] =
    val file = if PlatformTools.windows then wrapper + (if wrapper == "mvnw" then ".cmd" else ".bat") else wrapper
    Iterator.iterate(folder)(
      _.getParent
    ).takeWhile(at => at != null && at.startsWith(root)).map(_.resolve(file)).find(Files.isRegularFile(_)) match
      case Some(found) => if PlatformTools.windows || Files.isExecutable(found) then Vector(found.toString)
        else Vector("sh", found.toString)
      case None => Vector(name)

  private val printer = """allprojects {
    |  afterEvaluate { project ->
    |    if (project.plugins.hasPlugin('java')) project.tasks.register('aivrelonClasspath') {
    |      def classpath = project.sourceSets.main.runtimeClasspath
    |      def target = System.getProperty('aivrelon.classpath')
    |      doLast { new File(target).text = classpath.asPath }
    |    }
    |  }
    |}
    |""".stripMargin

  /** Scala CLI compiles and then says where the classes and libraries are. */
  private def scalaProgram(root: Path, path: Path, sources: Vector[String], main: String): JavaProgram =
    val folder = above(path.getParent, root, "project.scala")
    val at = folder.getOrElse(root)
    val compile = Vector(ScalaHome.name, "compile") ++ folder.fold(sources)(_ => Vector(".")) ++
      Vector("--server=false", "--jvm", "system")
    def classpath(): String =
      val tool = PlatformTools.program(ScalaHome.name).getOrElse(throw IllegalStateException("Scala CLI was not found"))
      val result = CliRunner.start(
        (tool +: compile.tail) :+ "--print-class-path",
        at,
        scala.concurrent.duration.DurationInt(5).minutes
      ).result.get()
      result.stdout.linesIterator.filter(
        _.nonEmpty
      ).toVector.lastOption.getOrElse(throw IllegalStateException(result.combinedOutput))
    JavaProgram(at, Vector(compile), () => classpath(), main)

  /** sbt knows the classpath of its own project; the last line it prints is that. */
  private def sbtProgram(at: Path, main: String): JavaProgram =
    def classpath(): String =
      val tool = PlatformTools.program("sbt").getOrElse(throw IllegalStateException("sbt was not found"))
      val result = CliRunner.start(
        Vector(tool, "-batch", "-error", "export Runtime / fullClasspath"),
        at,
        scala.concurrent.duration.DurationInt(5).minutes
      ).result.get()
      result.stdout.linesIterator.filter(
        _.nonEmpty
      ).toVector.lastOption.getOrElse(throw IllegalStateException(result.combinedOutput))
    JavaProgram(at, Vector(Vector("sbt", "-batch", "compile")), () => classpath(), main)

  /** How the compiler of a language builds sources without a build tool: the folder, the sources, a folder for what it
    * writes and the main class in, the program out.
    */
  type Compile = (Path, Vector[String], Path, String) => JavaProgram

  /** `javac` keeps the names of local variables with -g. */
  val javac: Compile = (root, sources, temp, main) =>
    JavaProgram(
      root,
      Vector(Vector("javac", "-g", "-encoding", "utf-8", "-d", temp.toString) ++ sources),
      () => temp.toString,
      main
    )

  /** `files` are the sources of the project: without a build tool everything of one language is compiled together. The
    * language of the file says how; a language that says nothing is built as Java.
    */
  def of(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]): JavaProgram =
    LanguageSupport.of(file.language).debugging.flatMap(_.program(file, path, root, files))
      .getOrElse(built(file, path, root, files, javac))

  /** A program of Scala: sbt when the project has its build, else Scala CLI. */
  def ofScala(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]): JavaProgram =
    val main = JvmMain.name(file)
    def sources =
      (files.filter((other, at) =>
        other.language == file.language && at.startsWith(root) && at.toString.endsWith(".scala")
      ).map(_._2.toString) :+ path.toString).distinct.sorted
    above(path.getParent, root, "build.sbt").fold(scalaProgram(root, path, sources, main))(sbtProgram(_, main))

  /** Gradle or Maven when the project has them, else `compile` on every source of the file's language. */
  def built(
    file: SourceFile,
    path: Path,
    root: Path,
    files: Vector[(SourceFile, Path)],
    compile: Compile
  ): JavaProgram =
    val main = JvmMain.name(file)
    val temp = Files.createTempDirectory("aivrelon-debug-")
    above(path.getParent, root, "build.gradle.kts", "build.gradle") match
      case Some(at) =>
        val script = Files.writeString(temp.resolve("classpath.gradle"), printer)
        val found = temp.resolve("classpath.txt")
        JavaProgram(
          at,
          Vector(tool(at, root, "gradlew", "gradle") ++ Vector(
            "--console=plain",
            "-q",
            "-I",
            script.toString,
            "-Daivrelon.classpath=" + found,
            "classes",
            "aivrelonClasspath"
          )),
          () => Files.readString(found).trim,
          main
        )
      case None =>
        above(path.getParent, root, "pom.xml") match
          case Some(at) =>
            val found = temp.resolve("classpath.txt")
            JavaProgram(
              at,
              Vector(tool(at, root, "mvnw", "mvn") ++
                Vector("-B", "-q", "compile", "dependency:build-classpath", "-Dmdep.outputFile=" + found)),
              () =>
                (Vector(at.resolve("target/classes").toString) ++
                  Try(Files.readString(found).trim).toOption.filter(_.nonEmpty)).mkString(File.pathSeparator),
              main
            )
          case None =>
            val running = LanguageSupport.of(file.language).running
            val sources = files.filter((other, at) =>
              other.language == file.language && at.startsWith(root) && running.compiled(at.toString)
            ).map(_._2.toString).sorted
            compile(root, if sources.contains(path.toString) then sources else sources :+ path.toString, temp, main)
