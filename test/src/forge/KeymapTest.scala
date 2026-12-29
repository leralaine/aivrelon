package forge

import javafx.scene.input.KeyCombination

class KeymapTest extends munit.FunSuite:
  test("no set gives two commands the same keys, on a Mac or elsewhere") {
    for set <- Keymap.values; mac <- Vector(true, false) do
      val all = AppMenu.keys.filter(mac || _ != "Shortcut+M").map(usual => usual -> set.keys(usual, mac))
      val normal = all.map { (usual, keys) =>
        val text = KeyCombination.valueOf(keys).getName
        // Without a Mac, Shortcut and Ctrl are one key; on a Mac Shortcut is Meta.
        val one = text.replace("Shortcut", if mac then "Meta" else "Ctrl").split('+').toSet
        one -> usual
      }
      assertEquals(
        normal.groupMap(_._1)(_._2).filter(_._2.size > 1),
        Map.empty[Set[String], Vector[String]],
        s"$set mac=$mac"
      )
  }
  test("the known keys of VS Code and IntelliJ IDEA are there") {
    assertEquals(Keymap.VSCode.keys("Shortcut+K", true), "Shortcut+P")
    assertEquals(Keymap.IntelliJ.keys("Shortcut+D", true), "Shortcut+D")
    assertEquals(Keymap.IntelliJ.keys("Ctrl+R", false), "Shift+F10")
    assertEquals(Keymap.Aivrelon.keys("Ctrl+R", true), "Ctrl+R")
    assertEquals(Keymap.of("nothing"), Keymap.Aivrelon)
  }
  test("lines are duplicated, deleted and moved") {
    def done(code: String, change: LineEdit.Change) = code.substring(0, change.start) + change.text +
      code.substring(change.end)
    val code = "one\ntwo\nthree"
    assertEquals(done(code, LineEdit.duplicate(code, 5, 5)), "one\ntwo\ntwo\nthree")
    assertEquals(done(code, LineEdit.delete(code, 5, 5)), "one\nthree")
    assertEquals(done(code, LineEdit.delete(code, 9, 9)), "one\ntwo")
    assertEquals(done(code, LineEdit.move(code, 5, 5, up = true).get), "two\none\nthree")
    assertEquals(done(code, LineEdit.move(code, 5, 5, up = false).get), "one\nthree\ntwo")
    assertEquals(LineEdit.move(code, 0, 0, up = true), None)
    assertEquals(LineEdit.move(code, 9, 9, up = false), None)
    assertEquals(done("", LineEdit.duplicate("", 0, 0)), "\n")
  }
