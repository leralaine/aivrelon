package forge

import java.nio.file.{Files, Path}

/** The Changes tab's data: what a working copy changed since its task began (aivrelon-174). */
class TaskChangesTest extends munit.FunSuite:
  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  test("changed, added, deleted and stray files since the task began, a file's diff and its first changed line") {
    assume(PlatformTools.program("git").nonEmpty)
    val copy = Files.createTempDirectory("aivrelon-task-changes").toRealPath()
    git(copy, "init", "-b", "main")
    git(copy, "config", "user.name", "Test")
    git(copy, "config", "user.email", "test@example.invalid")
    git(copy, "config", "commit.gpgsign", "false")
    Files.writeString(copy.resolve("app.txt"), "one\ntwo\nthree\n")
    Files.writeString(copy.resolve("old.txt"), "gone\n")
    git(copy, "add", "--all")
    git(copy, "commit", "-m", "start")
    git(copy, "checkout", "-q", "-b", "task-x")
    // One change committed on the task's branch, others not yet.
    Files.writeString(copy.resolve("app.txt"), "one\nTWO\nthree\n")
    Files.delete(copy.resolve("old.txt"))
    git(copy, "add", "--all")
    git(copy, "commit", "-m", "work")
    Files.createDirectories(copy.resolve("specs/task-x"))
    Files.writeString(copy.resolve("specs/task-x/requirements.md"), "## R-1 Say\n- AC-1.1 says\n")
    Files.writeString(copy.resolve("notes.log"), "stray\n")
    val task = Set("app.txt", "old.txt", "specs/task-x/requirements.md")
    val found = TaskChanges.list(copy, "main", task).toOption.get
    assertEquals(
      found.map(one => (one.file, one.kind, one.task)),
      Vector(
        ("app.txt", TaskChanges.Kind.Changed, true),
        ("old.txt", TaskChanges.Kind.Deleted, true),
        ("specs/task-x/requirements.md", TaskChanges.Kind.Added, true),
        ("notes.log", TaskChanges.Kind.Added, false)
      )
    )
    val changed = TaskChanges.diff(copy, "main", "app.txt").toOption.get
    assert(changed.contains("-two\n+TWO"), changed)
    assertEquals(TaskChanges.firstLine(changed), Some(2))
    val added = TaskChanges.diff(copy, "main", "specs/task-x/requirements.md").toOption.get
    assert(added.startsWith("--- /dev/null\n+++ b/specs/task-x/requirements.md\n@@ -0,0 +1,2 @@\n+## R-1 Say"), added)
    assertEquals(TaskChanges.firstLine(added), Some(1))
    assertEquals(TaskChanges.firstLine("@@ -10,3 +12,4 @@ def x\n a\n b\n-c\n+C"), Some(14))
    assertEquals(TaskChanges.firstLine("@@ -10,3 +12,4 @@ def x"), Some(12))
    assertEquals(TaskChanges.firstLine("no hunk"), None)
    assert(TaskChanges.diff(copy, "main", "../outside").isLeft)
    // Without its base the start is unknown, and so says the answer.
    assert(TaskChanges.list(copy, "nowhere", task).left.exists(_.contains("unknown")))
  }
