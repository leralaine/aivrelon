package forge

import javafx.scene.control.{Button, Label}
import scala.jdk.CollectionConverters.*

/** The assistant remembers the dialog and reads the project for its agent (aivrelon-166). */
class AppAgentChatTest extends AppSuite:
  override protected def files = Map("notes.txt" -> "blue-whale\n")

  private def said: Vector[String] =
    def texts(node: javafx.scene.Node): Vector[String] = node match
      case button: Button                => Vector(button.getText)
      case label: Label                  => Vector(label.getText)
      case box: javafx.scene.layout.Pane => box.getChildren.asScala.toVector.flatMap(texts)
      case _                             => Vector.empty
    texts(ide.chatMessages)

  test("the agent reads a file in Plan only and the next message still knows the dialog") {
    assume(!PlatformTools.windows, "The stand-in for Claude is a shell script")
    // It asks to read notes.txt until what was read is in the dialog, then says how many messages of the person it got.
    val fake = java.nio.file.Files.createTempFile("claude", ".sh")
    java.nio.file.Files.writeString(
      fake,
      """#!/bin/sh
        |input=$(cat)
        |case "$input" in
        |  *"Read notes.txt ("*)
        |    n=$(printf '%s\n' "$input" | grep -c '^PERSON:$')
        |    case "$input" in *blue-whale*) w=yes;; *) w=no;; esac
        |    echo "persons=$n whale=$w";;
        |  *) echo '{"aivrelon":"read","path":"notes.txt"}';;
        |esac
        |""".stripMargin
    )
    fake.toFile.setExecutable(true)
    val before = CliLocator.chosen
    CliLocator.chosen = kind => if kind == CliKind.Claude then Some(fake.toString) else before(kind)
    try
      on {
        ide.state.aiCodeAccess.set(true)
        ide.state.provider.set("Claude")
        assertEquals(ide.access.mode, AccessMode.Plan)
        ide.sendPrompt("first question", typed = false)
      }
      waitFor("the answer after reading")(said.contains("persons=1 whale=yes"))
      assert(said.contains("Read notes.txt (1 lines)"), said.mkString("\n"))
      on(ide.sendPrompt("second question", typed = false))
      waitFor("the second answer")(said.contains("persons=2 whale=yes"))
      waitFor("the assistant is free")(!ide.aiBusy)
      waitFor("the dialog is kept in the project")(
        ChatStore.load(folder).map(_.text).containsSlice(Vector("second question", "persons=2 whale=yes"))
      )
      on {
        ide.newChat()
        ide.sendPrompt("third question", typed = false)
      }
      waitFor("the answer of the new chat")(said.contains("persons=1 whale=yes"))
      assertEquals(on(ide.chatHistory.turns.count(_.role == ChatTurn.Role.Person)), 1)
    finally CliLocator.chosen = before
  }
