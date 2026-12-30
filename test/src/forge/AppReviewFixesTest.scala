package forge

import java.nio.file.Files

/** Faults a code review found that show only in the whole program. */
class AppReviewFixesTest extends AppSuite:
  override protected def files =
    Map("A.java" -> "class A {}\n", "B.java" -> "class B {}\n", "notes.txt" -> "old\n", "gone.txt" -> "there\n")

  private def file(name: String) = on(ide.project.get.at(folder.resolve(name)).toOption.get)
  private def reload(): Unit =
    val before = on(ide.project.get)
    on(ide.reloadProject())
    waitFor("the folder is read again")(ide.project.exists(_ ne before))
    Thread.sleep(500)

  test("what was typed while a command ran stays when the folder is read again") {
    open("notes.txt")
    on(ide.codeArea.replaceText("typed meanwhile\n"))
    reload()
    assertEquals(on(ide.codeArea.getText), "typed meanwhile\n")
    assertEquals(on(ide.project.get.modified.map(_.name)), Vector("notes.txt"))
    on(ide.saveAll())
    assertEquals(Files.readString(folder.resolve("notes.txt")), "typed meanwhile\n")
  }

  test("what the person chose not to save does not come back") {
    open("notes.txt")
    on(ide.codeArea.replaceText("thrown away\n"))
    replies.add(Reply(button = Some("Don't save")))
    on(ide.confirmChanges(ide.project.get.modified))
    reload()
    assertEquals(on(ide.codeArea.getText), Files.readString(folder.resolve("notes.txt")))
  }

  test("other files are rewritten only when all of them still have the text the change was made from") {
    val (a, b) = (file("A.java"), file("B.java"))
    intercept[Throwable](on(ide.rewrite(Vector(
      (a, "class A {}\n", "class A2 {}\n"),
      (b, "something else", "class B2 {}\n")
    ))))
    assertEquals(Files.readString(folder.resolve("A.java")), "class A {}\n")
    assertEquals(Files.readString(folder.resolve("B.java")), "class B {}\n")
  }

  test("when one file cannot be written the others get their text back") {
    assume(!PlatformTools.windows)
    Files.createDirectories(folder.resolve("locked"))
    Files.writeString(folder.resolve("locked/C.java"), "class C {}\n")
    val (a, c) = (file("A.java"), file("locked/C.java"))
    folder.resolve("locked").toFile.setWritable(false)
    try intercept[Throwable](on(ide.rewrite(Vector(
        (a, "class A {}\n", "class A2 {}\n"),
        (c, "class C {}\n", "class C2 {}\n")
      ))))
    finally folder.resolve("locked").toFile.setWritable(true)
    assertEquals(Files.readString(folder.resolve("A.java")), "class A {}\n")
    assertEquals(Files.readString(folder.resolve("locked/C.java")), "class C {}\n")
  }

  test("nothing is started when a file cannot be saved") {
    open("notes.txt")
    val before = on(ide.codeArea.getText)
    Files.writeString(folder.resolve("notes.txt"), "changed by another program\n")
    on(ide.codeArea.replaceText(before + "mine\n"))
    var started = false
    on(ide.whenSaved { started = true })
    assert(!started)
  }
