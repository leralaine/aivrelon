package forge

import java.nio.file.Path

/** The launcher as a component of the window: Run, the menu and the JVM tab call it; it finds the programs of the
  * project, remembers the one chosen, and says why nothing runs. The window it is given here starts no program.
  */
class AppLauncherTest extends AppSuite:
  private def main(name: String) =
    s"package shop;\n\npublic class $name {\n    public static void main(String[] args) {\n        System.out.println(\"$name\");\n    }\n}\n"
  override protected def files = Map(
    "src/shop/First.java" -> main("First"),
    "src/shop/Second.java" -> main("Second"),
    "src/shop/Other.java" -> "package shop;\n\npublic class Other {\n    int one() { return 1; }\n}\n"
  )

  private class Window(val project: Option[Project], val file: SourceFile, val files: Vector[SourceFile])
      extends Launcher.Window:
    var said = Vector.empty[String]
    var requests = 0
    var cleared = 0
    var disabled = Set.empty[Language]
    def enabled(language: Language): Boolean = !disabled(language)
    def texts: SourceFile => String = _.code
    def nodes: Vector[NodeProject] = Vector.empty
    def dotnet: Option[Dotnet] = None
    def dotnetChosen: Option[DotnetProject] = None
    def startDotnet(project: DotnetProject): Unit = ()
    def saveOpened(): Boolean = false
    def whenSaved(work: => Unit): Unit = ()
    def whenClear(go: () => Unit): Unit =
      cleared += 1
      go()
    def sendRequest(): Unit = requests += 1
    def browser: Option[String] = Some("chrome")
    def debugPage(page: BrowserPage, root: Path): Unit = ()
    def folder: String = ""
    def analyzeJvm(): Unit = ()
    def console(title: String): Unit = ()
    def status(text: String): Unit = said :+= text

  private def source(name: String) = ide.project.get.at(folder.resolve(name)).fold(reason => fail(reason), identity)
  private def launcher(window: Window, preferences: MemoryPreferences = MemoryPreferences()) =
    on(Launcher(window, ide.runs, ide.ui, preferences))

  test("the window's launcher finds the programs of the project beside the window") {
    @volatile var found = Vector.empty[String]
    on(ide.launcher.programs(all => found = all.map(_.name)))
    waitFor("the programs are found")(found.nonEmpty)
    assertEquals(found.sorted, Vector("src/shop/First.java", "src/shop/Second.java"))
  }

  test("of several programs the one remembered for the project starts, and one alone starts without a question") {
    val preferences = MemoryPreferences()
    val (first, second) = (on(source("src/shop/First.java")), on(source("src/shop/Second.java")))
    val launched = launcher(Window(ide.project, first, Vector(first, second)), preferences)
    var started = Vector.empty[String]
    on(launched.choose(Vector(second), ask = false, file => started :+= file.name))
    Settings.main(ide.project.get.root)(preferences) = "src/shop/Second.java"
    on(launched.choose(Vector(first, second), ask = false, file => started :+= file.name))
    assertEquals(started, Vector("src/shop/Second.java", "src/shop/Second.java"))
  }

  test("a file that is no program, in a project with none, says so after the analyzer had its say") {
    val other = on(source("src/shop/Other.java"))
    val window = Window(ide.project, other, Vector(other))
    val launched = launcher(window)
    on(launched.current())
    waitFor("the reason is shown")(window.said.nonEmpty)
    assertEquals(on(window.said), Vector("No main entry point in this project"))
    assertEquals(on(window.cleared), 1)
  }

  test("a request file is sent, not run, and without a project or with the module off nothing starts") {
    val request = SourceFile("api.http", Language.Java, "GET http://localhost\n")
    val sent = Window(ide.project, request, Vector(request))
    val sending = launcher(sent)
    on(sending.current())
    assertEquals((on(sent.requests), on(sent.cleared)), (1, 0))

    val demo = SourceFile("Main.java", Language.Java, "")
    val alone = Window(None, demo, Vector(demo))
    val idle = launcher(alone)
    on(idle.withMain(ask = true))
    on(idle.inBrowser())
    on(idle.worksheet())
    alone.disabled = Set(Language.Java)
    on(idle.run(demo))
    assertEquals(
      on(alone.said),
      Vector(
        "Open a project folder first",
        "Open a folder first",
        "Open a Scala file of a project, then run the worksheet",
        "Language module disabled: Java"
      )
    )
  }
