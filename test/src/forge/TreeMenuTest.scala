package forge

import javafx.scene.control.{TreeItem, TreeView}
import javafx.scene.input.{KeyCode, KeyEvent}
import java.nio.file.{Files, Path}

/** The commands of the file tree on a folder of their own. Copy and paste are left out, as they would change the
  * clipboard of the person who runs the tests, and nothing is deleted, as that would fill their Trash.
  */
class TreeMenuTest extends UiSuite:
  private var folder: Path = scala.compiletime.uninitialized
  private var tree: TreeView[String] = scala.compiletime.uninitialized
  private var menu: TreeMenu = scala.compiletime.uninitialized
  private var said = Vector.empty[String]
  private var settles = true
  private var shownRows = Vector.empty[Option[String]]
  private var moved = Vector.empty[String => String]

  private val ide = new TreeMenu.Ide:
    def root: Option[Path] = Some(folder)
    def demoFolder: Path = folder
    def saveDemo(): Option[Path] = None
    def extensions: Set[String] = Set("java")
    def settle(): Boolean = settles
    def lock(on: Boolean): Unit = ()
    def refresh(next: String => String, show: Option[String], open: Boolean): Unit =
      moved :+= next
      shownRows :+= show
    def quietly(work: => Unit): Unit = work
    def outside(work: => Unit): Unit = ()
    def status(text: String): Unit = said :+= text

  override def beforeAll(): Unit =
    super.beforeAll()
    folder = Files.createTempDirectory("aivrelon-tree").toRealPath()
    on {
      tree = TreeView[String](TreeItem[String]("project"))
      menu = TreeMenu(ui, tree, ide)
    }
    shown(tree)

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    settles = true
    said = Vector.empty

  private def answer(texts: String*) = replies.add(Reply(texts.toVector))
  private def hidden(name: String, arguments: AnyRef*): Unit =
    val method = classOf[TreeMenu].getDeclaredMethods.find(_.getName == name).getOrElse(fail("no method " + name))
    method.setAccessible(true)
    on { method.invoke(menu, arguments*); () }
  private def path(name: String) = folder.resolve(name)
  private def appears(name: String) = waitFor(name + " appears")(Files.exists(path(name)))
  private def problem() = waitFor("the problem is said")(asked.exists(_.contains("Problem")))

  test("a new file is made where it was asked, also inside new folders") {
    answer("web/notes.txt")
    on(menu.newFile(""))
    appears("web/notes.txt")
    assertEquals(shownRows.last, Some("web/notes.txt"))
  }

  test("closing the question makes nothing, and neither does an edit that is not saved") {
    on(menu.newFile(""))
    Thread.sleep(600)
    settles = false
    answer("never.txt")
    on(menu.newFile(""))
    Thread.sleep(600)
    assert(!Files.exists(path("never.txt")))
  }

  test("a name that is taken or leaves the project is refused") {
    for name <- Vector("web/notes.txt", "../outside.txt", "/tmp/outside.txt") do
      asked = Vector.empty
      answer(name)
      on(menu.newFile(""))
      problem()
    assert(!Files.exists(folder.getParent.resolve("outside.txt")))
  }

  test("a folder, a package and a class are made") {
    answer("docs/inside")
    hidden("newFolder", "", java.lang.Boolean.FALSE)
    appears("docs/inside")
    answer("com.example.web")
    hidden("newFolder", "", java.lang.Boolean.TRUE)
    appears("com/example/web")
    answer("Server")
    hidden("newType", "com/example/web", "Java Class", "java")
    appears("com/example/web/Server.java")
    val text = Files.readString(path("com/example/web/Server.java"))
    assert(text.contains("class Server"), text)
    assert(text.contains("package "), text)
  }

  test("renaming a class renames it in the code too") {
    Files.writeString(
      path("com/example/web/Client.java"),
      "package com.example.web;\n\nclass Client {\n  Server server;\n}\n"
    )
    answer("Backend.java")
    replies.add(Reply(button = Some("Update code")))
    on(menu.rename("com/example/web/Server.java"))
    appears("com/example/web/Backend.java")
    waitFor("the code is changed")(Files.readString(path("com/example/web/Client.java")).contains("Backend server"))
    // The class and its users are written one after another, so each is waited for.
    waitFor("the class is renamed")(Files.readString(path("com/example/web/Backend.java")).contains("class Backend"))
    assert(!Files.exists(path("com/example/web/Server.java")))
  }

  test("renaming refuses a bad name and leaves the project folder alone") {
    answer("a/b.txt")
    on(menu.rename("web/notes.txt"))
    problem()
    on(menu.rename(""))
    assert(said.contains("The project folder keeps its name"), said)
    assert(Files.exists(path("web/notes.txt")))
  }

  test("a file and a whole folder move, and open tabs can follow them") {
    answer("docs")
    hidden("moveTo", "web/notes.txt")
    appears("docs/notes.txt")
    waitFor("the tabs are told")(moved.nonEmpty && moved.last("web/notes.txt") == "docs/notes.txt")
    answer("/")
    hidden("moveTo", "docs/notes.txt")
    appears("notes.txt")
    answer("moved")
    on(menu.rename("docs"))
    appears("moved/inside")
    waitFor("the tabs are told")(moved.last("docs/a.txt") == "moved/a.txt")
    hidden("moveTo", "")
    assert(said.contains("The project folder stays where it is"), said)
  }

  test("a copy next to the original gets a free name") {
    Files.writeString(path("notes.txt"), "text")
    hidden("duplicate", "notes.txt")
    waitFor("a second file")(Files.list(folder).filter(_.getFileName.toString.startsWith("notes")).count == 2)
    hidden("duplicate", "notes.txt")
    waitFor("a third file")(Files.list(folder).filter(_.getFileName.toString.startsWith("notes")).count == 3)
  }

  test("delete asks first, never takes the project folder, and Cancel keeps the file") {
    on(menu.delete(""))
    assert(said.contains("The project folder itself is not deleted here"), said)
    on(menu.delete("notes.txt"))
    Thread.sleep(600)
    assert(Files.exists(path("notes.txt")))
    assert(asked.nonEmpty)
  }

  test("the keys of the tree move and delete") {
    on {
      tree.getSelectionModel.select(tree.getRoot)
      for code <- Vector(KeyCode.F6, KeyCode.DELETE) do
        tree.fireEvent(KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false))
    }
    assert(said.size == 2, said)
  }
