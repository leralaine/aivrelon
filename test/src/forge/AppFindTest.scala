package forge

import javafx.scene.input.{KeyCode, KeyEvent}

/** The find bar above the editor, Go to Line and the search of files (aivrelon-137). */
class AppFindTest extends AppSuite:
  private val code =
    "package shop;\n\npublic class Shop {\n    int Price = 1;\n    int price = 2;\n    int prices = price + Price;\n}\n"
  override protected def files = Map("src/shop/Shop.java" -> code, "src/shop/Order.java" -> "class Order {}\n")

  private def key(code: KeyCode, shift: Boolean = false): Unit = on {
    javafx.event.Event.fireEvent(
      ide.findBar.query,
      KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false, false)
    )
  }
  private def menu(title: String): Unit =
    def find(entries: Vector[MenuEntry]): Option[() => Unit] = entries.collectFirst {
      case MenuEntry.Item(`title`, _, _, _, action)        => action
      case MenuEntry.Sub(_, inner) if find(inner).nonEmpty => find(inner).get
    }
    on(find(ide.usualMenus.flatMap(_._2)).getOrElse(fail("no menu command " + title))())

  test("the find bar counts, marks, moves and closes") {
    open("src/shop/Shop.java")
    on(ide.codeArea.moveTo(0))
    menu("Find…")
    assert(on(ide.findBar.showing))
    on(ide.findBar.query.setText("price"))
    assertEquals(on(ide.findBar.found.size), 5, "capital letters do not matter by default")
    assertEquals(on(ide.findBar.count.getText), "1 of 5")
    assertEquals(on(ide.findMarks.size), 5)
    key(KeyCode.ENTER)
    assertEquals(on(ide.findBar.count.getText), "2 of 5")
    key(KeyCode.ENTER, shift = true)
    assertEquals(on(ide.findBar.count.getText), "1 of 5")
    on(ide.findBar.matchCase.setSelected(true))
    assertEquals(on(ide.findBar.found.size), 3)
    on(ide.findBar.wholeWord.setSelected(true))
    assertEquals(on(ide.findBar.found.size), 2)
    on(ide.findBar.query.setText("nothing here"))
    assertEquals(on(ide.findBar.count.getText), "No results")
    key(KeyCode.ESCAPE)
    assert(!on(ide.findBar.showing))
    assertEquals(on(ide.findMarks), Vector.empty)
    on { ide.findBar.matchCase.setSelected(false); ide.findBar.wholeWord.setSelected(false) }
  }

  test("Find Next and Find Previous move on after the bar was closed") {
    open("src/shop/Shop.java")
    on(ide.codeArea.moveTo(0))
    menu("Find…")
    on(ide.findBar.query.setText("price"))
    key(KeyCode.ENTER)
    assertEquals(on(ide.findBar.count.getText), "2 of 5")
    key(KeyCode.ESCAPE)
    menu("Find Next")
    assertEquals(on(ide.findBar.count.getText), "3 of 5", "the place chosen before is passed over")
    key(KeyCode.ESCAPE)
    menu("Find Previous")
    assertEquals(on(ide.findBar.count.getText), "2 of 5", "backward goes back")
    key(KeyCode.ESCAPE)
    menu("Go to Line…")
    on(ide.findBar.query.setText("5"))
    key(KeyCode.ENTER)
    assertEquals(on(ide.searched), "price", "a line number is not a search")
    menu("Find Next")
    assertEquals(on(ide.findBar.query.getText), "price")
    assert(on(ide.findBar.count.getText).endsWith("of 5"), on(ide.findBar.count.getText))
    key(KeyCode.ESCAPE)
  }

  test("Replace finds and replaces the same places, and says how many") {
    open("src/shop/Shop.java")
    on(ide.codeArea.moveTo(0))
    menu("Replace…")
    on(ide.findBar.query.setText("price"))
    on(ide.findBar.replacement.setText("cost"))
    on(ide.findBar.replaceAll())
    assertEquals(on(ide.state.status.get), "Replaced 5 places")
    assert(!on(ide.codeArea.getText).toLowerCase.contains("price"), on(ide.codeArea.getText))
    on(ide.codeArea.getUndoManager.undo())
    assertEquals(on(ide.codeArea.getText), code)
    key(KeyCode.ESCAPE)
  }

  test("Go to Line goes there by its key, and says when the line is past the end") {
    open("src/shop/Shop.java")
    menu("Go to Line…")
    on(ide.findBar.query.setText("5"))
    key(KeyCode.ENTER)
    assertEquals(on(ide.codeArea.getCurrentParagraph), 4)
    assertEquals(on(ide.state.status.get), "Line 5")
    menu("Go to Line…")
    on(ide.findBar.query.setText("100"))
    key(KeyCode.ENTER)
    assertEquals(on(ide.state.status.get), "Line 100 does not exist, went to 8")
    assert(!on(ide.findBar.showing))
    // The key itself, pressed in the editor.
    on(ide.codeArea.requestFocus())
    on(javafx.event.Event.fireEvent(
      ide.codeArea,
      KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.L, false, !PlatformTools.mac, false, PlatformTools.mac)
    ))
    assert(on(ide.findBar.showing), "the key of Go to Line opens it from the editor")
    assert(on(ide.findBar.query.getPromptText).startsWith("Line number"))
    key(KeyCode.ESCAPE)
  }

  test("opening a file found by the search clears it, and a search without results says so") {
    on(ide.search.setText("Order"))
    on(ide.search.fireEvent(javafx.event.ActionEvent()))
    waitFor("the file is open")(ide.currentFile.name == "src/shop/Order.java")
    assertEquals(on(ide.search.getText), "")
    on(ide.refreshFileTree("zzzz"))
    val shown = on(ide.fileTree.getRoot.getChildren.get(0).getValue)
    assertEquals(shown, "Nothing found for \"zzzz\"")
    on(ide.refreshFileTree(""))
  }
