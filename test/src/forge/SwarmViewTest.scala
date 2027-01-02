package forge

import forge.Swarm.{Report, Role, State}
import javafx.scene.control.{Label, ListView, TableColumn, TableView, TextField}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The swarm view as the AI screen and Tools → Swarm place it. */
class SwarmViewTest extends UiSuite:
  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  private def project(): Path =
    assume(PlatformTools.program("git").nonEmpty)
    val root = Files.createTempDirectory("aivrelon-swarm-view").toRealPath()
    git(root, "init", "-b", "main")
    git(root, "config", "user.name", "Test")
    git(root, "config", "user.email", "test@example.invalid")
    git(root, "config", "commit.gpgsign", "false")
    Files.createDirectories(root.resolve("src"))
    Files.createDirectories(root.resolve("specs/feat"))
    Vector("a", "b").foreach(name => Files.writeString(root.resolve(s"src/$name.txt"), s"$name\n"))
    Files.writeString(root.resolve("specs/feat/requirements.md"), "# F\n\n## R-1 Two\n\n- AC-1.1 a\n- AC-1.2 b\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "start")
    root

  private val two =
    """{"subtasks": [
      |{"id": "a", "title": "Write a", "role": "implementer", "criteria": ["AC-1.1"], "files": ["src/a.txt"]},
      |{"id": "b", "title": "Write b", "role": "test writer", "criteria": ["AC-1.2"], "files": ["test/BTest.txt"]}]}""".stripMargin

  private val writer: Swarm.Worker = (brief, _) =>
    brief.subtask.files.foreach { file =>
      Files.createDirectories(brief.copy.resolve(file).getParent)
      Files.writeString(brief.copy.resolve(file), "done\n")
    }
    Right(Report("wrote it", tokens = 2500))

  private def engine(root: Path, coordinatorTokens: Long = 1000) = SwarmEngine(
    root,
    role => Option.when(role.writes)(writer),
    _ => Right(two -> coordinatorTokens),
    tasks = Files.createTempDirectory("aivrelon-swarm-view-tasks").toRealPath(),
    check = (_, _) => "2 of 2 passed" -> Some(true),
    passport = (_, feature) => Right(s"$feature: 2 of 2 verified" -> true)
  )

  // Helpers read the window on its own thread: wrapped in `on` by the caller, or read inside `waitFor`.
  private def tableOf(view: SwarmView) =
    nodes(view.node).collectFirst { case found: TableView[?] => found.asInstanceOf[TableView[Swarm.Part]] }.get
  private def cellsOf(view: SwarmView, name: String): Vector[String] =
    val shown = tableOf(view)
    val column = shown.getColumns.asScala.find(_.getText == name).get.asInstanceOf[TableColumn[Swarm.Part, String]]
    shown.getItems.asScala.toVector.indices.map(column.getCellData(_)).toVector
  private def textsOf(view: SwarmView) =
    nodes(view.node).collect { case label: Label if label.isVisible => label.getText }
  private def fieldOf(view: SwarmView, name: String) =
    nodes(view.node).collectFirst { case found: TextField if found.getAccessibleText == name => found }.get
  private def cells(view: SwarmView, name: String) = on(cellsOf(view, name))
  private def texts(view: SwarmView) = on(textsOf(view))

  // spec: aivrelon-183/AC-4.2
  // spec: aivrelon-183/AC-5.2
  test("the view shows each subtask's state, role, cost and criterion; Approve lists every part, Publish asks apart") {
    val root = project()
    var asked = Vector.empty[(String, String)]
    val swarm = engine(root)
    val view =
      on(SwarmView(swarm, SwarmView.Hooks(confirm = (headline, words, _, _) => { asked :+= headline -> words; true })))
    shown(view.node)
    on(view.show(None))
    assertEquals(
      on(nodes(view.node).collectFirst { case box: javafx.scene.control.ComboBox[?] => box.getValue }),
      Some("feat")
    )
    on(fieldOf(view, "Workers at once").setText("2"))
    press(view.node, "Plan")
    waitFor("the coordinator's plan is shown")(tableOf(view).getItems.size == 2)
    assertEquals(cells(view, "Role"), Vector("implementer", "test writer"))
    assertEquals(cells(view, "State"), Vector("Waiting", "Waiting"))
    assertEquals(cells(view, "Criteria"), Vector("AC-1.1", "AC-1.2"))
    assert(texts(view).exists(_.startsWith("Swarm for feat: 2 subtasks")), texts(view))
    assertEquals(view.shownBoard.map(_.supply.workers), Some(2))
    press(view.node, "Start")
    waitFor("the swarm is checked")(view.shownBoard.exists(_.check.nonEmpty) &&
      !view.shownBoard.exists(b => swarm.running(b.id)))
    waitFor("the parts are done")(cellsOf(view, "State") == Vector("Done", "Done"))
    assertEquals(cells(view, "Cost"), Vector("3k tokens, 0 s", "3k tokens, 0 s"))
    assert(texts(view).exists(_.startsWith("Supply: 2 workers at once (0 working), 6k of")), texts(view))
    waitFor("the integration line")(
      textsOf(view).exists(_.contains("checks: 2 of 2 passed; Passport: feat: 2 of 2 verified"))
    )
    press(view.node, "Approve...")
    waitFor("the approval is asked")(asked.nonEmpty)
    val (headline, words) = on(asked.last)
    assertEquals(headline, "Approve the whole swarm")
    assert(
      words.contains("a (implementer): Write a — Done") && words.contains("b (test writer): Write b — Done"),
      words
    )
    waitFor("approved")(textsOf(view).exists(_.endsWith("; approved")))
    assert(texts(view).contains("Approved. Publishing is its own step."), texts(view))
    press(view.node, "Publish...")
    assertEquals(on(asked.last._1), "Publish the integration branch")
    waitFor("no remote is told")(textsOf(view).contains("The project has no remote to push to"))
  }

  // spec: aivrelon-183/AC-4.1
  // spec: aivrelon-183/AC-1.2
  test("a spent supply shows the subtasks left; a plan without independent parts says one agent does it") {
    val root = project()
    val view = on(SwarmView(engine(root, coordinatorTokens = 5000)))
    shown(view.node)
    on(view.show(None))
    on(fieldOf(view, "Thousands of tokens").setText("5"))
    press(view.node, "Plan")
    waitFor("planned")(tableOf(view).getItems.size == 2)
    press(view.node, "Start")
    waitFor("nothing starts")(cellsOf(view, "State") == Vector("Not started", "Not started"))
    waitFor("the left are named")(textsOf(view).exists(_.startsWith(
      "No new workers: the supply of 5k tokens is spent (5k). Left: a (Write a), b (Write b)"
    )))

    val single = SwarmEngine(
      root,
      _ => Some(writer),
      _ =>
        Right("""{"subtasks": [{"id": "a", "role": "implementer", "criteria": ["AC-1.1", "AC-1.2"], "files": ["src/a.txt"]}]}""" ->
          0L),
      tasks = Files.createTempDirectory("aivrelon-swarm-view-tasks").toRealPath()
    )
    val alone = on(SwarmView(single))
    shown(alone.node)
    on(alone.show(None))
    press(alone.node, "Plan")
    waitFor("one agent")(
      textsOf(alone).exists(_.startsWith("One agent does feat: it has fewer than two independent parts"))
    )
    assertEquals(on(tableOf(alone).getItems.asScala.toVector.map(_.subtask.role)), Vector(Role.Implementer))
    assertEquals(on(tableOf(alone).getItems.asScala.toVector.map(_.state)), Vector(State.Pending))
    assert(on(nodes(alone.node).collectFirst {
      case list: ListView[?] if list.getAccessibleText == "Board of the swarm" => list
    }).nonEmpty)
  }
