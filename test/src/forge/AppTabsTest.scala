package forge

import java.nio.file.Files

class AppTabsTest extends AppSuite:
  private val shop = "class Shop {\n  int price = 20;\n}\n"
  override protected def files = Map("a/Shop.java" -> shop, "notes.py" -> "print(1)\n", "z.md" -> "# z\n")

  private def state = on(
    s"current=${ide.currentFile.name} shown=${ide.codeArea.getText.replace("\n", "|")} tabs=${ide.editorTabs.getTabs.size} dirty=${ide.project.get.modified.map(_.name)}"
  )

  test("after the folder is read again the editor still shows the file") {
    open("notes.py")
    open("a/Shop.java")
    on(ide.openProject(ide.project.get.root, true))
    Thread.sleep(3000)
    assertEquals(on(ide.codeArea.getText), shop, state)
  }

  test("closing a tab shows the text of the next one") {
    open("notes.py")
    open("a/Shop.java")
    on(ide.closeFront())
    Thread.sleep(1000)
    assert(on(ide.codeArea.getText).nonEmpty, state)
    open("a/Shop.java")
    assertEquals(on(ide.codeArea.getText), shop, state)
  }

  test("after a reload and a closed tab the file still has its text") {
    for first <- Vector("notes.py", "z.md"); last <- Vector("a/Shop.java", "notes.py") if first != last do
      open(first)
      open(last)
      on(ide.openProject(ide.project.get.root, true))
      Thread.sleep(2000)
      on(ide.closeFront())
      Thread.sleep(700)
      assert(on(ide.codeArea.getText).nonEmpty, s"$first $last after close: $state")
      open(last)
      assertEquals(
        on(ide.codeArea.getText),
        java.nio.file.Files.readString(folder.resolve(last)),
        s"$first $last: $state"
      )
  }

  test("an old copy of a file, left from before a reload, shows the text and not an empty editor") {
    open("a/Shop.java")
    val copy = SourceFile("a/Shop.java", on(ide.currentFile.language), "")
    open("notes.py")
    on(ide.openFile(copy))
    Thread.sleep(500)
    assertEquals(on(ide.codeArea.getText), shop, state)
  }

  test("nothing is lost on the disk") {
    on(ide.saveAll())
    Thread.sleep(1000)
    assertEquals(Files.readString(folder.resolve("a/Shop.java")), shop)
    assertEquals(Files.readString(folder.resolve("notes.py")), "print(1)\n")
  }
