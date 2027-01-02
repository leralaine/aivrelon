package forge

import java.nio.file.Files
import java.util.concurrent.{CompletableFuture, ConcurrentLinkedQueue}
import javafx.scene.control.{Label, ListView, TextArea, TextField}
import scala.jdk.CollectionConverters.*

/** Tools → Arena with one played assistant: the verdict comes, a point is edited, a rejection runs it again with the
  * reason, and the approval makes the tasks.
  */
class ArenaWindowTest extends UiSuite:
  private final class Said(text: String) extends AiRequest:
    val result: CompletableFuture[CliResult] = CompletableFuture.completedFuture(CliResult(0, text, "", false, false))
    def cancel(): Unit = ()

  test("aivrelon-181 the arena window runs, lets the person edit, reject and approve") {
    val root = Files.createTempDirectory("aivrelon-arena-window").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\ntwo\n")
    val into = Files.createTempDirectory("aivrelon-arena-copies")
    val asked = ConcurrentLinkedQueue[String]()
    val played = BattleWindow.Contender(
      "Played",
      question =>
        asked.add(question)
        Said(
          if question.contains("You are the judge") then
            """{"points": [{"question": 1, "text": "Keep two lines", "why": "Enough", "from": ["minimal"], "criteria": ["a.txt has two lines"]}]}"""
          else
            """{"answers": [{"question": 1, "proposal": "Keep two lines", "why": "Enough"}],
              | "claims": [{"file": "a.txt", "line": 2, "quote": "two", "says": "the second line is two"}]}""".stripMargin
        )
    )
    var made = Vector.empty[String]
    val view = shown(ArenaWindow.content(root, "a.txt", Vector(played), names => made = names, into))
    def area(prompt: String) =
      nodes(view).collectFirst { case found: TextArea if found.getPromptText == prompt => found }.get
    def verdict = nodes(view).collectFirst { case found: TextArea if found.getAccessibleText == "Verdict" => found }.get
    def said = nodes(view).collect { case label: Label => label.getText }.lastOption.getOrElse("")
    on {
      area("Questions, one on a line").setText("How many lines?")
      area("Stances, one on a line: name: what it puts first").setText("minimal")
    }
    press(view, "Start")
    waitFor("the verdict")(verdict.getText.contains("P1. Keep two lines"))
    assert(on(said).startsWith("The verdict waits for you"), on(said))
    on {
      nodes(view).collectFirst {
        case list: ListView[?] if list.getItems.asScala.exists(_.toString.startsWith("P1.")) => list
      }
        .get.getSelectionModel.select(0)
      area("The words of the chosen point").setText("Keep exactly two lines")
    }
    press(view, "Save Point")
    waitFor("the edited point")(verdict.getText.contains("P1. [edited by you] Keep exactly two lines"))
    press(view, "Reject and Run Again")
    assert(on(said).startsWith("Say why"), on(said))
    on(nodes(view).collectFirst { case field: TextField if field.getPromptText.startsWith("Why reject") => field }.get
      .setText("Say why two"))
    press(view, "Reject and Run Again")
    waitFor("the second verdict")(said.startsWith("The verdict waits for you") && Arena.list(root).size == 2)
    assert(asked.asScala.last.contains("- Say why two"), asked.asScala.last.take(600))
    assertEquals(
      Arena.list(root).flatMap(Arena.load(root, _).toOption).map(_.state).toSet,
      Set(Arena.State.Waiting, Arena.State.Rejected)
    )
    assert(!Files.exists(root.resolve("specs")))
    press(view, "Approve")
    waitFor("the tasks")(made.nonEmpty)
    assertEquals(made, Vector("question-1-how-many-lines"))
    assert(Files.readString(
      root.resolve("specs/question-1-how-many-lines/requirements.md")
    ).contains("## R-1. Keep two lines"))
    assertEquals(Copies.list(into), Vector.empty)
  }
