package forge

import javafx.scene.control.Label

/** The Tasks panel of the real window: what runs is listed with its time, and Stop stops it. */
class AppTasksTest extends AppSuite:
  override protected def files: Map[String, String] = Map("Main.java" -> "class Main {}\n")

  private def texts = on(nodes(ide.taskView.node).collect { case label: Label => label.getText })

  test("work that runs is listed, and Stop stops it") {
    var stopped = false
    on {
      ide.showSide("tasks")
      ide.taskQueue.start("Build of the demo", "build", Some(() => stopped = true))
      ()
    }
    waitFor("the task is listed")(nodes(ide.taskView.node).exists {
      case label: Label => label.getText == "Build of the demo"
      case _            => false
    })
    assert(texts.exists(_.startsWith("running · ")), texts)
    press(ide.taskView.node, "Stop")
    assert(stopped)
    waitFor("the task says it was stopped")(nodes(ide.taskView.node).exists {
      case label: Label => label.getText.startsWith("stopped · ")
      case _            => false
    })
    assert(on(ide.sideButtons.contains("tasks")))
  }

  test("the tools of a project stand on the rail as soon as the project is open") {
    val tips = on(nodes(ide.navRail).collect { case button: javafx.scene.control.Button => button.getAccessibleText })
    assert(
      Vector("Agents and Battle", "Flight Recorder", "Live Backend Map", "Workflows", "Tasks").forall(tips.contains),
      tips
    )
  }
