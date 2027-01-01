package forge

import java.nio.file.Files

/** The commands of the menus, as a person uses them on an open project. */
class AppEditingTest extends AppSuite:
  private val code =
    "package shop;\n\nimport java.util.List;\n\npublic class Shop {\n    int price = 20;\n\n    int total(int count) {\n        return price * count;\n    }\n}\n"
  override protected def files = Map(
    "src/shop/Shop.java" -> code,
    "notes.py" -> "def twice(n):\n    return n * 2\n\nprint(twice(2))\n",
    "README.md" -> "# Shop\n"
  )

  private def menu(title: String): Unit =
    def find(entries: Vector[MenuEntry]): Option[() => Unit] = entries.collectFirst {
      case MenuEntry.Item(`title`, _, _, _, action)        => action
      case MenuEntry.Sub(_, inner) if find(inner).nonEmpty => find(inner).get
    }
    on(find(ide.usualMenus.flatMap(_._2)).getOrElse(fail("no menu command " + title))())

  private def text = on(ide.codeArea.getText)
  private def put(line: Int): Unit = on { ide.codeArea.requestFocus(); ide.codeArea.moveTo(line, 0) }

  test("lines are duplicated, moved, commented and deleted") {
    open("src/shop/Shop.java")
    put(5)
    menu("Duplicate Line")
    assertEquals(text.linesIterator.count(_.contains("int price")), 2)
    menu("Undo")
    assertEquals(text, code)
    menu("Redo")
    menu("Delete Line")
    assertEquals(text.linesIterator.count(_.contains("int price")), 1)
    put(5)
    menu("Comment Lines")
    assert(text.contains("//"), text)
    menu("Comment Lines")
    assertEquals(text, code)
    put(5)
    menu("Move Line Down")
    assert(text.indexOf("int price") > text.indexOf("\n\n    int total") - 2, text)
    menu("Move Line Up")
    assertEquals(text, code)
  }

  test("a window that stays open beside the editor does not take Undo from it") {
    open("src/shop/Shop.java")
    val beside = on {
      val other = javafx.stage.Stage()
      other.setOpacity(0)
      other.setScene(javafx.scene.Scene(javafx.scene.layout.StackPane(), 100, 100))
      other.show()
      stage.requestFocus()
      other
    }
    try
      waitFor("the main window is in front again")(!beside.isFocused)
      put(5)
      menu("Duplicate Line")
      menu("Undo")
      assertEquals(text, code)
    finally on(beside.close())
  }

  test("saving writes what is in the editor to the disk") {
    open("notes.py")
    on(ide.codeArea.appendText("# saved\n"))
    menu("Save")
    waitFor("the file is written")(Files.readString(folder.resolve("notes.py")).endsWith("# saved\n"))
    on(ide.codeArea.appendText("# second\n"))
    menu("Save All")
    waitFor("the file is written again")(Files.readString(folder.resolve("notes.py")).endsWith("# second\n"))
  }

  test("imports are removed when nothing uses them") {
    open("src/shop/Shop.java")
    menu("Remove Unused Imports")
    waitFor("the import is gone")(!ide.codeArea.getText.contains("java.util.List"))
    menu("Organize Imports")
    menu("Add Missing Imports")
    menu("Expand Star Imports")
    menu("Fold or Open Imports")
    menu("Fold or Open Block")
    menu("Open All Blocks")
    menu("Reformat Code")
    assert(text.contains("class Shop"))
  }

  test("the text grows and shrinks, the theme darkens and the profiles change") {
    val size = on(ide.state.fontSize.get)
    menu("Larger Text")
    assert(on(ide.state.fontSize.get).toInt > size.toInt)
    menu("Smaller Text")
    menu("Normal Text Size")
    assertEquals(on(ide.state.fontSize.get), "13")
    menu("Lighter Theme")
    menu("Darker Theme")
    for theme <-
        Vector("System", "Prism", "Prism Light", "Graphite", "Light", "Ocean", "Rose", "Forest", "Contrast", "aivrelon")
    do
      menu(theme)
      assertEquals(on(ide.state.theme.get), theme)
    for mode <- PerformanceMode.values do
      menu(mode.title)
      assertEquals(on(ide.state.mode), mode)
    menu(PerformanceMode.Full.title)
  }

  test("panels open and close") {
    for title <- Vector("Project", "Source Control", "Database", "Docker", "Build Settings", "Project") do menu(title)
    menu("AI Assistant")
    menu("AI Assistant")
    menu("Console")
    menu("Console")
    for tab <- on(ide.consoleTabs.map(_.getText)) do menu(tab)
    menu("Editor Focus")
    menu("Editor Focus")
    menu("Split Editor")
    menu("Split Editor")
    menu("Line Hints")
    menu("Line Hints")
    menu("Annotate Lines")
    menu("Annotate Lines")
    menu("Toggle Bookmark")
    menu("Next File")
    menu("Previous File")
    menu("Next Problem")
    menu("Show Running Services")
  }

  test("commands on a name work or say why not") {
    open("src/shop/Shop.java")
    on(ide.codeArea.moveTo(ide.codeArea.getText.indexOf("price * count")))
    for title <- Vector(
        "Go to Definition",
        "Find Uses",
        "Who Calls This",
        "Class Hierarchy",
        "Go to Related File",
        "About This Name",
        "Complete Code",
        "Quick Fix",
        "Rename…",
        "Refactor This…",
        "Safe Delete Method",
        "Change Signature…",
        "Add Next Occurrence",
        "Add Cursor Above",
        "Add Cursor Below",
        "Toggle Breakpoint",
        "Toggle Breakpoint"
      )
    do menu(title)
    assert(text.contains("price"))
  }

  test("refactoring in a language without it says which languages have it") {
    open("notes.py")
    val before = text
    def status(title: String) =
      menu(title)
      on(ide.state.status.get)
    assertEquals(status("Safe Delete Method"), "Safe Delete works for Java methods")
    assertEquals(status("Change Signature…"), "Put the cursor in a method of Java")
    assertEquals(status("Reformat Code"), "Reformat Code works for Java and Kotlin")
    assertEquals(text, before)
  }

  test("the list of words closes when the cursor leaves the word") {
    open("src/shop/Shop.java")
    on(ide.codeArea.moveTo(ide.codeArea.getText.indexOf("price * count") + 2))
    menu("Complete Code")
    waitFor("the list")(ide.completionList.showing)
    on(ide.codeArea.moveTo(ide.codeArea.getLength))
    waitFor("the list closed")(!ide.completionList.showing)
  }

  test("every window of a question opens and closes without changing anything") {
    open("src/shop/Shop.java")
    val before = text
    for title <- Vector(
        "New File…",
        "New Project…",
        "Clone Repository…",
        "Local History…",
        "Settings…",
        "My Setup…",
        "Presets…",
        "Find…",
        "Find Next",
        "Find Previous",
        "Replace…",
        "Find in Files…",
        "Search Files and Commands…",
        "Go to Line…",
        "Recent Files…",
        "Bookmarks…",
        "Analyze Code",
        "Inspections…",
        "Find Duplicates…",
        "Edit Services…",
        "Run Another Program…",
        "Debug in Browser…",
        "Breakpoint Condition…",
        "Plugins…",
        "AI Setup…",
        "AI Access…",
        "Local AI…",
        "Keyboard Shortcuts",
        "About aivrelon",
        "Commit…",
        "Resolve Conflicts…",
        "New Branch…",
        "Cherry-Pick…"
      )
    do
      menu(title)
      Thread.sleep(400)
    assertEquals(on(ide.project.get.root), folder)
    assertEquals(text, before)
  }

  test("commands with nothing to act on do no harm") {
    for title <- Vector(
        "Stop Build",
        "Clean",
        "Pause or Resume Debugging",
        "Step Over",
        "Step Into",
        "Step Out",
        "Stop Debugging",
        "Stash Changes",
        "Unstash Latest Changes",
        "Pull",
        "Pull with Rebase",
        "Push",
        "Fetch",
        "Pull Requests",
        "Git Log",
        "Reload Folder",
        "Close"
      )
    do menu(title)
    assert(Files.exists(folder.resolve("README.md")))
  }

  test("every section of the settings can be shown") {
    for section <- Vector(
        "Modules",
        "Editor",
        "Performance",
        "Appearance",
        "AI Setup",
        "Permissions",
        "Updates",
        "Downloads",
        "Plugins"
      )
    do
      on(ide.openConstructor(section))
      Thread.sleep(400)
  }

  test("the settings find their section by a setting it holds") {
    on(ide.openConstructor("Modules"))
    val root = on(ide.settingsStage.getScene.getRoot)
    val (find, sections) = on((
      nodes(root).collectFirst {
        case field: javafx.scene.control.TextField if field.getPromptText == "Find setting" =>
          field
      }.get,
      nodes(root).collectFirst { case list: javafx.scene.control.ListView[?] => list }.get
    ))
    assertEquals(on(sections.getSelectionModel.getSelectedItem: Any), "Modules")
    on(find.setText("interface size"))
    assertEquals(on(sections.getItems.toArray.toVector: Vector[Any]), Vector[Any]("Appearance"))
    assertEquals(on(sections.getSelectionModel.getSelectedItem: Any), "Appearance")
    on(find.setText(""))
    assert(on(sections.getItems.size) >= 8)
    on(ide.settingsStage.close())
  }

  test("several cursors are forgotten when another file takes the place of the text") {
    open("src/shop/Shop.java")
    put(7)
    menu("Add Cursor Below")
    menu("Add Cursor Below")
    assert(on(ide.cursors.active))
    open("README.md")
    assert(!on(ide.cursors.active))
    assertEquals(text, "# Shop\n")
  }
