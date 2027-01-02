package forge

import javafx.scene.control.Labeled
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*

/** `/task` in the assistant makes a local task of the message and shows it in the pipeline window (aivrelon-173). */
class AppLocalTaskTest extends AppSuite:
  override protected def files = Map("a.txt" -> "a\n")
  override protected def keeps(opened: Stage): Boolean =
    Option(opened.getTitle).exists(_.endsWith("Issue to Pull Request"))

  private def window: Option[Stage] =
    Window.getWindows.asScala.collectFirst { case found: Stage if found.isShowing && keeps(found) => found }
  private def texts: Vector[String] = window.toVector.flatMap(found => nodes(found.getScene.getRoot)).collect {
    case shown: Labeled if shown.getText != null => shown.getText
  }

  test("/task makes a local task under the project and opens the pipeline window on it; a second one joins it") {
    on {
      ide.aiInput.setText("/task")
      ide.sendAiPrompt()
    }
    assert(on(ide.state.status.get).startsWith("Write the task after /task"))
    assert(window.isEmpty)
    on {
      ide.aiInput.setText("/task Count to three\nSay three.")
      ide.sendAiPrompt()
    }
    waitFor("the task is kept")(Pipeline.Store(folder).runs.nonEmpty)
    val run = Pipeline.Store(folder).runs.head
    assert(run.local)
    assertEquals(run.title, "Count to three")
    assertEquals(run.chat.head, ChatTurn(ChatTurn.Role.Person, "Count to three\nSay three."))
    assertEquals(on(ide.aiInput.getText), "")
    waitFor("the window shows it")(window.nonEmpty && texts.exists(_.startsWith("Explore")))
    // This project is not a Git repository, so explore fails and says why; nothing was asked of GitHub.
    waitFor("explore failed")(texts.exists(_.contains("not in a Git repository")))
    on {
      ide.aiInput.setText("/task Count to four")
      ide.sendAiPrompt()
    }
    waitFor("the second task is in the same window")(Pipeline.Store(folder).runs.size == 2)
    assertEquals(
      Window.getWindows.asScala.count { case found: Stage => found.isShowing && keeps(found); case _ => false },
      1
    )
  }
