package forge

import java.io.File
import java.nio.file.{Files, Path}
import scala.util.Try

/** How a program of Java or Kotlin is built and started for the debugger. `classpath` is asked when the build is done. */
final case class JavaProgram(folder: Path, build: Vector[Vector[String]], classpath: () => String, main: String)

object JavaProgram:
  private def above(folder: Path, root: Path, names: String*): Option[Path] =
    Iterator.iterate(folder)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).find(at => names.exists(name => Files.isRegularFile(at.resolve(name))))

  private def tool(folder: Path, root: Path, wrapper: String, name: String): Vector[String] =
    val file = if PlatformTools.windows then wrapper + (if wrapper == "mvnw" then ".cmd" else ".bat") else wrapper
    Iterator.iterate(folder)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).map(_.resolve(file)).find(Files.isRegularFile(_)) match
      case Some(found) => if PlatformTools.windows || Files.isExecutable(found) then Vector(found.toString) else Vector("sh", found.toString)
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

  /** `files` are the sources of the project: without a build tool everything of one language is compiled together. */
  def of(file: SourceFile, path: Path, root: Path, files: Vector[(SourceFile, Path)]): JavaProgram =
    val main = JvmMain.name(file)
    val temp = Files.createTempDirectory("aivrelon-debug-")
    above(path.getParent, root, "build.gradle.kts", "build.gradle") match
      case Some(at) =>
        val script = Files.writeString(temp.resolve("classpath.gradle"), printer)
        val found = temp.resolve("classpath.txt")
        JavaProgram(at, Vector(tool(at, root, "gradlew", "gradle") ++ Vector("--console=plain", "-q", "-I", script.toString, "-Daivrelon.classpath=" + found, "classes", "aivrelonClasspath")),
          () => Files.readString(found).trim, main)
      case None => above(path.getParent, root, "pom.xml") match
        case Some(at) =>
          val found = temp.resolve("classpath.txt")
          JavaProgram(at, Vector(tool(at, root, "mvnw", "mvn") ++ Vector("-B", "-q", "compile", "dependency:build-classpath", "-Dmdep.outputFile=" + found)),
            () => (Vector(at.resolve("target/classes").toString) ++ Try(Files.readString(found).trim).toOption.filter(_.nonEmpty)).mkString(File.pathSeparator), main)
        case None =>
          val sources = files.filter((other, at) => other.language == file.language && at.startsWith(root) && !at.toString.endsWith(".kts")).map(_._2.toString).sorted
          val all = if sources.contains(path.toString) then sources else sources :+ path.toString
          if file.language == Language.Kotlin then
            val jar = temp.resolve("program.jar").toString
            JavaProgram(root, Vector(KotlinHome.compile(all ++ Vector("-include-runtime", "-d", jar)).toVector), () => jar, main)
          else
            // -g keeps the names of local variables.
            JavaProgram(root, Vector(Vector("javac", "-g", "-encoding", "utf-8", "-d", temp.toString) ++ all), () => temp.toString, main)
