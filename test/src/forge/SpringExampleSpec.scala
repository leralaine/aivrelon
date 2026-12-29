package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The sample in examples/spring-hibernate runs for real: its own tests prove which methods throw
  * LazyInitializationException. The analyzer has to warn in exactly those.
  */
class SpringExampleSpec extends munit.FunSuite:
  private val folder = Path.of("examples/spring-hibernate/src/main/java/shop")
  private def sources = Files.list(folder).iterator.asScala.toVector.sortBy(_.toString)
    .map(path => Analyzer.Source(path.getFileName.toString, Language.Java, Files.readString(path)))

  /** The method that a line is in: the nearest line above it that starts one. */
  private def methodAt(source: Analyzer.Source, line: Int): String =
    val start = """^    (?:public |private )?[\w<>\[\], ]+ (\w+)\(""".r
    source.text.linesIterator.take(
      line
    ).toVector.reverse.flatMap(start.findFirstMatchIn(_).map(_.group(1))).headOption.getOrElse("?")

  test("warns in every method that fails at run time, and in no other") {
    val files = sources
    val found = Analyzer.find(files).filter(_.message.contains("Lazy"))
    val places = found.map(warning =>
      warning.file.get.stripSuffix(".java") + "." + methodAt(files.find(_.name == warning.file.get).get, warning.line)
    ).toSet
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
    assertEquals(places.toVector.sorted, expected.toVector.sorted)
  }

  test("says when @Async and @Cacheable of Spring do nothing") {
    val service = Analyzer.Source(
      "Mail.java",
      Language.Java,
      """@Service
      |public class Mail {
      |  public void all() { send(); }
      |  @Async
      |  public void send() {}
      |  @Cacheable("names")
      |  private String name() { return "x"; }
      |}
      |""".stripMargin
    )
    val messages = Analyzer.find(Vector(service)).map(_.message)
    assert(messages.exists(_.contains("'send' is called from its own class")), messages)
    assert(messages.exists(_.contains("@Cacheable on 'name' is ignored")), messages)
  }

  test("knows that spring.jpa.open-in-view keeps the database open in web requests") {
    def settings(text: String) = Analyzer.Source("src/main/resources/application.properties", Language.Text, text)
    val on = Analyzer.find(sources :+ settings("spring.jpa.show-sql=false")).filter(_.message.contains("Lazy"))
    assert(!on.exists(_.file.contains("OrderController.java")), on)
    assert(on.nonEmpty && on.forall(_.message.endsWith("spring.jpa.open-in-view is on")), on.map(_.message))
    val off = Analyzer.find(sources :+ settings("spring.jpa.open-in-view=false")).filter(_.message.contains("Lazy"))
    assert(off.exists(_.file.contains("OrderController.java")), off)
  }

  test("says that a native query cannot use an entity graph") {
    assert(Analyzer.find(sources).exists(found =>
      found.file.contains("OrderCrudRepository.java") && found.message.contains("native query")
    ))
  }
