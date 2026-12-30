package forge

import java.nio.file.{Files, Path}
import javafx.scene.input.KeyCombination
import scala.jdk.CollectionConverters.*
import scala.util.Using

class AppMenuTest extends munit.FunSuite:
  test("Every key of the menu is reserved, and used once") {
    // Read from the source, because the menu itself needs a window.
    val source = Files.readString(Path.of("src", "forge", "IdeMenus.scala"))
    val used =
      "(?:item|anywhere|typing)\\(\"[^\"]+\", \"([^\"]+)\"\\)".r.findAllMatchIn(source).map(_.group(1)).toVector
    assertEquals(used.sorted, AppMenu.keys.sorted)
    val normal = AppMenu.keys.map(keys => PluginShortcut.normal(KeyCombination.valueOf(keys)))
    // Elsewhere there is no such menu, and Shortcut and Ctrl are the same key.
    if PlatformTools.mac then assertEquals(normal.distinct.size, normal.size)
    AppMenu.keys.foreach(keys => assert(PluginShortcut.reserved(KeyCombination.valueOf(keys)), keys))
    // A name of a key that is not known, like Back_Slash, is read as a sign to type and never matches a press.
    AppMenu.keys.foreach(keys =>
      assert(KeyCombination.valueOf(keys).isInstanceOf[javafx.scene.input.KeyCodeCombination], keys)
    )
  }
  test("Entries run, and those of the main window wait while another window is open") {
    import AppMenu.{anywhere, item}
    var ran = Vector.empty[String]
    var free = true
    val entries = Vector(
      item("One", "Shortcut+N")(ran :+= "one"),
      MenuEntry.Sub("More", Vector(anywhere("Two_x", "Shortcut+W")(ran :+= "two")))
    )
    val Vector(menu) =
      AppMenu.build(Vector("File" -> entries), () => free, KeyGate(() => false, _ => ()), _.run()): @unchecked
    val one = menu.getItems.get(0)
    val two = menu.getItems.get(1).asInstanceOf[javafx.scene.control.Menu].getItems.get(0)
    assertEquals(two.getText, "Two_x")
    one.fire()
    free = false
    one.fire()
    two.fire()
    assertEquals(ran, Vector("one", "two"))
    assertEquals(AppMenu.shortcuts(entries).map(_._1), Vector("One", "Two_x"))
  }
  test("One press runs a command once, whether the window, the menu or both report it") {
    import javafx.scene.input.{KeyCode, KeyEvent}
    var inText = false
    var after = Vector.empty[Runnable]
    val gate = KeyGate(() => inText, after :+= _)
    def press(code: KeyCode) =
      gate.pressed(KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, !PlatformTools.mac, false, PlatformTools.mac))
    def finish() = { after.foreach(_.run()); after = Vector.empty }
    // A click in the menu, or keys that only the menu saw.
    assert(gate.allows("Shortcut+S", false) && gate.allows("Shortcut+S", false))
    press(KeyCode.S)
    assert(gate.allows("Shortcut+S", false))
    assert(!gate.allows("Shortcut+S", false))
    assert(gate.allows("Shortcut+O", false))
    // The key is held down: every repeat is a press of its own.
    press(KeyCode.S)
    assert(gate.allows("Shortcut+S", false))
    finish()
    assert(gate.allows("Shortcut+S", false) && gate.allows("Shortcut+S", false))
    // The field has pasted already.
    inText = true
    press(KeyCode.V)
    assert(!gate.allows("Shortcut+V", true))
    finish()
    assert(gate.allows("Shortcut+V", true))
    inText = false
    press(KeyCode.V)
    assert(gate.allows("Shortcut+V", true))
  }
  test("Find goes round the text in both directions and treats signs as signs") {
    val text = "a.b Привет A.B axb"
    assertEquals(TextTools.find(text, "a.b", 0, true), Some(0))
    assertEquals(TextTools.find(text, "a.b", 1, true), Some(11))
    assertEquals(TextTools.find(text, "a.b", 12, true), Some(0))
    assertEquals(TextTools.find(text, "a.b", 11, false), Some(0))
    assertEquals(TextTools.find(text, "a.b", 0, false), Some(11))
    assertEquals(TextTools.find(text, "привет", 0, true), Some(4))
    assertEquals(TextTools.find(text, "zzz", 0, true), None)
    assertEquals(TextTools.find(text, "", 0, true), None)
  }
  test("finding and replacing take the same options and the same places") {
    import TextTools.FindOptions
    val text = "Price price prices PRICE"
    assertEquals(TextTools.matches(text, "price").map(_.size), Right(4))
    assertEquals(TextTools.matches(text, "price", FindOptions(matchCase = true)).map(_.size), Right(2))
    assertEquals(TextTools.matches(text, "price", FindOptions(wholeWord = true)).map(_.size), Right(3))
    assertEquals(TextTools.matches(text, "pri.e", FindOptions(regex = true)).map(_.size), Right(4))
    assert(TextTools.matches(text, "(", FindOptions(regex = true)).isLeft, "a broken expression says so")
    assertEquals(TextTools.replaceAll(text, "price", "cost"), ("cost cost costs cost", 4), "as many as found")
    assertEquals(
      TextTools.replaceAll("a=1, b=2", "(\\w)=(\\d)", "$2:$1\\n", FindOptions(regex = true)),
      ("1:a\n, 2:b\n", 2),
      "groups and \\n in a regular expression"
    )
    assertEquals(TextTools.replacement("x a1 y", (2, 4), "a(\\d)", "<$1>", FindOptions(regex = true)), "<1>")
  }
  test("Replace and rename change only what was meant") {
    import TextTools.FindOptions
    assertEquals(TextTools.replaceAll("a.b axb a.b", "a.b", "$1\\"), ("$1\\ axb $1\\", 2))
    assertEquals(TextTools.replaceAll("abc", "", "x"), ("abc", 0))
    for broken <- Seq("$1", "$", "a\\") do
      assertEquals(TextTools.replacement("x a y", (2, 3), "a", broken, FindOptions(regex = true)), broken, broken)
    assertEquals(TextTools.replaceAll("a1 b2", "x*\\d", "<$0>", FindOptions(regex = true)), ("a<1> b<2>", 2))
    assertEquals(TextTools.replaceAll("ab", "b*", "-", FindOptions(regex = true)), ("a-", 1), "empty places are left")
    // 100 000 places: one pass, not the text before every place copied again.
    val many = "a" * 100_000
    val started = System.nanoTime()
    assertEquals(TextTools.replaceAll(many, "a", "b", FindOptions(regex = true)), ("b" * 100_000, 100_000))
    assert(System.nanoTime() - started < 2_000_000_000L, "replacing 100 000 places took seconds")
    assertEquals(
      TextTools.rename("item items _item item.item $item", "item", "unit"),
      ("unit items _item unit.unit $item", 3)
    )
    assertEquals(TextTools.rename("цена ценаX", "цена", "сумма"), ("сумма ценаX", 1))
    assertEquals(TextTools.rename("a b", "a", "1 x"), ("a b", 0))
  }
  test("Comments are added at the common indent and taken away again") {
    val lines = Vector("  if x:", "    y", "", "  z")
    val commented = Vector("  # if x:", "  #   y", "", "  # z")
    assertEquals(TextTools.toggleComment(lines, "#"), commented)
    assertEquals(TextTools.toggleComment(commented, "#"), lines)
    assertEquals(TextTools.toggleComment(Vector("// a", "b"), "//"), Vector("// // a", "// b"))
    assertEquals(TextTools.toggleComment(Vector("", " "), "//"), Vector("", " "))
    assertEquals(TextTools.commentMark("src/a.py", Language.Python), Some("#"))
    assertEquals(TextTools.commentMark("Main.java", Language.Java), Some("//"))
    assertEquals(TextTools.commentMark("a.sql", Language.Text), Some("--"))
    assertEquals(TextTools.commentMark("README.md", Language.Text), None)
    assertEquals(TextTools.commentMark("LICENSE", Language.Text), None)
  }
  test("A new file is made only inside the project and never over another one") {
    val dir = Files.createTempDirectory("aivrelon-new-").toRealPath()
    try
      val root = Files.createDirectories(dir.resolve("project"))
      assertEquals(Project.create(root, "src/deep/Main.java"), Right("src/deep/Main.java"))
      assert(Files.isRegularFile(root.resolve("src/deep/Main.java")))
      assert(Project.create(root, "src/deep/Main.java").left.exists(_.contains("exists already")))
      Vector("../a", "/a", "", "a/../b", ".git/config", "a\\b", "a:b", "a/").foreach(name =>
        assert(Project.create(root, name).isLeft, name)
      )
      if !PlatformTools.windows then
        Files.createSymbolicLink(root.resolve("out"), dir)
        assert(Project.create(root, "out/a.txt").left.exists(_.contains("outside")))
      assert(!Files.exists(dir.resolve("a.txt")) && !Files.exists(dir.resolve("a")))
    finally Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete)
  }
