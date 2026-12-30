package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The Java sample, which runs for real, written again in Kotlin: the analyzer has to warn in the same methods. */
class KotlinLazySpec extends munit.FunSuite:
  private val folder = Path.of("examples/spring-hibernate-kotlin/src/main/kotlin/shop")
  private def sources = Files.list(folder).iterator.asScala.toVector.sortBy(_.toString)
    .map(path => Analyzer.Source(path.getFileName.toString, Language.Kotlin, Files.readString(path)))

  /** The function that a line is in: the nearest line above it that starts one. */
  private def functionAt(source: Analyzer.Source, line: Int): String =
    val start = """^    (?:public |private )?fun (\w+)\(""".r
    source.text.linesIterator.take(
      line
    ).toVector.reverse.flatMap(start.findFirstMatchIn(_).map(_.group(1))).headOption.getOrElse("?")

  private def classAt(source: Analyzer.Source, line: Int): String =
    source.text.linesIterator.take(line).toVector.reverse.flatMap("""^(?:class|object) (\w+)""".r.findFirstMatchIn(
      _
    ).map(_.group(1))).headOption.getOrElse("?")

  private def places(files: Vector[Analyzer.Source]) =
    Analyzer.find(files).filter(_.message.contains("LazyInitialization")).map { warning =>
      val file = files.find(_.name == warning.file.get).get
      classAt(file, warning.line) + "." + functionAt(file, warning.line)
    }.toSet

  test("warns in every function that fails at run time, and in no other") {
    val expected = Vector(
      "typedVariable",
      "inferredVariable",
      "chain",
      "loop",
      "lambda",
      "entityMethod",
      "graphWithoutProduct",
      "joinedSomethingElse",
      "count"
    ).map("ReportService." + _).toSet ++ Set("OrderController.count", "OrderController.all") ++
      Vector(
        "page",
        "plainSpecification",
        "onlyJoined",
        "specificationWithoutProduct",
        "graphTooSmall"
      ).map("SearchService." + _) ++
      Vector("plain", "joined", "inSql", "crudById", "crudAll", "sorted", "pageWithoutItems").map("QueryService." + _)
    assertEquals(places(sources).toVector.sorted, expected.toVector.sorted)
  }

  test("says that a native query cannot use an entity graph") {
    assert(Analyzer.find(sources).exists(found =>
      found.file.contains("Repositories.kt") && found.message.contains("native query")
    ))
  }

  test("knows that spring.jpa.open-in-view keeps the database open in web requests") {
    val settings =
      Analyzer.Source("src/main/resources/application.properties", Language.Text, "spring.jpa.show-sql=false")
    val on = places(sources :+ settings)
    assert(on.nonEmpty && !on.exists(_.startsWith("OrderController")), on)
  }
