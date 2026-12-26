package forge

import java.nio.file.Files

class LocalHistoryTest extends munit.FunSuite:
  test("saves leave versions behind, the newest first, and old ones go") {
    val home = Files.createTempDirectory("aivrelon-history-")
    val history = LocalHistory(home, most = 3, days = 30)
    val file = home.resolve("a.txt")
    val day = 86400000L
    history.keep(file, "one", now = day)
    history.keep(file, "one", now = day + 1)
    history.keep(file, "two", now = day + 1)
    assertEquals(history.versions(file).map(_.text), Vector("two", "one"))
    history.keep(file, "three", now = 2 * day)
    history.keep(file, "four", now = 2 * day)
    assertEquals(history.versions(file).map(_.text), Vector("four", "three", "two"))
    history.keep(file, "five", now = 100 * day)
    assertEquals(history.versions(file).map(_.text), Vector("five"))
  }

  test("a save of a project keeps what the file had") {
    val root = Files.createTempDirectory("aivrelon-project-").toRealPath()
    Files.writeString(root.resolve("a.py"), "old\n")
    val history = LocalHistory(Files.createTempDirectory("aivrelon-history-"))
    val project = Project.scan(root)
    project.remember = history.keep(_, _)
    val file = project.files.head
    project.load(file)
    file.code = "new\n"
    project.save(file)
    assertEquals(history.versions(root.resolve("a.py")).map(_.text), Vector("old\n"))
  }

  test("shows what changed with the lines around") {
    val before = (1 to 20).map(_.toString).mkString("\n")
    val after = before.replace("\n2\n", "\ntwo\n").replace("\n18\n", "\n")
    assertEquals(LocalHistory.diff(before, after), " 1\n-2\n+two\n 3\n 4\n 5\n@@\n 15\n 16\n 17\n-18\n 19\n 20")
    assertEquals(LocalHistory.diff(before, before), "")
  }
