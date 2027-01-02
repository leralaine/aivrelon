package forge

import javafx.scene.control.{Button, Hyperlink, Label}
import scala.jdk.CollectionConverters.*

/** The Context view beside an answer of the assistant, and the facts and assumptions it marked (aivrelon-176). */
class AppContextViewTest extends AppSuite:
  override protected def files = Map(
    "AGENTS.md" -> "Rules of this project: keep changes small.\n",
    "src/App.scala" -> "object App:\n  val password = \"hunter2345\"\n  def main(args: Array[String]): Unit = ()\n"
  )

  private def texts(node: javafx.scene.Node): Vector[String] = node match
    case button: Button                => Vector(button.getText)
    case link: Hyperlink               => Vector(link.getText)
    case label: Label                  => Vector(label.getText)
    case box: javafx.scene.layout.Pane => box.getChildren.asScala.toVector.flatMap(texts)
    case _                             => Vector.empty

  private def said: Vector[String] = texts(ide.chatMessages)

  test("an answer shows what its request carried: the rules, the file and its version, the removed secret") {
    assume(!PlatformTools.windows, "The stand-in for Claude is a shell script")
    // It keeps the request beside itself and answers with a fact, an unproved fact and an assumption.
    val seen = java.nio.file.Files.createTempFile("request", ".txt")
    val fake = java.nio.file.Files.createTempFile("claude", ".sh")
    java.nio.file.Files.writeString(
      fake,
      s"""#!/bin/sh
         |cat > '$seen'
         |echo 'The plan:'
         |echo '- Fact: App has a main method (src/App.scala:3)'
         |echo '- Fact: it reads a file (src/App.scala:90)'
         |echo '- Assumption: nobody calls it from elsewhere'
         |""".stripMargin
    )
    fake.toFile.setExecutable(true)
    val before = CliLocator.chosen
    CliLocator.chosen = kind => if kind == CliKind.Claude then Some(fake.toString) else before(kind)
    try
      open("src/App.scala")
      on {
        ide.state.aiCodeAccess.set(true)
        ide.state.provider.set("Claude")
        ide.sendPrompt("plan the change", typed = false)
      }
      waitFor("the answer")(said.exists(_.contains("Assumption: nobody calls it")))
      val request = java.nio.file.Files.readString(seen)
      assert(request.contains("Rules of this project: keep changes small."), request)
      assert(!request.contains("hunter2345") && request.contains("[secret removed]"), request)
      val button = on(ide.chatMessages.lookupAll(".chip-button").asScala.collect {
        case b: Button if b.getText.startsWith("Context · ") => b
      }.lastOption).getOrElse(fail("no Context button under the answer: " + said.mkString("\n")))
      assert(button.getText.contains("1 secret removed"), button.getText)
      on(button.fire())
      val shown = said
      val version = ContextPack.version(on(ide.editorText))
      assert(
        shown.contains("AGENTS.md @" + ContextPack.version("Rules of this project: keep changes small.\n") +
          " · 43 characters"),
        shown.mkString("\n")
      )
      assert(
        shown.exists(line => line.startsWith("src/App.scala @" + version) && line.contains("REMOVED 1 secret")),
        shown.mkString("\n")
      )
      assert(shown.exists(_.startsWith("1 messages")), shown.mkString("\n"))
      waitFor("the facts and assumptions")(said.exists(_.startsWith("Facts and assumptions")))
      val marks = said
      assert(marks.contains("Fact: App has a main method (src/App.scala:3)"), marks.mkString("\n"))
      assert(marks.exists(_.startsWith("Unproved fact (src/App.scala:90 is not in the project)")), marks.mkString("\n"))
      // After a restart the answer still knows what it saw.
      waitFor("the dialog is kept with the list")(
        ChatStore.load(folder).exists(_.context.exists(_.items.exists(_.name == "AGENTS.md")))
      )
    finally CliLocator.chosen = before
  }
