package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import javafx.scene.control.{Button, DialogPane, Label}
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*

/** The questions of Settings → Plugins, with a store and a catalog of their own. */
class PluginPageTest extends UiSuite:
  private lazy val work = Files.createTempDirectory("aivrelon-page-").toRealPath()
  private lazy val prefs = Preferences.userRoot().node("aivrelon-page-test-" + java.util.UUID.randomUUID())
  private lazy val store = PluginStore(work.resolve("installed"), prefs)
  @volatile private var released = Vector.empty[String]
  @volatile private var said = ""
  private lazy val page =
    PluginPage(
      ui,
      store,
      text => said = text,
      _ => (),
      _ => None,
      id => released :+= id,
      () => None
    )

  /** What each question said and which button Enter presses there. `during` happens while the next one is open. */
  @volatile private var questions = Vector.empty[(String, String)]
  @volatile private var during: () => Unit = () => ()
  private val watcher: javafx.collections.ListChangeListener[Window] = change =>
    while change.next() do
      change.getAddedSubList.asScala.toVector.foreach {
        case opened: Stage if opened.getScene != null =>
          opened.getScene.getRoot match
            case pane: DialogPane =>
              val words = nodes(pane.getContent).collect { case label: Label => label.getText }.mkString("\n")
              val enter = pane.getButtonTypes.asScala.map(pane.lookupButton).collectFirst {
                case button: Button if button.isDefaultButton => button.getText
              }.getOrElse("")
              questions :+= (words -> enter)
              val now = during
              during = () => ()
              now()
            case _ =>
        case _ =>
      }

  override def beforeAll(): Unit =
    super.beforeAll()
    on(Window.getWindows.addListener(watcher))

  override def afterAll(): Unit =
    on(Window.getWindows.removeListener(watcher))
    super.afterAll()
    PluginRepositories.deleteTree(work)
    prefs.removeNode()

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    questions = Vector.empty
    released = Vector.empty
    during = () => ()

  private def folder(id: String, version: String, main: String, more: String*): Path =
    val dir = Files.createDirectories(work.resolve(s"$id-$version-$main"))
    Files.writeString(
      dir.resolve("plugin.json"),
      s"""{"id":"$id","name":"$id","version":"$version","api":1,"runtime":["python3"],"main":"$main",
         |"commands":[{"id":"a","title":"A","run":["python3","task.py"]}]}""".stripMargin
    )
    (Vector("idle.py", "task.py") ++ more).foreach(name => Files.writeString(dir.resolve(name), version))
    dir

  /** Saves a catalog with this plugin only. An `old` one does not say what starts. */
  private def publish(dir: Path, old: Boolean): Unit =
    val manifest = PluginManifest.read(dir).fold(problems => fail(problems.mkString), identity)
    val bytes = Packages.write(dir, "plugin", manifest.id, manifest.version, ApiVersion(1, 0), Vector.empty)
    val name = s"${manifest.id}-${manifest.version}.aivpackage"
    val found = PluginPublish.Published(manifest, ApiVersion(1, 0), name, bytes)
    val catalog = com.google.gson.JsonParser.parseString(PluginPublish.catalog(Vector(found)))
    def strip(part: com.google.gson.JsonElement): Unit =
      if part.isJsonArray then part.getAsJsonArray.asScala.foreach(strip)
      else if part.isJsonObject then
        part.getAsJsonObject.remove("starts")
        part.getAsJsonObject.entrySet.asScala.foreach(field => strip(field.getValue))
    if old then strip(catalog)
    Files.createDirectories(store.root)
    Files.writeString(store.root.resolve("catalog.json"), catalog.toString)
    on {
      page.network = FakeNetwork(None, Map(found.url -> bytes))
      page.reload()
    }

  private def plugin(id: String) = store.list.find(_.folder == id).get
  private def version(id: String) = plugin(id).manifest.get.version

  /** An answer is meant for the next question, not for one that is still open. */
  private def closed(): Unit = waitFor("every question is closed")(
    !Window.getWindows.asScala.exists {
      case found: Stage => found.isShowing && found.getScene.getRoot.isInstanceOf[DialogPane]
      case _            => false
    }
  )
  private def update(id: String, to: String): Unit =
    val root = shown(page.build(() => stage))
    waitFor("the update is offered")(nodes(root).exists {
      case button: Button => button.getText == "Update to " + to
      case _              => false
    })
    press(root, "Update to " + to)

  test("a catalog that does not say what starts is asked about once more, with the exact commands") {
    store.install(store.prepare(folder("quiet", "1.0.0", "idle.py")))
    publish(folder("quiet", "1.1.0", "task.py"), old = true)
    // The first answer is about the catalog, the second one about what was really downloaded.
    replies.add(Reply())
    update("quiet", "1.1.0")
    waitFor("the second question was refused")(questions.size == 2 && said == "Plugin was not installed")
    assertEquals(version("quiet"), "1.0.0")
    assertEquals(released, Vector.empty)
    assert(questions(1)._1.contains("starts programs that the installed one does not"), questions)
    assert(questions(1)._1.contains("task.py (by itself"), questions)
    // What starts nothing new needs no second question.
    publish(folder("quiet", "1.2.0", "idle.py"), old = true)
    questions = Vector.empty
    replies.add(Reply())
    update("quiet", "1.2.0")
    waitFor("it is installed")(version("quiet") == "1.2.0")
    assertEquals(questions.size, 1)
  }

  test("Enter alone does not agree to a plugin of the catalog") {
    store.install(store.prepare(folder("enter", "1.0.0", "idle.py")))
    publish(folder("enter", "1.1.0", "idle.py"), old = false)
    update("enter", "1.1.0")
    waitFor("the question was there")(questions.nonEmpty)
    assertEquals(questions.map(_._2), Vector("Cancel"))
    closed()
  }

  test("an answer that came too late stops nothing and replaces nothing") {
    val first = folder("late", "1.0.0", "idle.py")
    store.install(store.prepare(first))
    def meanwhile(): Unit = store.install(store.prepare(folder("late", "3.0.0", "idle.py")))
    def told() =
      waitFor("the refusal is told")(questions.size == 2)
      closed()
    // The update of the catalog.
    publish(folder("late", "2.0.0", "idle.py"), old = false)
    during = () => meanwhile()
    replies.add(Reply())
    update("late", "2.0.0")
    told()
    assertEquals(version("late") -> released, "3.0.0" -> Vector.empty)
    // Replace.
    questions = Vector.empty
    during = () => meanwhile()
    replies.add(Reply())
    on(page.prepare(first))
    told()
    assertEquals(version("late") -> released, "3.0.0" -> Vector.empty)
    // Remove.
    Files.delete(store.root.resolve("catalog.json"))
    val shownNow = store.list.filter(_.folder != "late").map(_.folder)
    shownNow.foreach(id => store.remove(plugin(id)))
    on(page.reload())
    val root = shown(page.build(() => stage))
    waitFor("the card is there")(nodes(root).exists { case b: Button => b.getText == "Remove"; case _ => false })
    questions = Vector.empty
    during = () => meanwhile()
    replies.add(Reply())
    press(root, "Remove")
    told()
    assertEquals(version("late") -> released, "3.0.0" -> Vector.empty)
  }

  test("old files are named all, without a promise, and only those that were named are deleted") {
    store.install(store.prepare(folder("kept", "1.0.0", "idle.py")))
    val place = store.root.resolve("kept")
    val names = (1 to 7).map(number => s"note$number.py")
    names.foreach(name => Files.writeString(place.resolve(name), "mine"))
    store.install(store.prepare(folder("kept", "1.1.0", "idle.py")))
    assertEquals(PluginFiles.spared(place).size, 7)
    val late = place.resolve(PluginFiles.aside).resolve("late.py")
    during = () => { Files.writeString(late, "new"); () }
    replies.add(Reply())
    on(page.askClear(plugin("kept")))
    waitFor("the refusal is told")(questions.size == 2)
    closed()
    names.foreach(name => assert(questions.head._1.contains(name), questions.head))
    assert(questions.head._1.contains("may still read them"), questions.head)
    assertEquals(PluginFiles.spared(place).size, 8)
    replies.add(Reply())
    on(page.askClear(plugin("kept")))
    waitFor("they are deleted")(PluginFiles.spared(place).isEmpty)
  }

  test("a sign that the window draws like others is written as its number") {
    assertEquals(PluginScript.shown(Vector("open", "report…txt")), "open \"report\\u2026txt\"")
    assertEquals(PluginScript.shown(Vector("a\nb")), "\"a\\nb\"")
  }
