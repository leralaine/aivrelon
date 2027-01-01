package forge

import javafx.scene.control.{Button, Label}
import scala.jdk.CollectionConverters.*

/** The dialog of a project comes back when aivrelon opens it again (aivrelon-166, R5). */
class AppAgentChatRestoreTest extends AppSuite:
  override protected def files = Map(
    "a.txt" -> "a\n",
    ".aivrelon/chat.json" ->
      """[{"role":"Person","text":"what did we decide?"},{"role":"Agent","text":"{\"aivrelon\":\"read\",\"path\":\"a.txt\"}"},
        |{"role":"Aivrelon","text":"Read a.txt (1 lines):\na"},{"role":"Agent","text":"To keep a.txt short."}]""".stripMargin
  )

  private def said: Vector[String] =
    def texts(node: javafx.scene.Node): Vector[String] = node match
      case button: Button                => Vector(button.getText)
      case label: Label                  => Vector(label.getText)
      case box: javafx.scene.layout.Pane => box.getChildren.asScala.toVector.flatMap(texts)
      case _                             => Vector.empty
    texts(ide.chatMessages)

  test("the earlier dialog is in the panel and in what is sent") {
    waitFor("the dialog is restored")(said.contains("To keep a.txt short."))
    val shown = on(said)
    assert(shown.contains("what did we decide?"), shown.mkString("\n"))
    assert(shown.contains("Read a.txt (1 lines)"), shown.mkString("\n"))
    assert(!shown.exists(_.contains("\"aivrelon\":\"read\"")), shown.mkString("\n"))
    assertEquals(on(ide.chatHistory.turns.size), 4)
    on(ide.newChat())
    waitFor("the empty dialog is kept")(ChatStore.load(folder).isEmpty)
  }
