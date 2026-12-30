package forge

import java.nio.file.{Files, Path}

/** The Live Backend Map with a real program: a Java server with the OpenTelemetry agent sends its traces to the
  * receiver of aivrelon. Skipped without the agent: `scala-cli run tools/FetchOtel.scala` puts it into .tools/otel.
  */
class TracesRealTest extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(180, "s")

  /** The agent of this checkout, or of the main checkout when this is a worktree of it. */
  private def agent: Option[Path] =
    val here = Path.of(".tools", "otel", "opentelemetry-javaagent.jar")
    val main = scala.util.Try(
      ToolRun(
        Vector("git", "rev-parse", "--path-format=absolute", "--git-common-dir"),
        Path.of("").toAbsolutePath
      ).result()
    ).toOption.filter(_.exit == 0).map(found => Path.of(found.output.trim).getParent.resolve(here))
    (here +: main.toVector).find(Files.isRegularFile(_))

  test("a real Java server with the OpenTelemetry agent is drawn from its own traces") {
    val jar = agent
    assume(jar.nonEmpty, "no OpenTelemetry agent: scala-cli run tools/FetchOtel.scala")
    val folder = Files.createTempDirectory("aivrelon-traces-real")
    val program = folder.resolve("Shop.java")
    Files.writeString(
      program,
      """import com.sun.net.httpserver.HttpServer;
        |import java.net.InetSocketAddress;
        |import java.net.URI;
        |import java.net.http.*;
        |
        |public class Shop {
        |  public static void main(String[] args) throws Exception {
        |    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        |    server.createContext("/orders", exchange -> {
        |      byte[] body = "[]".getBytes();
        |      exchange.sendResponseHeaders(200, body.length);
        |      exchange.getResponseBody().write(body);
        |      exchange.close();
        |    });
        |    server.start();
        |    HttpClient client = HttpClient.newHttpClient();
        |    URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/orders");
        |    for (int i = 0; i < 3; i++) client.send(HttpRequest.newBuilder(address).build(), HttpResponse.BodyHandlers.ofString());
        |    Thread.sleep(2500);
        |    server.stop(0);
        |    System.out.println("done");
        |  }
        |}
        |""".stripMargin
    )
    val store = Traces.Store()
    val receiver = Traces.Receiver(store, 0)
    try
      val java = Path.of(System.getProperty("java.home"), "bin", "java").toString
      val run = ToolRun(
        Vector(
          java,
          "-javaagent:" + jar.get.toAbsolutePath,
          // A program started from its source looks like a tool of the JDK, which the agent leaves alone.
          "-Dotel.javaagent.enabled=true",
          "-Dotel.service.name=shop",
          "-Dotel.traces.exporter=otlp",
          "-Dotel.metrics.exporter=none",
          "-Dotel.logs.exporter=none",
          "-Dotel.exporter.otlp.protocol=http/protobuf",
          "-Dotel.exporter.otlp.traces.endpoint=" + receiver.address + "/v1/traces",
          "-Dotel.bsp.schedule.delay=200",
          "-Dotel.javaagent.logging=none",
          program.toString
        ),
        folder
      ).result()
      assertEquals(run.exit, 0, run.all.takeRight(2000))
      val end = System.nanoTime() + 20_000_000_000L
      while store.spans.size < 2 && System.nanoTime() < end do Thread.sleep(100)
      val operations = Traces.operations(store.spans)
      val told = operations.map(one => s"${one.service} ${one.name} ${one.calls}").mkString("\n")
      assert(operations.exists(_.service == "shop"), told)
      // The server and the client both appear, three times each, and the client calls the server.
      assert(operations.exists(one => one.name.startsWith("GET") && one.calls >= 3), told)
      assert(Traces.tree(store.spans).exists(_._1 > 0), "no span has a parent: " + told)
    finally receiver.close()
  }
