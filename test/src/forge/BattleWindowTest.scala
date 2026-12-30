package forge

import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import javafx.scene.control.{ListCell, ListView, TextArea}

/** The conversation of Battle in its window, with an assistant that is played here: it asks for a file, answers with a
  * file outside the project, and repairs that when it is told why.
  */
class BattleWindowTest extends UiSuite:
  private final class Said(text: String) extends AiRequest:
    val result: CompletableFuture[CliResult] = CompletableFuture.completedFuture(CliResult(0, text, "", false, false))
    def cancel(): Unit = ()

  test("an assistant reads a file it asked for, is told what was wrong, and its repaired answer is tried") {
    val root = Files.createTempDirectory("aivrelon-battle-window").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    Files.writeString(root.resolve("b.txt"), "bee\n")
    val into = Files.createTempDirectory("aivrelon-battle-copies")
    val questions = java.util.concurrent.ConcurrentLinkedQueue[String]()
    val replies = Iterator(
      """{"read": ["b.txt"]}""",
      """{"title": "Wrong", "changes": [{"file": "../outside.txt", "content": "x"}]}""",
      """{"title": "Right", "changes": [{"file": "a.txt", "content": "one\nbee\n"}]}"""
    )
    val played = BattleWindow.Contender("Played", question => { questions.add(question); Said(replies.next()) })
    val view = on(BattleWindow.content(root, () => Project.scan(root), "a.txt", Vector(played), () => (), into))
    shown(view)
    on {
      nodes(view).collectFirst {
        case area: TextArea if area.getPromptText == "What should be done?" => area
      }.get.setText("Use b in a")
    }
    press(view, "Start")
    def list = nodes(view).collectFirst { case found: ListView[?] => found }.get
    def line =
      nodes(list).collect { case cell: ListCell[?] if cell.getText != null => cell.getText }.headOption.getOrElse("")
    waitFor("the repaired answer is tried")(line.startsWith("Played: 1 files"))
    val asked = questions.toArray.map(_.toString).toVector
    assertEquals(asked.size, 3)
    assert(!asked(0).contains("--- b.txt") && asked(1).contains("--- b.txt\nbee"), asked(1).take(400))
    assert(asked(2).contains("Your last answer could not be used"), asked(2).take(600))
    val summary = on(line)
    assert(summary.contains("read 1 more files") && summary.contains("repaired its answer"), summary)
    assertEquals(Files.readString(root.resolve("a.txt")), "one\n")
  }
