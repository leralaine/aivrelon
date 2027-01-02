package forge

import javafx.scene.control.Label
import scala.jdk.CollectionConverters.*

/** The switch IDE / AI in the whole program (aivrelon-174): the button and the menu with its keys switch, and switching
  * keeps the open files, the cursor and the chosen task.
  */
class AppAiModeTest extends AppSuite:
  override protected def files = Map("a.txt" -> "one\ntwo\nthree\n", "b.txt" -> "b\n")

  private def aiItem = ide.menus.flatMap(_._2).flatMap {
    case item: MenuEntry.Item    => Vector(item)
    case MenuEntry.Sub(_, inner) => inner.collect { case item: MenuEntry.Item => item }
    case _                       => Vector.empty
  }.find(_.title == "AI Mode").get

  test("the button and the menu switch; open files, the cursor and the chosen task stay") {
    open("b.txt")
    open("a.txt")
    on(ide.codeArea.moveTo(1, 2))
    val caret = on(ide.codeArea.getCaretPosition)
    val left = on(ide.root.getLeft)
    assert(on(ide.ideModeButton.isSelected))

    on(ide.aiModeButton.fire())
    waitFor("AI mode")(ide.aiMode && ide.root.getCenter.getAccessibleText == "AI screen")
    assert(on(ide.root.getLeft) == null, "the AI screen takes the work area")
    assert(on(ide.aiModeButton.isSelected && !ide.ideModeButton.isSelected))
    val screen = on(ide.aiScreen.get)
    assertEquals(screen.root, folder)
    on(screen.startTask("Add search to the settings"))
    waitFor("the task is kept")(Pipeline.Store(folder).runs.nonEmpty)
    // The project is not a Git repository: explore fails and says so on the screen.
    waitFor("explore failed")(ide.root.getCenter.lookupAll(".label").asScala.exists {
      case label: Label => label.getText != null && label.getText.startsWith("Explore failed") && label.isVisible
      case _            => false
    })
    val task = on(screen.chosen)
    assert(task.nonEmpty)

    // View → AI Mode, the entry behind Shortcut+Shift+A, switches back.
    assertEquals(aiItem.keys, "Shortcut+Shift+A")
    on(aiItem.action())
    waitFor("IDE mode")(!ide.aiMode && ide.root.getCenter == ide.workspace)
    assert(on(ide.root.getLeft) eq left)
    assertEquals(on(ide.currentFile.name), "a.txt")
    assertEquals(on(ide.codeArea.getCaretPosition), caret)
    assertEquals(on(ide.openedFiles.map(_.name).toVector), Vector("b.txt", "a.txt"))

    on(ide.toggleAiMode())
    waitFor("AI mode again")(ide.aiMode)
    assert(on(ide.aiScreen.get) eq screen, "the same screen, with what was chosen in it")
    assertEquals(on(screen.chosen), task)
    on(ide.toggleAiMode())
    waitFor("IDE mode again")(!ide.aiMode)
  }

  test("a jump into a file of the open project goes to IDE mode at its line") {
    on(ide.toggleAiMode())
    waitFor("AI mode")(ide.aiMode)
    on(ide.jump(folder, folder.resolve("a.txt"), Some(3)))
    waitFor("IDE mode at the line")(!ide.aiMode && ide.currentFile.name == "a.txt" &&
      ide.codeArea.getCurrentParagraph == 2)
  }
