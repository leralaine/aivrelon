package forge

import java.nio.file.Path

/** The project's analysis as a component of the window: Analyze Code, a start that waits for the analyzer and the
  * compiler's check of a language. The window it is given here keeps the problems in its own lists and runs nothing.
  */
class AppProjectAnalysisTest extends AppSuite:
  private val leak =
    "package shop;\n\nimport java.io.*;\n\npublic class Leak {\n    String line;\n\n    void first(String path) throws Exception {\n        BufferedReader reader = new BufferedReader(new FileReader(path));\n        line = reader.readLine();\n    }\n}\n"
  private val good = "package shop;\n\npublic class Good {\n    public int one() {\n        return 1;\n    }\n}\n"
  override protected def files = Map("src/shop/Leak.java" -> leak, "src/shop/Good.java" -> good)

  private class Window(var opened: Option[Project], val files: Vector[SourceFile]) extends ProjectAnalysis.Window:
    /** How often the analysis asked which project is open: at the start and when the answer came. */
    var reads = 0
    def project: Option[Project] =
      reads += 1
      opened
    var said = Vector.empty[String]
    var consoles = Vector.empty[String]
    var shown = 0
    var analyzeBeforeRun = true
    var analyzerProblems = Vector.empty[Diagnostic]
    var projectProblems = Vector.empty[Diagnostic]
    var checked = Vector.empty[Path]
    def enabled(language: Language): Boolean = true

    /** Files that were never opened are read from the disk, as the window does. */
    def texts: SourceFile => String =
      val place = opened
      file => place.fold(file.code)(_.peek(file))
    def trusted(root: Path): Boolean = false
    def showProblems(): Unit = shown += 1
    def inspected(found: Vector[Diagnostic]): Vector[Diagnostic] = found
    def whenSaved(work: => Unit): Unit = work
    def checksInstalled(): Unit = ()
    def runChecks(commands: Vector[(String, Vector[String])], folder: Path)(
      read: (String, ToolRun.Result) => Vector[Diagnostic]
    ): Unit = checked :+= folder
    def console(title: String): Unit = consoles :+= title
    def status(text: String): Unit = said :+= text

  private def source(name: String) = ide.project.get.at(folder.resolve(name)).fold(reason => fail(reason), identity)
  private def analysis(window: Window) = on(ProjectAnalysis(window, ide.runs, ide.ui))

  test("Analyze Code lists what the analyzer found through the window and says how much") {
    val window = Window(ide.project, on(Vector(source("src/shop/Leak.java"), source("src/shop/Good.java"))))
    val analyzing = analysis(window)
    on(analyzing.now())
    waitFor("the analyzer has answered")(window.said.size >= 2)
    assertEquals(on(window.said.head), "Analyzing…")
    assert(on(window.analyzerProblems.exists(_.file.contains("src/shop/Leak.java"))), on(window.analyzerProblems))
    assertEquals(on(window.shown), 1)
    assertEquals(on(window.consoles), Vector("Problems"))
    val count = on(window.analyzerProblems.size)
    assertEquals(
      on(window.said.last),
      s"The analyzer found $count likely problem${if count == 1 then "" else "s"}"
    )
  }

  test("a start goes at once with the analyzer off or without a project, and after it when it found nothing") {
    val clean = Window(ide.project, on(Vector(source("src/shop/Good.java"))))
    val analyzing = analysis(clean)
    var started = 0
    clean.analyzeBeforeRun = false
    on(analyzing.whenClear(() => started += 1))
    assertEquals((on(started), on(clean.said)), (1, Vector.empty))

    val alone = Window(None, Vector.empty)
    val idle = analysis(alone)
    on(idle.whenClear(() => started += 1))
    assertEquals((on(started), on(alone.said)), (2, Vector.empty))

    clean.analyzeBeforeRun = true
    on(analyzing.whenClear(() => started += 1))
    waitFor("the start follows the analyzer")(started == 3)
    assertEquals(on(clean.said), Vector("Analyzing…"))
    assertEquals(on(clean.analyzerProblems), Vector.empty)
  }

  test("what the analyzer found for a project that is no longer open is dropped") {
    val window = Window(ide.project, on(Vector(source("src/shop/Leak.java"))))
    val analyzing = analysis(window)
    var done = 0
    on {
      analyzing.analyze(_ => done += 1)
      window.opened = None
    }
    waitFor("the answer has come")(window.reads == 2)
    assertEquals(
      (on(done), on(window.analyzerProblems), on(window.shown), on(window.said)),
      (0, Vector.empty, 0, Vector("Analyzing…"))
    )
  }

  test("the compiler's check of a language needs a project with its files") {
    val alone = Window(None, Vector.empty)
    val idle = analysis(alone)
    on(idle.check(Language.Scala))
    on(idle.now())
    val javaOnly = Window(ide.project, on(Vector(source("src/shop/Good.java"))))
    val checking = analysis(javaOnly)
    on(checking.check(Language.Scala))
    assertEquals(on(alone.said), Vector("Open a Scala project first", "Open a project folder first"))
    assertEquals(on(javaOnly.said), Vector("This project has no Scala files"))
    assertEquals((on(alone.checked), on(javaOnly.checked)), (Vector.empty, Vector.empty))
  }
