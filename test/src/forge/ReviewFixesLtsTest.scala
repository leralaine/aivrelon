package forge

import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javafx.scene.control.Button

/** What the review before the long-term release found. */
class ReviewFixesLtsTest extends UiSuite:
  private def project() =
    val root = Files.createTempDirectory("aivrelon-lts").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    root

  test("Stop pressed while the project is copied asks nobody") {
    val root = project()
    val asks = AtomicInteger()
    val into = Files.createTempDirectory("aivrelon-copies")
    val part = shown(BattleWindow.content(
      root,
      () => Project.scan(root),
      "",
      Vector(BattleWindow.Contender("A", _ => { asks.incrementAndGet(); fail("asked") })),
      () => (),
      into
    ))
    on {
      val found = nodes(part)
      found.collectFirst {
        case area: javafx.scene.control.TextArea if area.getPromptText == "What should be done?" => area
      }.get.setText("do it")
      def button(title: String) = found.collectFirst { case one: Button if one.getText == title => one }.get
      button("Start").fire()
      button("Stop").fire()
    }
    waitFor("the copy is gone")(Copies.list(into).isEmpty && nodes(part).exists {
      case label: javafx.scene.control.Label => label.getText.startsWith("Stopped")
      case _                                 => false
    })
    assertEquals(asks.get, 0)
  }

  test("what an assistant printed when it failed is not written into the journal") {
    val root = project()
    val result = Battle.attempt(
      root,
      "Codex",
      Left("the model wrote: a private plan"),
      false,
      3,
      Files.createTempDirectory("aivrelon-copies")
    )
    assert(!result.journal.contains("private"), result.journal)
  }

  test("a source folder named as build results is copied, the results of a build are not") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies")
    for name <- Vector("src/app/build/Plan.java", "build/a.class", "module/target/a.class") do
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), "x")
    Files.writeString(root.resolve("module/pom.xml"), "<project/>")
    val copy = Copies.make(root, "c", into).toOption.get
    assert(Files.exists(copy.resolve("src/app/build/Plan.java")))
    assert(!Files.exists(copy.resolve("build")) && !Files.exists(copy.resolve("module/target")))
  }

  test("a copy shown in a window is held, and Delete Copies leaves it") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies").toRealPath()
    val copy = Copies.make(root, "copy-shown", into).toOption.get
    val held = Copies.hold(copy, into)
    assert(held.nonEmpty, "the copy was not held")
    assertEquals(Copies.kept(into, except = root), Vector.empty)
    held.foreach(_.close())
    assertEquals(Copies.kept(into, except = root), Vector(copy))
  }

  test("keys of more kinds do not get into the journal") {
    for secret <- Vector(
        "-----BEGIN RSA PRIVATE KEY-----\nMIIabc",
        "eyJhbGciOiJIUzI1.eyJzdWIiOiIxMjM0.abc-def",
        "AIzaSyA1234567890abcdefghijklmnopqrstu",
        "password hunter2x"
      )
    do
      val told = FlightRecorder.clean("said " + secret)
      assert(told.contains("***") && !told.contains(secret.takeRight(6)), told)
  }

  test("the end of a long log is kept") {
    val kept = CodeHost.end(java.io.ByteArrayInputStream(("a" * 200_000 + "the error").getBytes), 1000)
    assertEquals(kept.length, 1000)
    assert(String(kept).endsWith("the error"))
  }

  test("a way of merging that is refused is followed by the next") {
    var tried = Vector.empty[String]
    val http: HttpCall = (method, _, body) =>
      if method == "GET" then HttpReply(200, "{}")
      else
        tried :+= body.get.get("merge_method").getAsString
        if tried.size == 1 then HttpReply(405, """{"message":"Merge commits are not allowed"}""")
        else HttpReply(200, "{}")
    assertEquals(
      CodeHost(
        HostKind.GitHub,
        "github.com",
        http
      ).merge("o/r", PullRequest(1, "t", "a", "h", "main", "u", false, false, "abc1234")),
      "squash"
    )
  }

  test("a list in a span of a trace is shown with what it holds") {
    def field(number: Int, bytes: Array[Byte]) = Array((number << 3 | 2).toByte, bytes.length.toByte) ++ bytes
    def text(value: String) = field(1, value.getBytes)
    val list = field(5, field(1, text("a")) ++ field(1, text("b")))
    val span = field(9, field(1, "tags".getBytes) ++ field(2, list)) ++ field(5, "op".getBytes)
    assertEquals(Traces.protobuf(field(1, field(2, field(2, span)))).head.attributes("tags"), "[a, b]")
  }

  test("the report step writes the report, and a stopped workflow does no more steps") {
    val root = project()
    assert(Workflow.execute(root, "r: report\n", false, (_, _) => None).toOption.get.head.state ==
      Workflow.State.Passed)
    assert(Files.readString(root.resolve(Workflow.reportFile)).startsWith("# Workflow"))
    val job = Jobs.Job("w", "w")
    val outcomes = Workflow.execute(
      root,
      "a: approval\nb: report after a\n",
      false,
      (_, _) => { job.cancel(); Some(true) },
      job = Some(job)
    ).toOption.get
    assertEquals(outcomes.map(_.state), Vector(Workflow.State.Passed, Workflow.State.Skipped))
  }
