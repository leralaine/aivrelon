package forge

import com.google.gson.JsonParser
import java.nio.file.{Files, Path}
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Which lines of a file the tests ran, counted from 1. `partial`: only some of the ways through the line. */
case class FileCoverage(covered: Set[Int], partial: Set[Int], missed: Set[Int]):
  def run: Int = covered.size + partial.size
  def lines: Int = run + missed.size
  def percent: Int = Coverage.percent(run, lines)
  def mark(line: Int): Option[String] =
    if covered(line) then Some("covered")
    else if partial(line) then Some("partial") else Option.when(missed(line))("missed")

/** Reads the reports of JaCoCo (Java, Kotlin) and of coverage.py (Python). */
object Coverage:
  val jacoco = "0.8.16"

  /** Rounded down: 100% means that every line ran. */
  def percent(run: Int, lines: Int): Int = if lines == 0 then 100 else run * 100 / lines

  /** An XML report of JaCoCo. `folder` is the module the report is about. */
  def readJacoco(xml: String, folder: Path): Map[Path, FileCoverage] =
    val factory = DocumentBuilderFactory.newInstance()
    // The report names a DTD that must not be looked for.
    factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    factory.setExpandEntityReferences(false)
    val document = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(xml.getBytes("UTF-8")))
    def elements(of: org.w3c.dom.NodeList) =
      Vector.tabulate(of.getLength)(of.item(_)).collect { case element: Element => element }
    val roots = Vector("main", "test").flatMap(part =>
      Vector("java", "kotlin", "scala").map(language => folder.resolve("src").resolve(part).resolve(language))
    ).filter(Files.isDirectory(_))
    lazy val everySource: Vector[Path] = roots.flatMap(root =>
      Try(
        Using.resource(Files.walk(root))(_.iterator.asScala.filter(Files.isRegularFile(_)).toVector)
      ).getOrElse(Vector.empty)
    )
    elements(document.getElementsByTagName("sourcefile")).flatMap { source =>
      val name = source.getAttribute("name")
      val inPackage = source.getParentNode.asInstanceOf[Element].getAttribute("name")
      // Kotlin does not ask that a file lies in the folders of its package: then the name must do, when only one file has it.
      val file = roots.map(_.resolve(inPackage).resolve(name)).find(Files.isRegularFile(_))
        .orElse(Some(everySource.filter(_.getFileName.toString == name)).filter(_.size == 1).map(_.head))
      val lines = elements(source.getElementsByTagName("line")).map { line =>
        def number(of: String) = line.getAttribute(of).toIntOption.getOrElse(0)
        val kind = if number("ci") == 0 then 2 else if number("mi") > 0 || number("mb") > 0 then 1 else 0
        number("nr") -> kind
      }
      def of(kind: Int) = lines.collect { case (line, `kind`) => line }.toSet
      file.map(_ -> FileCoverage(of(0), of(1), of(2)))
    }.toMap

  /** A JSON report of coverage.py. Its paths are relative to the folder of the run. */
  def readPython(json: String, folder: Path): Map[Path, FileCoverage] =
    JsonParser.parseString(json).getAsJsonObject.getAsJsonObject("files").entrySet.asScala.map { entry =>
      val file = entry.getValue.getAsJsonObject
      def numbers(name: String) =
        Option(file.getAsJsonArray(name)).fold(Set.empty[Int])(_.asScala.map(_.getAsInt).toSet)
      val half = Option(
        file.getAsJsonArray("missing_branches")
      ).fold(Set.empty[Int])(_.asScala.map(_.getAsJsonArray.get(0).getAsInt).toSet)
      val executed = numbers("executed_lines")
      folder.resolve(entry.getKey).normalize() ->
        FileCoverage(executed -- half, executed & half, numbers("missing_lines"))
    }.toMap

  /** Each covered file of the project with its text. A report may name any path: only regular files inside `root` are
    * read.
    */
  def texts(root: Path, files: Map[Path, FileCoverage]): Map[Path, (FileCoverage, String)] =
    val inside = Try(root.toRealPath()).getOrElse(root)
    files.toVector.flatMap { (file, found) =>
      Try(file.toRealPath()).toOption
        .filter(at =>
          at.startsWith(inside) && java.nio.file.Files.isRegularFile(at) &&
            java.nio.file.Files.size(at) <= Project.largestScanned
        )
        .flatMap(at => Try(at -> (found, java.nio.file.Files.readString(at).replace("\r\n", "\n"))).toOption)
    }.toMap

  /** Gradle has JaCoCo of its own; this script turns it on without a change in the project. */
  val gradleScript: String =
    s"""allprojects {
       |    plugins.withId("java") {
       |        apply plugin: "jacoco"
       |        jacoco.toolVersion = "$jacoco"
       |        tasks.named("jacocoTestReport") { reports { xml.required = true } }
       |        tasks.named("test") { finalizedBy("jacocoTestReport") }
       |    }
       |}
       |""".stripMargin
