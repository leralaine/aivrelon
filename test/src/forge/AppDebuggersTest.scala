package forge

import javafx.scene.control.{Button, Label}
import java.nio.file.Path

/** Debuggers as a component of the window: the Debug tab shows its area, the demo's debugger runs without a project,
  * and with one the breakpoints go to the editor. The window it is given here stands in for the real one and starts no
  * program.
  */
class AppDebuggersTest extends AppSuite:
  override protected def files = Map(
    "src/shop/Main.java" ->
      "package shop;\n\npublic class Main {\n    public static void main(String[] args) {\n        System.out.println(\"hi\");\n    }\n}\n"
  )

  private class Window(val project: Option[Project], val file: SourceFile) extends Debuggers.Window:
    var caret = 0
    var said = Vector.empty[String]
    var logged = Vector.empty[String]
    var toggled = Vector.empty[Int]
    var asked = 0
    def text: String = file.code
    def files: Vector[SourceFile] = Vector(file)
    def nodes: Vector[NodeProject] = Vector.empty
    def breakpoints: collection.Map[String, Set[Int]] = Map.empty
    def conditions: collection.Map[String, Map[Int, String]] = Map.empty
    def toggle(line: Int): Unit = toggled :+= line
    def stand(line: Option[Int]): Unit = ()
    def openAt(path: Path, line: Option[Int]): Boolean = false
    def programs(done: Vector[SourceFile] => Unit): Unit = done(Vector.empty)
    def choose(found: Vector[SourceFile], start: SourceFile => Unit, word: String): Unit = ()
    def whenSaved(work: => Unit): Unit = ()
    def console(): Unit = ()
    def status(text: String): Unit = said :+= text
    def log(level: String, text: String): Unit = logged :+= level + " " + text
    def agent(): Unit = asked += 1

  private def demo = SourceFile("main.swift", Language.Swift, "")

  private def shown(debuggers: Debuggers): Vector[Boolean] =
    on(debuggers.area.getChildren.toArray.toVector.map(_.asInstanceOf[javafx.scene.Node].isVisible))

  private def button(debuggers: Debuggers, text: String): Button =
    on(nodes(debuggers.area)).collectFirst { case found: Button if found.getText == text => found }.get

  test("the Debug tab shows the component, and with a project its debugger stands in front of the demo's") {
    val tab = on(ide.consoleTabs.find(_.getText == "Debug")).get
    assert(on(tab.getContent) eq on(ide.debuggers.area))
    assertEquals(shown(ide.debuggers), Vector(false, true))
    open("src/shop/Main.java")
    assert(on(ide.debuggers.debuggable(ide.currentFile)))
    val alone = on(Debuggers(Window(None, demo)))
    assertEquals(shown(alone), Vector(true, false), "without a project the demo's view is shown")
    assert(!on(alone.debuggable(ide.currentFile)), "without a project nothing is debugged")
  }

  test("without a project the demo's debugger stops at a breakpoint, steps and stops, and its buttons follow") {
    val window = Window(None, demo)
    val debuggers = on(Debuggers(window))
    on(window.caret = 8)
    on(debuggers.toggleBreakpoint())
    assertEquals(on(debuggers.session.snapshot.breakpoints), Set(9))
    on(debuggers.start())
    assertEquals(on(window.said.last), "Debug session running")
    waitFor("the demo stops at line 9")(debuggers.session.snapshot.state == DebugState.Paused)
    assertEquals(on(debuggers.session.snapshot.line), 9)
    val (pause, step, stop) = (button(debuggers, "Resume"), button(debuggers, "Step"), button(debuggers, "Stop"))
    assert(!on(step.isDisable))
    on(step.fire())
    assertEquals(on(debuggers.session.snapshot.line), 10)
    on(stop.fire())
    assertEquals(on(debuggers.session.snapshot.state), DebugState.Stopped)
    assert(on(pause.isDisable) && on(pause.getText) == "Pause")
    val state =
      on(nodes(debuggers.area)).collectFirst { case label: Label if label.getText.startsWith("STOPPED") => label }
    assert(state.nonEmpty, "the state is shown")
    assert(on(window.logged.last).startsWith("DEBUG Stopped"))
    val agent = button(debuggers, "AI Debug Agent")
    on(agent.fire())
    assertEquals(on(window.asked), 1)
    on(debuggers.close())
  }

  test("what the AI Debug Agent chose lands on the demo's debugger and says what happened") {
    val debuggers = on(Debuggers(Window(None, demo)))
    assertEquals(on(debuggers(DebugAgentAction.SetBreakpoint(7))), "AI set a demo breakpoint at line 7")
    assertEquals(on(debuggers.session.snapshot.breakpoints), Set(7))
    assert(on(debuggers.snapshot).startsWith("state=Idle; line=1;"))
    assert(on(debuggers.snapshot).contains("breakpoints=Set(7)"))
    assertEquals(on(debuggers(DebugAgentAction.RemoveBreakpoint(7))), "AI removed the demo breakpoint at line 7")
    assertEquals(on(debuggers(DebugAgentAction.Inspect)), "Inspection completed; debugger state unchanged")
    assertEquals(on(debuggers.session.snapshot.breakpoints), Set.empty[Int])
  }

  test("with a project a breakpoint goes to the editor, and a file without a debugger is refused by name") {
    val window = Window(ide.project, SourceFile("tool.go", Language.Go, "package main\n"))
    val debuggers = on(Debuggers(window))
    on(window.caret = 4)
    on(debuggers.toggleBreakpoint())
    assertEquals(on(window.toggled), Vector(4))
    assertEquals(on(debuggers.session.snapshot.breakpoints), Set.empty[Int], "the demo's debugger is not touched")
    on(debuggers.start())
    assertEquals(on(window.said.last), "Debuggers works for " + IdeDebugging.debuggable)
    assert(!on(debuggers.debugger.active))
  }
