package forge

import java.nio.file.Path
import javafx.scene.Node
import javafx.scene.control.{ToggleButton, ToggleGroup, Tooltip}
import javafx.scene.layout.HBox
import scala.util.Success

/** The switch IDE / AI: one window, one project, two ways to work. AI mode puts the AI screen (`AiScreen`) where the
  * left panel and the editor with the assistant are; they are set aside, not closed, so switching back finds the open
  * files and the cursor as they were, and the AI screen keeps its task and what was chosen in it.
  */
private[forge] trait IdeAiMode:
  app: ForgeIde =>

  private[forge] var aiMode = false
  private[forge] var aiScreen = Option.empty[AiScreen.Screen]
  private var asideLeft = Option.empty[Node]

  /** A file of a working copy to show at a line once that copy is the open project (Open in IDE). */
  private var pendingJump = Option.empty[(Path, Option[Int])]

  private val modeGroup = ToggleGroup()
  private[forge] val ideModeButton = modeToggle("IDE", "The editor, the project and the assistant", ai = false)
  private[forge] val aiModeButton = modeToggle("AI", "Work on a task with the AI only", ai = true)
  private def modeToggle(text: String, about: String, ai: Boolean): ToggleButton =
    val toggle = ToggleButton(text)
    toggle.setToggleGroup(modeGroup)
    toggle.setFocusTraversable(false)
    val keys = if PlatformTools.mac then "⌘⇧A" else "Ctrl+Shift+A"
    toggle.setTooltip(Tooltip(s"$about · $keys switches"))
    toggle.setAccessibleText(text + " mode")
    toggle.setOnAction(_ => showAiMode(ai))
    toggle

  /** IDE | AI in the top bar. */
  private[forge] def modeSwitch: HBox =
    val box = HBox(0, ideModeButton, aiModeButton)
    box.getStyleClass.add("mode-switch")
    markMode()
    box

  private def markMode(): Unit =
    ideModeButton.setSelected(!aiMode)
    aiModeButton.setSelected(aiMode)

  private[forge] def toggleAiMode(): Unit = showAiMode(!aiMode)

  private[forge] def showAiMode(on: Boolean): Unit =
    if !on then
      if aiMode then
        asideLeft.foreach(root.setLeft)
        asideLeft = None
        root.setCenter(workspace)
        aiMode = false
        setStatus("IDE mode")
        codeArea.requestFocus()
      markMode()
    else
      project match
        case None =>
          setStatus("Open a project folder first")
          markMode()
        case Some(open) =>
          // The tasks of a working copy are kept in its main checkout: asking Git runs beside the window.
          InBackground(AiScreen.home(open.root)) { found =>
            val home = found match
              case Success(place) => place
              case _              => open.root
            if project.exists(_.root == open.root) then enterAi(home)
            else markMode()
          }

  private def enterAi(home: Path): Unit =
    val screen = aiScreen.filter(_.root == home) match
      case Some(kept) =>
        // Kept from before: what changed while IDE mode was in front is read again.
        kept.refresh()
        kept
      case None =>
        aiScreen.foreach(_.close())
        val made = AiScreen.Screen(home, aiHands(home), Pipeline.Levels.of(preferences, home))
        aiScreen = Some(made)
        made
    if !aiMode then asideLeft = Option(root.getLeft)
    root.setLeft(null)
    root.setCenter(screen.node)
    aiMode = true
    markMode()
    setStatus("AI mode")

  private def aiHands(home: Path): AiScreen.Hands = new AiScreen.Hands:
    private val pipeline =
      PipelineWindow.hands(home, () => Option.when(state.aiEnabled.get())(providerAction(state.provider.get())).flatten)
    def work(stopped: () => Boolean): Pipeline.Work = pipeline.work(stopped)
    def confirm(question: PipelineWindow.Question): Boolean =
      ui.confirm(question.headline, question.words, question.action, danger = question.danger)
    def openInIde(copy: Path, file: String, line: Option[Int]): Unit = jump(copy, copy.resolve(file).normalize, line)
    def openCopy(copy: Path): Unit =
      showAiMode(false)
      openProject(copy)

  /** IDE mode at a file of a task's working copy: at once when that copy is the open project, else after it opens. */
  private[forge] def jump(copy: Path, file: Path, line: Option[Int]): Unit =
    showAiMode(false)
    if project.exists(open => file.startsWith(open.root)) then openAtLine(file, line)
    else
      pendingJump = Some(file -> line)
      openProject(copy)

  /** The waiting jump into `dir` as arguments of a new window, which opens `dir`: this window no longer waits for it.
    */
  private[forge] def jumpElsewhere(dir: Path): Seq[String] =
    val waiting = pendingJump.filter((file, _) => file.startsWith(dir))
    pendingJump = None
    waiting.toSeq.flatMap((file, line) => NewWindow.at(file, line))

  /** A window started with `--open` on a file of `dir` goes there once `dir` is open. */
  private[forge] def jumpOnOpening(dir: Path, args: Seq[String]): Unit =
    pendingJump = NewWindow.at(args).map((file, line) => file.toAbsolutePath.normalize -> line)
      .filter((file, _) => file.startsWith(dir.toAbsolutePath.normalize))

  private def openAtLine(file: Path, line: Option[Int]): Unit =
    project.flatMap(_.at(file).toOption) match
      case None        => setStatus("Not a file of the project: " + file)
      case Some(found) =>
        openFile(found)
        if currentFile == found then
          line.foreach { number =>
            val row = (number - 1).max(0).min(codeArea.getParagraphs.size() - 1)
            imports.reveal(row)
            codeArea.moveTo(row, 0)
            codeArea.showParagraphAtCenter(row)
          }
          codeArea.requestFocus()

  /** After a project opened: a waiting Open in IDE goes to its line, and AI mode shows the tasks of the new project. */
  private[forge] def afterProjectOpened(opened: Path): Unit =
    // A jump waits for one opening only: after another project, or none, it is dropped.
    val waiting = pendingJump
    pendingJump = None
    waiting.filter((file, _) => file.startsWith(opened)).foreach((file, line) => openAtLine(file, line))
    if aiMode then showAiMode(true)

  private[forge] def closeAiMode(): Unit =
    aiScreen.foreach(_.close())
    aiScreen = None
