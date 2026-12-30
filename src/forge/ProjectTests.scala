package forge

import java.nio.file.{Files, Path}
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Tests of Maven, Gradle and pytest for the Tests tab. All three write the JUnit kind of XML report. */
object ProjectTests:
  enum Kind:
    case Maven, Gradle, Pytest

  private def has(folder: Path, names: String*): Boolean =
    names.exists(name => Files.isRegularFile(folder.resolve(name)))

  /** The folder whose tests the open file belongs to: the nearest one with a build file, at most the project's own. */
  def find(root: Path, open: Option[Path]): Option[(Kind, Path)] =
    val python = open.exists(_.toString.endsWith(".py"))
    val start = open.filter(_.startsWith(root)).map(_.getParent).getOrElse(root)
    val folders =
      Iterator.iterate(start)(_.getParent).takeWhile(folder => folder != null && folder.startsWith(root)).toVector
    def jvm = folders.collectFirst {
      case folder if has(folder, "pom.xml")                          => Kind.Maven -> folder
      case folder if has(folder, "build.gradle", "build.gradle.kts") => Kind.Gradle -> folder
    }
    def pytest = folders.find(folder =>
      has(folder, "pytest.ini", "pyproject.toml", "setup.py", "requirements.txt", "conftest.py")
    ).orElse(Option.when(python)(root)).map(Kind.Pytest -> _)
    if python then pytest else jvm.orElse(pytest)

  /** The wrapper of the project goes first: it brings the version the project wants. */
  private def program(folder: Path, root: Path, wrapper: String, name: String): Either[String, Vector[String]] =
    val file = if PlatformTools.windows then wrapper + (if wrapper == "mvnw" then ".cmd" else ".bat") else wrapper
    Iterator.iterate(folder)(
      _.getParent
    ).takeWhile(at => at != null && at.startsWith(root)).map(_.resolve(file)).find(Files.isRegularFile(_)) match
      case Some(found) if PlatformTools.windows => Right(Vector(found.toString))
      // A wrapper that lost its right to run, as after unpacking an archive, is still a script.
      case Some(found) =>
        Right(if Files.isExecutable(found) then Vector(found.toString) else Vector("sh", found.toString))
      case None => PlatformTools.locate(name).map(path => Vector(path)).toRight(
          s"$name was not found. Install it or add the wrapper ($wrapper) to the project"
        )

  /** `file`, and `more` of them, narrow the run to files of tests. `coverage` also counts which lines ran. */
  def plan(
    root: Path,
    kind: Kind,
    folder: Path,
    file: Option[Path],
    coverage: Boolean = false,
    more: Vector[Path] = Vector.empty
  ): Either[String, TestPlan] =
    val started = System.currentTimeMillis() - 2000
    val chosen = file.toVector ++ more
    val names = chosen.map(_.getFileName.toString.replaceFirst("\\.[^.]+$", ""))
    // Only what this run wrote: an old report must not look like a new one.
    def written(places: String*): Vector[(Path, String)] =
      Using.resource(Files.walk(folder, 8))(_.iterator.asScala.flatMap { path =>
        val where = folder.relativize(path).toString.replace('\\', '/')
        places.find(place => where.startsWith(place) || where.contains("/" + place))
          .filter(_ => where.endsWith(".xml") && Files.getLastModifiedTime(path).toMillis >= started).map(path -> _)
      }.toVector).sortBy(_._1)
    def reports(places: String*)(result: ToolRun.Result): Vector[TestResult] =
      written(places*).flatMap((path, _) => read(Files.readString(path), folder))

    /** The JaCoCo reports of all modules. Each one lies in `<module>/<place>`. */
    def jacoco(place: String, advice: String): Option[ToolRun.Result => Either[String, Map[Path, FileCoverage]]] =
      Option.when(coverage)(_ =>
        Try {
          written(place).flatMap { (path, _) =>
            val module = (0 until Path.of(place).getNameCount + 1).foldLeft(path)((at, _) => at.getParent)
            Coverage.readJacoco(Files.readString(path), module)
          }.toMap
        }.toEither.left.map(error => "The coverage report cannot be read: " + error.getMessage).filterOrElse(
          _.nonEmpty,
          advice
        )
      )
    kind match
      case Kind.Maven => program(folder, root, "mvnw", "mvn").map(command =>
          TestPlan(
            "Maven",
            command ++
              (if !coverage then Vector("-B", "test")
               else {
                 val plugin = "org.jacoco:jacoco-maven-plugin:" + Coverage.jacoco
                 // Failed tests must not stop the report, and lines of an earlier run must not count.
                 Vector(
                   "-B",
                   "-Dmaven.test.failure.ignore=true",
                   "-Djacoco.append=false",
                   plugin + ":prepare-agent",
                   "test",
                   plugin + ":report"
                 )
               }) ++
              (if names.isEmpty then Vector.empty
               else Vector("-Dtest=" + names.mkString(","), "-Dsurefire.failIfNoSpecifiedTests=false")),
            folder,
            Map.empty,
            reports("target/surefire-reports/"),
            jacoco(
              "target/site/jacoco/",
              "Maven made no coverage report. If pom.xml sets argLine for Surefire, begin it with @{argLine}"
            )
          )
        )
      case Kind.Gradle => program(folder, root, "gradlew", "gradle").map(command =>
          TestPlan(
            "Gradle",
            command ++ Vector("--console=plain") ++
              (if !coverage then Vector.empty
               else {
                 val script = Files.createTempFile("aivrelon-coverage-", ".gradle")
                 script.toFile.deleteOnExit()
                 Files.writeString(script, Coverage.gradleScript)
                 Vector("--init-script", script.toString, "--continue")
               }) ++ Vector("cleanTest", "test") ++ names.flatMap(test => Vector("--tests", "*" + test)),
            folder,
            Map.empty,
            reports("build/test-results/"),
            jacoco("build/reports/jacoco/test/", "Gradle made no coverage report. Its output says why")
          )
        )
      case Kind.Pytest =>
        val python =
          Some(PythonHome.inside(folder)).filter(Files.isExecutable(_)).map(_.toString).getOrElse(PythonHome.name)
        val report = Files.createTempFile("aivrelon-pytest-", ".xml")
        report.toFile.deleteOnExit()
        val data = Option.when(coverage)(Files.createTempDirectory("aivrelon-coverage-"))
        // Every file of the project counts, also one that no test imports.
        val counted = data.toVector.flatMap(temp =>
          Vector(
            "-m",
            "coverage",
            "run",
            "--branch",
            "--data-file=" + temp.resolve("data"),
            "--source=" + folder,
            "--omit=*/.venv/*,*/venv/*,*/site-packages/*"
          )
        )
        Right(TestPlan(
          "pytest",
          Vector(python) ++ counted ++
            Vector("-m", "pytest", "-q", "-o", "junit_family=xunit1", "--junitxml=" + report) ++ chosen.map(_.toString),
          folder,
          Map.empty,
          _ => {
            val text = Try(Files.readString(report)).getOrElse("");
            Problems.ignore("A temporary report that stays is emptied by the system")(Files.deleteIfExists(report));
            read(text, folder)
          },
          data.map(temp =>
            _ => {
              val json = temp.resolve("report.json")
              val made = Try(ToolRun(
                Vector(python, "-m", "coverage", "json", "--data-file=" + temp.resolve("data"), "-o", json.toString),
                folder
              ).result())
              val found = Try(Coverage.readPython(Files.readString(json), folder)).toOption.filter(_.nonEmpty)
                .toRight("coverage.py made no report. " + made.fold(_.getMessage, _.all.takeRight(2000)))
              Vector(json, temp.resolve("data"), temp).foreach(path => Try(Files.deleteIfExists(path)))
              found
            }
          )
        ))

  /** A JUnit report: of Maven's Surefire, of Gradle or of pytest. */
  def read(xml: String, folder: Path): Vector[TestResult] = Try {
    val factory = DocumentBuilderFactory.newInstance()
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    factory.setExpandEntityReferences(false)
    val document = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(xml.getBytes("UTF-8")))
    def elements(of: org.w3c.dom.NodeList) =
      Vector.tabulate(of.getLength)(of.item(_)).collect { case element: Element => element }
    var sources = Map.empty[String, Option[Path]]
    def source(classname: String): Option[Path] =
      val path = classname.takeWhile(_ != '$').replace('.', '/')
      if !sources.contains(path) then
        sources += path ->
          Vector("src/test/java", "src/test/kotlin", "src/test/scala", "src/main/java", "src/main/kotlin")
            .flatMap(base =>
              Vector(".java", ".kt", ".scala").map(extension => folder.resolve(base).resolve(path + extension))
            ).find(Files.isRegularFile(_))
      sources(path)
    elements(document.getElementsByTagName("testcase")).map { test =>
      val children = elements(test.getChildNodes)
      val bad = children.find(child => child.getTagName == "failure" || child.getTagName == "error")
      val message = bad.fold("")(child =>
        Vector(child.getAttribute("message"), child.getTextContent.trim).filter(_.nonEmpty).distinct.mkString("\n\n")
      )
      val state = if bad.nonEmpty then TestState.Failed
      else if children.exists(_.getTagName == "skipped") then TestState.Skipped else TestState.Passed
      val classname = test.getAttribute("classname")
      val written = Some(test.getAttribute("file")).filter(_.nonEmpty).map(folder.resolve(_).normalize())
      val file = written.orElse(source(classname))
      val inTrace = file.flatMap(path =>
        (java.util.regex.Pattern.quote(path.getFileName.toString) + ":(\\d+)").r.findAllMatchIn(
          message
        ).flatMap(_.group(1).toIntOption).toVector.lastOption
      )
      val group = if written.nonEmpty then "" else classname.substring(classname.lastIndexOf('.') + 1)
      TestResult(
        file,
        Vector(group, test.getAttribute("name")).filter(_.nonEmpty).mkString(" > "),
        state,
        test.getAttribute("time").toDoubleOption.fold(0L)(seconds => (seconds * 1000).toLong),
        message,
        inTrace.orElse(test.getAttribute("line").toIntOption.map(_ + 1))
      )
    }
  }.getOrElse(Vector.empty)
