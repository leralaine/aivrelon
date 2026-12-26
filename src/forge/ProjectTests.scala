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

  private def has(folder: Path, names: String*): Boolean = names.exists(name => Files.isRegularFile(folder.resolve(name)))

  /** The folder whose tests the open file belongs to: the nearest one with a build file, at most the project's own. */
  def find(root: Path, open: Option[Path]): Option[(Kind, Path)] =
    val python = open.exists(_.toString.endsWith(".py"))
    val start = open.filter(_.startsWith(root)).map(_.getParent).getOrElse(root)
    val folders = Iterator.iterate(start)(_.getParent).takeWhile(folder => folder != null && folder.startsWith(root)).toVector
    def jvm = folders.collectFirst {
      case folder if has(folder, "pom.xml") => Kind.Maven -> folder
      case folder if has(folder, "build.gradle", "build.gradle.kts") => Kind.Gradle -> folder
    }
    def pytest = folders.find(folder => has(folder, "pytest.ini", "pyproject.toml", "setup.py", "requirements.txt", "conftest.py")).orElse(Option.when(python)(root)).map(Kind.Pytest -> _)
    if python then pytest else jvm.orElse(pytest)

  /** The wrapper of the project goes first: it brings the version the project wants. */
  private def program(folder: Path, root: Path, wrapper: String, name: String): Either[String, Vector[String]] =
    val file = if PlatformTools.windows then wrapper + (if wrapper == "mvnw" then ".cmd" else ".bat") else wrapper
    Iterator.iterate(folder)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).map(_.resolve(file)).find(Files.isRegularFile(_)) match
      case Some(found) if PlatformTools.windows => Right(Vector(found.toString))
      // A wrapper that lost its right to run, as after unpacking an archive, is still a script.
      case Some(found) => Right(if Files.isExecutable(found) then Vector(found.toString) else Vector("sh", found.toString))
      case None => PlatformTools.locate(name).map(path => Vector(path)).toRight(s"$name was not found. Install it or add the wrapper ($wrapper) to the project")

  /** `file` narrows the run to one file of tests. */
  def plan(root: Path, kind: Kind, folder: Path, file: Option[Path]): Either[String, TestPlan] =
    val started = System.currentTimeMillis() - 2000
    val name = file.map(_.getFileName.toString.replaceFirst("\\.[^.]+$", ""))
    def reports(places: String*)(result: ToolRun.Result): Vector[TestResult] =
      // Only what this run wrote: an old report must not look like a new one.
      val found = Using.resource(Files.walk(folder, 8))(_.iterator.asScala.filter { path =>
        val where = folder.relativize(path).toString.replace('\\', '/')
        where.endsWith(".xml") && places.exists(place => where.startsWith(place) || where.contains("/" + place)) && Files.getLastModifiedTime(path).toMillis >= started
      }.toVector)
      found.sorted.flatMap(path => read(Files.readString(path), folder))
    kind match
      case Kind.Maven => program(folder, root, "mvnw", "mvn").map(command => TestPlan("Maven",
        command ++ Vector("-B", "test") ++ name.toVector.flatMap(test => Vector("-Dtest=" + test, "-Dsurefire.failIfNoSpecifiedTests=false")), folder, Map.empty,
        reports("target/surefire-reports/")))
      case Kind.Gradle => program(folder, root, "gradlew", "gradle").map(command => TestPlan("Gradle",
        command ++ Vector("--console=plain", "cleanTest", "test") ++ name.toVector.flatMap(test => Vector("--tests", "*" + test)), folder, Map.empty,
        reports("build/test-results/")))
      case Kind.Pytest =>
        val python = Some(PythonHome.inside(folder)).filter(Files.isExecutable(_)).map(_.toString).getOrElse(PythonHome.name)
        val report = Files.createTempFile("aivrelon-pytest-", ".xml")
        report.toFile.deleteOnExit()
        Right(TestPlan("pytest", Vector(python, "-m", "pytest", "-q", "-o", "junit_family=xunit1", "--junitxml=" + report) ++ file.map(_.toString), folder, Map.empty,
          _ => { val text = Try(Files.readString(report)).getOrElse(""); Try(Files.deleteIfExists(report)); read(text, folder) }))

  /** A JUnit report: of Maven's Surefire, of Gradle or of pytest. */
  def read(xml: String, folder: Path): Vector[TestResult] = Try {
    val factory = DocumentBuilderFactory.newInstance()
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    factory.setExpandEntityReferences(false)
    val document = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(xml.getBytes("UTF-8")))
    def elements(of: org.w3c.dom.NodeList) = Vector.tabulate(of.getLength)(of.item(_)).collect { case element: Element => element }
    var sources = Map.empty[String, Option[Path]]
    def source(classname: String): Option[Path] =
      val path = classname.takeWhile(_ != '$').replace('.', '/')
      if !sources.contains(path) then
        sources += path -> Vector("src/test/java", "src/test/kotlin", "src/test/scala", "src/main/java", "src/main/kotlin")
          .flatMap(base => Vector(".java", ".kt", ".scala").map(extension => folder.resolve(base).resolve(path + extension))).find(Files.isRegularFile(_))
      sources(path)
    elements(document.getElementsByTagName("testcase")).map { test =>
      val children = elements(test.getChildNodes)
      val bad = children.find(child => child.getTagName == "failure" || child.getTagName == "error")
      val message = bad.fold("")(child => Vector(child.getAttribute("message"), child.getTextContent.trim).filter(_.nonEmpty).distinct.mkString("\n\n"))
      val state = if bad.nonEmpty then TestState.Failed else if children.exists(_.getTagName == "skipped") then TestState.Skipped else TestState.Passed
      val classname = test.getAttribute("classname")
      val written = Some(test.getAttribute("file")).filter(_.nonEmpty).map(folder.resolve(_).normalize())
      val file = written.orElse(source(classname))
      val inTrace = file.flatMap(path => (java.util.regex.Pattern.quote(path.getFileName.toString) + ":(\\d+)").r.findAllMatchIn(message).flatMap(_.group(1).toIntOption).toVector.lastOption)
      val group = if written.nonEmpty then "" else classname.substring(classname.lastIndexOf('.') + 1)
      TestResult(file, Vector(group, test.getAttribute("name")).filter(_.nonEmpty).mkString(" > "), state,
        test.getAttribute("time").toDoubleOption.fold(0L)(seconds => (seconds * 1000).toLong), message,
        inTrace.orElse(test.getAttribute("line").toIntOption.map(_ + 1)))
    }
  }.getOrElse(Vector.empty)
