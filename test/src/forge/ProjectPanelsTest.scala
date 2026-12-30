package forge

import javafx.scene.control.{Button, CheckBox, ComboBox, MenuButton}
import javafx.scene.layout.Pane
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The panels of Node.js and .NET projects. The program around them only writes down what it was asked to do, so no
  * command runs and nothing is installed. "Updates" is left out: it asks the internet.
  */
class ProjectPanelsTest extends UiSuite:
  private var calls = Vector.empty[String]
  private var commands = Vector.empty[Vector[String]]
  private var succeed = true

  private def note(text: String) = calls :+= text

  private val node = new NodePanel.Ide:
    def shown(project: NodeProject): String = project.name
    def shownFolder(project: NodeProject): String = ""
    def suffix(project: NodeProject): String = ""
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
      commands :+= command
      done(succeed)
    def browse(url: String): Unit = note("browse " + url)
    def status(text: String): Unit = note("status " + text)
    def reload(): Unit = note("reload")
    def packagesChanged(): Unit = note("packages changed")
    def filesChanged(open: Option[String]): Unit = note("files changed")
    def settle(work: () => Unit): Unit = work()
    def create(path: String, text: String): Unit = note("create " + path)
    def help(project: NodeProject): (String, Boolean, Boolean) = ("Hints", false, false)
    def setHelp(on: Boolean): Unit = note("help " + on)
    def check(project: NodeProject): Unit = note("check")
    def debug(project: NodeProject, arguments: Vector[String]): Unit = note("debug")
    def test(project: NodeProject): Unit = note("test")
    def newProject(): Unit = note("new project")

  private var server = Option.empty[(String, Boolean)]
  private val dotnet = new DotnetPanel.Ide:
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit =
      commands :+= command
      done(succeed)
    def start(project: DotnetProject): Unit = note("start " + project.name)
    def build(project: Option[DotnetProject]): Unit = note("build " + project.fold("all")(_.name))
    def test(project: Option[DotnetProject]): Unit = note("test " + project.fold("all")(_.name))
    def browse(url: String): Unit = note("browse " + url)
    def status(text: String): Unit = note("status " + text)
    def reload(): Unit = note("reload")
    def changed(): Unit = note("changed")
    def help: Option[(String, Boolean)] = server
    def setHelp(on: Boolean): Unit = note("help " + on)
    def newProject(): Unit = note("new project")

  private def write(root: Path, name: String, text: String): Unit =
    val file = root.resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, text)

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    calls = Vector.empty
    commands = Vector.empty
    succeed = true

  private def buttons(pane: Pane): Vector[String] = on(nodes(pane).collect { case button: Button =>
    Option(button.getText).filter(_.nonEmpty).getOrElse(button.getAccessibleText)
  })
  private def pressAll(pane: Pane, skip: Set[String] = Set("Updates")): Unit =
    for title <- buttons(pane).filterNot(skip) do press(pane, title)
  // To be called on the thread of the window.
  private def menuItems(pane: Pane) =
    nodes(pane).collect { case menu: MenuButton => menu }.flatMap(_.getItems.asScala.toVector)

  test("a folder without a project offers to make one") {
    val panel = shown { val made = NodePanel(ui, node); made.show(Vector.empty); made.pane }
    press(panel, "New project…")
    press(panel, "Read package.json again")
    val other = shown { val made = DotnetPanel(ui, dotnet); made.show(None); made.pane }
    press(other, "New project…")
    press(other, "Read the projects again")
    assertEquals(calls, Vector("new project", "reload", "new project", "reload"))
    assertEquals(commands, Vector.empty[Vector[String]])
  }

  test("a Node.js project runs its scripts, and every other button does what it says") {
    val root = Files.createTempDirectory("aivrelon-node").toRealPath()
    write(
      root,
      "package.json",
      """{"name":"site","scripts":{"start":"node server.js","build":"tsc"},"dependencies":{"react":"19.0.0"},"devDependencies":{"typescript":"6.0.0"}}"""
    )
    val panel = shown { val made = NodePanel(ui, node); made.show(NodeProject.find(root)); made.pane }
    press(panel, "Run start")
    press(panel, "Run build")
    assertEquals(
      commands.map(_.takeRight(2)),
      Vector(Vector("run", "start"), Vector("run", "build")).map(_.takeRight(2))
    )
    pressAll(panel)
    assert(Vector("test", "debug").forall(calls.contains), calls)
    on(nodes(panel).collect { case box: CheckBox => box }.foreach(_.fire()))
    assert(calls.contains("help true"), calls)
  }

  test("packages are installed, added and removed only after a yes") {
    val root = Files.createTempDirectory("aivrelon-node-packages").toRealPath()
    write(root, "package.json", """{"name":"site","dependencies":{"react":"19.0.0"}}""")
    val panel = shown { val made = NodePanel(ui, node); made.show(NodeProject.find(root)); made.pane }
    press(panel, "Add…")
    Thread.sleep(600)
    on(menuItems(panel).find(_.getText == "Remove...").get.fire())
    assertEquals(commands, Vector.empty[Vector[String]], "Cancel must not run anything")
    replies.add(Reply(Vector("zod")))
    press(panel, "Add…")
    waitFor("the package is added")(commands.nonEmpty)
    assert(commands.last.contains("zod"), commands)
    assert(calls.contains("packages changed"), calls)
    replies.add(Reply())
    on(menuItems(panel).find(_.getText == "Remove...").get.fire())
    assert(commands.last.contains("react"), commands)
    on(menuItems(panel).find(_.getText == "About the package").get.fire())
    assert(calls.contains("browse https://www.npmjs.com/package/react"), calls)
  }

  test("a component is made only from a proper name") {
    val root = Files.createTempDirectory("aivrelon-react").toRealPath()
    write(root, "package.json", """{"name":"site","dependencies":{"react":"19.0.0"}}""")
    val panel = shown { val made = NodePanel(ui, node); made.show(NodeProject.find(root)); made.pane }
    replies.add(Reply(Vector("userCard")))
    press(panel, "New component…")
    assert(calls.exists(_.startsWith("status A component starts with a capital letter")), calls)
    replies.add(Reply(Vector("UserCard")))
    press(panel, "New component…")
    assert(calls.contains("create components/UserCard.jsx"), calls)
  }

  test("several Node.js projects can be chosen between") {
    val root = Files.createTempDirectory("aivrelon-two").toRealPath()
    write(root, "web/package.json", """{"name":"web","scripts":{"a":"node a"}}""")
    write(root, "api/package.json", """{"name":"api","scripts":{"b":"node b"}}""")
    val found = NodeProject.find(root)
    assertEquals(found.size, 2)
    val panel = shown { val made = NodePanel(ui, node); made.show(found); made.pane }
    on {
      val choice = nodes(panel).collectFirst { case box: ComboBox[?] => box }.get
      choice.getSelectionModel.select(1)
    }
    assert(buttons(panel).contains("Run " + found(1).scripts.head._1), buttons(panel))
  }

  test("a .NET solution builds, runs, tests and keeps its packages") {
    val root = Files.createTempDirectory("aivrelon-dotnet").toRealPath()
    write(
      root,
      "Web/Web.csproj",
      """<Project Sdk="Microsoft.NET.Sdk.Web"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup><ItemGroup><PackageReference Include="Dapper" Version="2.1.0" /></ItemGroup></Project>"""
    )
    write(root, "Web/Program.cs", "var app = 1;\n")
    write(
      root,
      "Web.Tests/Web.Tests.csproj",
      """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net10.0</TargetFramework><IsTestProject>true</IsTestProject></PropertyGroup><ItemGroup><PackageReference Include="xunit" Version="2.9.0" /></ItemGroup></Project>"""
    )
    val found = Dotnet.find(root).getOrElse(fail("the projects are not found"))
    assertEquals(found.projects.size, 2)
    val made = on(DotnetPanel(ui, dotnet))
    val panel = shown { made.show(Some(found)); made.pane }
    assertEquals(on(made.current.map(_.name)), Some("Web"))
    pressAll(panel)
    assert(Vector("build all", "test all", "start Web", "build Web").forall(calls.contains), calls)
    assert(Vector("restore", "clean", "watch", "publish").forall(word => commands.exists(_.contains(word))), commands)
    commands = Vector.empty
    press(panel, "Add…")
    Thread.sleep(600)
    on(menuItems(panel).find(_.getText == "Remove...").get.fire())
    assertEquals(commands, Vector.empty[Vector[String]], "Cancel must not run anything")
    replies.add(Reply(Vector("Serilog")))
    press(panel, "Add…")
    waitFor("the package is added")(commands.nonEmpty)
    assert(commands.last.contains("Serilog"), commands)
    replies.add(Reply())
    on(menuItems(panel).find(_.getText == "Remove...").get.fire())
    assert(commands.last.contains("Dapper"), commands)
    on(menuItems(panel).find(_.getText == "About the package").get.fire())
    on(menuItems(panel).find(_.getText == "Web.Tests").get.fire())
    assert(commands.last.contains("reference"), commands)
    server = Some("the server" -> false)
    on(made.show(Some(found)))
    on(nodes(panel).collect { case box: CheckBox => box }.foreach(_.fire()))
    assert(calls.contains("help true"), calls)
  }
