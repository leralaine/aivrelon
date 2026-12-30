package forge

import javafx.scene.control.{Button, Label}
import scala.jdk.CollectionConverters.*

/** `/model` in the assistant is answered by aivrelon itself. */
class ModelCommandTest extends AppSuite:
  override protected def files = Map("a.txt" -> "a\n")

  private def said: Vector[String] =
    def texts(node: javafx.scene.Node): Vector[String] = node match
      case button: Button                => Vector(button.getText)
      case label: Label                  => Vector(label.getText)
      case box: javafx.scene.layout.Pane => box.getChildren.asScala.toVector.flatMap(texts)
      case _                             => Vector.empty
    texts(ide.chatMessages)

  test("a model is listed, chosen and left again") {
    assume(!PlatformTools.windows, "The stand-in for Claude is a shell script")
    val fake = java.nio.file.Files.createTempFile("claude", ".sh")
    java.nio.file.Files.writeString(
      fake,
      """#!/bin/sh
      |cat >/dev/null
      |echo '{"type":"control_response","response":{"response":{"models":[{"value":"sonnet","description":"Sonnet 5 - test"}]}}}'
      |""".stripMargin
    )
    fake.toFile.setExecutable(true)
    val before = CliLocator.chosen
    CliLocator.chosen = kind => if kind == CliKind.Claude then Some(fake.toString) else before(kind)
    try
      on { ide.state.provider.set("Claude"); ide.sendPrompt("/model", typed = true) }
      waitFor("the list of models")(said.exists(_.startsWith("Sonnet 5")))
      on(ide.sendPrompt("/model sonnet", typed = true))
      assertEquals(on(ide.chosenModel(CliKind.Claude)), Some("sonnet"))
      on(ide.sendPrompt("/model default", typed = true))
      assertEquals(on(ide.chosenModel(CliKind.Claude)), None)
    finally CliLocator.chosen = before
  }
