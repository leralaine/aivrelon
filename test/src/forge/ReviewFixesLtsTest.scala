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
    val part = shown(BattleWindow.content(root, () => Project.scan(root), "", Vector(BattleWindow.Contender("A", _ => { asks.incrementAndGet(); fail("asked") })), () => (), into))
    on {
      val found = nodes(part)
      found.collectFirst { case area: javafx.scene.control.TextArea if area.getPromptText == "What should be done?" => area }.get.setText("do it")
      def button(title: String) = found.collectFirst { case one: Button if one.getText == title => one }.get
      button("Start").fire()
      button("Stop").fire()
    }
    waitFor("the copy is gone")(Copies.list(into).isEmpty && nodes(part).exists { case label: javafx.scene.control.Label => label.getText.startsWith("Stopped") case _ => false })
    assertEquals(asks.get, 0)
  }

  test("what an assistant printed when it failed is not written into the journal") {
    val root = project()
    val result = Battle.attempt(root, "Codex", Left("the model wrote: a private plan"), false, 3, Files.createTempDirectory("aivrelon-copies"))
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

  test("the report step writes the report, and a stopped workflow does no more steps") {
    val root = project()
    assert(Workflow.execute(root, "r: report\n", false, (_, _) => None).toOption.get.head.state == Workflow.State.Passed)
    assert(Files.readString(root.resolve(Workflow.reportFile)).startsWith("# Workflow"))
    val job = Jobs.Job("w", "w")
    val outcomes = Workflow.execute(root, "a: approval\nb: report after a\n", false, (_, _) => { job.cancel(); Some(true) }, job = Some(job)).toOption.get
    assertEquals(outcomes.map(_.state), Vector(Workflow.State.Passed, Workflow.State.Skipped))
  }
