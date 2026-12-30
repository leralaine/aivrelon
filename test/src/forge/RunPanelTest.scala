package forge

import javafx.scene.control.{Button, ListView, TextArea, TextField}
import javafx.stage.{Stage, Window}
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The panel of services and runs, with small Java programs of its own as the programs that are run. */
class RunPanelTest extends UiSuite:
  override protected def keeps(opened: Stage): Boolean = Option(opened.getTitle).exists(_.contains("Services"))

  private val prefs = java.util.prefs.Preferences.userRoot().node("aivrelon-test-run-" + ProcessHandle.current.pid)
  private var folder: Path = scala.compiletime.uninitialized
  private var panel: RunPanel = scala.compiletime.uninitialized
  private var said = Vector.empty[String]
  private var shows = 0
  private var remembered = Vector.empty[Path]
  private var browsed = Vector.empty[String]
  private var exits = Vector.empty[(String, Int, String, Boolean)]
  private val javaBin =
    Paths.get(System.getProperty("java.home"), "bin", if PlatformTools.windows then "java.exe" else "java").toString

  override def beforeAll(): Unit =
    super.beforeAll()
    prefs.clear()
    folder = Files.createTempDirectory("aivrelon-run").toRealPath()
    Files.writeString(
      folder.resolve("Echo.java"),
      "class Echo { public static void main(String[] a) throws Exception { System.out.println(\"Listening on http://0.0.0.0:8123/\"); var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)); System.out.println(\"got \" + in.readLine()); Thread.sleep(60000); } }\n"
    )
    on {
      panel = RunPanel(
        ui,
        prefs,
        () => shows += 1,
        said :+= _,
        remembered :+= _,
        browsed :+= _,
        (name, code, output, told) => exits :+= ((name, code, output, told))
      )
    }
    shown(panel.pane)

  override def afterAll(): Unit =
    on(panel.close())
    prefs.removeNode()
    super.afterAll()

  private def find[A](root: javafx.scene.Node)(part: PartialFunction[javafx.scene.Node, A]): Vector[A] =
    nodes(root).collect(part)
  private def output = on(find(panel.pane) { case area: TextArea => area.getText }.head)
  private def names = on(find(panel.pane) { case list: ListView[?] =>
    list.getItems.asScala.toVector.map(_.toString)
  }.head)
  private def choose(name: String) = on(find(
    panel.pane
  ) { case list: ListView[?] => list }.head.asInstanceOf[ListView[String]].getSelectionModel.select(name))
  private def targets = on(panel.target.getItems.asScala.toVector)
  private def services: Stage = Window.getWindows.asScala.collect { case s: Stage if s.isShowing && keeps(s) => s }.head
  private def fields = find(services.getScene.getRoot) { case field: TextField => field }
  private def click(text: String) = on {
    find(services.getScene.getRoot) { case button: Button if button.getText == text => button }.head.fire()
  }
  private def problem = on(find(services.getScene.getRoot) {
    case label: javafx.scene.control.Label if label.getStyleClass.contains("danger-text") => label.getText
  }.mkString)

  test("a command of the project runs, and its end is reported") {
    var result = Option.empty[Boolean]
    on(panel.runTool("version", folder, Vector(Vector(javaBin, "-version")))(ok => result = Some(ok)))
    waitFor("the program ended")(result.nonEmpty)
    assertEquals(result, Some(true))
    choose("version")
    assert(output.contains("version"), output)
    assert(shows > 0)
    assertEquals(remembered, Vector.empty[Path], "a tool does not add its folder to recent projects")
  }

  test("a command that fails is reported as failed") {
    var result = Option.empty[Boolean]
    on(panel.runTool("broken", folder, Vector(Vector(javaBin, "--no-such-option")))(ok => result = Some(ok)))
    waitFor("the program ended")(result.nonEmpty)
    assertEquals(result, Some(false))
  }

  test("the window hears the exit code and the last words of a program that failed") {
    on(panel.runTool("told", folder, Vector(Vector(javaBin, "--no-such-option")))(_ => ()))
    waitFor("the end is told")(exits.exists(_._1 == "told"))
    val (_, code, words, told) = on(exits.find(_._1 == "told").get)
    assertNotEquals(code, 0)
    assert(words.contains("no-such-option"), words)
    assert(told, "runTool tells its starter, so the window stays quiet")
  }

  test("a command that is over before the panel has listed it is still reported") {
    var result = Option.empty[Boolean]
    val list = on(find(panel.pane) { case list: ListView[?] => list }.head.asInstanceOf[ListView[String]])
    // The panel is slow between starting the program and remembering it, as on a busy computer.
    val slow: javafx.beans.value.ChangeListener[String] = (_, _, name) => if name == "quick" then Thread.sleep(3000)
    on(list.getSelectionModel.selectedItemProperty.addListener(slow))
    try
      on(panel.runTool("quick", folder, Vector(Vector(javaBin, "--no-such-option")))(ok => result = Some(ok)))
      waitFor("the end is heard")(result.nonEmpty)
    finally on(list.getSelectionModel.selectedItemProperty.removeListener(slow))
    assertEquals(result, Some(false))
  }

  test("a program that is not there says so instead of running") {
    on(panel.runTool("missing", folder, Vector(Vector("/no/such/program")))(_ => ()))
    waitFor("something is said")(said.exists(s => s.contains("missing") || s.contains("/no/such/program")))
  }

  test("a running program shows its address, takes typed text and can be stopped") {
    on(panel.runPlugin("echo", folder, Vector(javaBin, "Echo.java")))
    waitFor("the address is known", 90)(find(panel.pane) {
      case b: Button if b.getText != null && b.getText.startsWith("Open localhost") => b
    }.nonEmpty)
    on(find(panel.pane) {
      case b: Button if b.getText != null && b.getText.startsWith("Open localhost") => b
    }.head.fire())
    assertEquals(browsed, Vector("http://localhost:8123/"))
    on {
      val typed = find(panel.pane) { case field: TextField => field }.head
      typed.setText("hello")
      typed.fireEvent(javafx.event.ActionEvent())
    }
    waitFor("the program answered")(find(panel.pane) { case area: TextArea => area.getText }.head.contains("got hello"))
    // Asked to run it again, it only says that it runs already.
    on(panel.runTool("echo", folder, Vector(Vector(javaBin, "-version")))(_ => ()))
    assert(said.contains("echo is already running"), said)
    press(panel.pane, "Stop selected")
    waitFor("it stopped")(said.lastOption.exists(s => s.startsWith("echo · ") && !s.endsWith("Running")))
    on {
      val typed = find(panel.pane) { case field: TextField => field }.head
      typed.setText("anyone?")
      typed.fireEvent(javafx.event.ActionEvent())
    }
    assert(said.contains("Nothing is running here to answer"), said)
    press(panel.pane, "Stop all")
  }

  test("a service is added, checked, saved and started") {
    on(panel.edit())
    on(fields(0).setText("Current file"))
    on(fields(1).setText(folder.toString))
    on(fields(2).setText(s"\"$javaBin\" -version"))
    click("Save")
    assert(problem.contains("Choose a different name"), problem)
    on(fields(0).setText("api"))
    on(fields(1).setText("relative/folder"))
    click("Save")
    assert(problem.contains("Choose a working directory"), problem)
    on(fields(1).setText(folder.toString))
    click("+  Add service")
    click("Save")
    assert(problem.contains("Step 2"), problem)
    click("Remove")
    assert(problem.nonEmpty)
    on(fields.size) match
      case 0 => click("+  Add service")
      case _ => ()
    on {
      fields(0).setText("api")
      fields(1).setText(folder.toString)
      fields(2).setText(s"\"$javaBin\" -version")
    }
    click("Save")
    assert(on(Window.getWindows.asScala.collect { case s: Stage if s.isShowing && keeps(s) => s }.isEmpty), problem)
    assert(targets.contains("api"), targets)
    assertEquals(ServiceStore.read(prefs.node("launchServices")).map(_.name).toList, List("api"))
    said = Vector.empty
    on(panel.target.setValue("api"))
    on(panel.run(fail("the service was chosen, not the file")))
    waitFor("the service ran")(said.exists(_ == "api · Exit 0"))
    assertEquals(remembered.map(_.toString), Vector(folder.toString))
  }

  test("two services cannot share a name, and Cancel keeps what was saved") {
    on(panel.edit())
    click("+  Add service")
    on {
      fields.takeRight(5).head
      val all = fields
      val per = all.size / 2
      all(per).setText(all(0).getText)
      all(per + 1).setText(all(1).getText)
      all(per + 2).setText(all(2).getText)
    }
    click("Save")
    assert(problem.contains("unique"), problem)
    click("↑")
    click("↓")
    click("Cancel")
    assertEquals(ServiceStore.read(prefs.node("launchServices")).map(_.name).toList, List("api"))
  }

  test("the group starts the services that are in it") {
    said = Vector.empty
    on(panel.target.setValue("Startup group"))
    on(panel.run(fail("the group was chosen")))
    waitFor("the group ran")(said.exists(_ == "api · Exit 0"))
    press(panel.pane, "▶  Start group")
    waitFor("it ran again")(said.count(_ == "api · Exit 0") == 2)
    choose("api")
    press(panel.pane, "Start selected")
    waitFor("and once more")(said.count(_ == "api · Exit 0") == 3)
    var ran = false
    on(panel.target.setValue("Current file"))
    on(panel.run { ran = true })
    assert(ran)
    assert(names.contains("api"), names)
  }
