package forge
import java.nio.file.Path

/** Where the window holds its debugging (`Debuggers`), the component the Debug tab, the menu and the editor call. */
private[forge] trait IdeDebugging:
  app: ForgeIde =>

  private[forge] lazy val debuggers: Debuggers = Debuggers(new Debuggers.Window:
    def project: Option[Project] = app.project
    def file: SourceFile = currentFile
    def text: String = editorText
    def caret: Int = codeArea.getCurrentParagraph
    def files: Vector[SourceFile] = app.files
    def nodes: Vector[NodeProject] = app.nodes
    def breakpoints: collection.Map[String, Set[Int]] = imports.breakpoints
    def conditions: collection.Map[String, Map[Int, String]] = imports.conditions
    def toggle(line: Int): Unit = imports.toggleBreakpoint(line)
    def stand(line: Option[Int]): Unit = imports.stand(line)
    def openAt(path: Path, line: Option[Int]): Boolean = bridge.openAt(path, line)
    def programs(done: Vector[SourceFile] => Unit): Unit = launcher.programs(done)
    def choose(found: Vector[SourceFile], start: SourceFile => Unit, word: String): Unit =
      launcher.choose(found, ask = false, start, word)
    def whenSaved(work: => Unit): Unit = app.whenSaved(work)
    def console(): Unit = showConsole("Debug")
    def status(text: String): Unit = setStatus(text)
    def log(level: String, text: String): Unit = appendLog(level, text)
    def agent(): Unit = runAiDebugAgent())

  /** The debugger of the open project. */
  private[forge] def debugger: DebugPanel = debuggers.debugger

private[forge] object IdeDebugging:
  /** The languages a debugger holds, as a person reads them: "Java, Kotlin and Python". */
  def debuggable: String =
    val titles = LanguageSupport.all.filter(_.debugger).map(_.language).sortBy(_.ordinal).map(_.title)
    if titles.size < 2 then titles.mkString else titles.init.mkString(", ") + " and " + titles.last
