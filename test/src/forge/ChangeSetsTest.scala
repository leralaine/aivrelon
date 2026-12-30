package forge

import java.nio.file.{Files, Path}

class ChangeSetsTest extends munit.FunSuite:
  private def project(): Path =
    val folder = Files.createTempDirectory("aivrelon-changes").toRealPath()
    Files.writeString(folder.resolve("a.txt"), "one\ntwo\n")
    Files.writeString(folder.resolve("gone.txt"), "old\n")
    folder

  test("several files change as one and can be taken back") {
    val root = project()
    val made = ChangeSets.propose(
      root,
      "Change",
      Vector("a.txt" -> Some("one\nthree\n"), "new/b.txt" -> Some("b\n"), "gone.txt" -> None)
    ).toOption.get
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
    assert(ChangeSets.diff(root, made).contains("-two\n+three"))
    assertEquals(ChangeSets.apply(root, made.id, Set("a.txt")).left.map(_.startsWith("Save or close")), Left(true))
    assertEquals(ChangeSets.apply(root, made.id), Right(()))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\nthree\n")
    assert(Files.exists(root.resolve("new/b.txt")) && !Files.exists(root.resolve("gone.txt")))
    assertEquals(ChangeSets.proposals(root), Vector.empty)
    assertEquals(ChangeSets.undo(root, made.id), Right(()))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
    assert(!Files.exists(root.resolve("new/b.txt")) && Files.exists(root.resolve("gone.txt")))
  }

  test("a file changed by somebody else stops the whole change, and also the way back") {
    val root = project()
    val made =
      ChangeSets.propose(root, "Change", Vector("new.txt" -> Some("n\n"), "a.txt" -> Some("mine\n"))).toOption.get
    Files.writeString(root.resolve("a.txt"), "theirs\n")
    assert(ChangeSets.apply(root, made.id).isLeft)
    assert(!Files.exists(root.resolve("new.txt")))
    assertEquals(Files.readString(root.resolve("a.txt")), "theirs\n")
    val second = ChangeSets.propose(root, "Again", Vector("a.txt" -> Some("mine\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, second.id), Right(()))
    Files.writeString(root.resolve("a.txt"), "edited later\n")
    assert(ChangeSets.undo(root, second.id).isLeft)
    assertEquals(Files.readString(root.resolve("a.txt")), "edited later\n")
  }

  test("nothing outside the project, hidden or through a link is proposed") {
    val root = project()
    val outside = Files.createTempDirectory("aivrelon-outside")
    Files.createSymbolicLink(root.resolve("way"), outside)
    for name <- Vector("../x", "/etc/x", ".env", "a/../../x", "way/x", ".git/config", "") do
      assert(ChangeSets.propose(root, "Bad", Vector(name -> Some("x"))).isLeft, name)
  }

  test("only the tests that name what changed are chosen, unless versions can have changed") {
    val files = Vector("src/main/java/Shop.java", "src/test/java/ShopTest.java", "src/test/java/OtherTest.java")
    val text = Map(
      "src/test/java/ShopTest.java" -> "new Shop()",
      "src/test/java/OtherTest.java" -> "new Other()",
      "src/main/java/Shop.java" -> ""
    )
    assertEquals(
      AffectedTests.choose(Vector("src/main/java/Shop.java"), files, text).files,
      Some(Vector("src/test/java/ShopTest.java"))
    )
    assertEquals(AffectedTests.choose(Vector("README.md"), files, text).files, Some(Vector.empty))
    assertEquals(AffectedTests.choose(Vector("pom.xml", "src/main/java/Shop.java"), files, text).files, None)
    assertEquals(AffectedTests.choose(Vector("app.properties"), files, text).files, None)
  }

  test("jobs run one after another and can be cancelled") {
    val jobs = Jobs()
    try
      val gate = java.util.concurrent.CountDownLatch(1)
      val first = jobs.submit("first") { job => job.onCancel(() => gate.countDown()); gate.await(); "stopped" }
      val second = jobs.submit("second")(_ => "never")
      second.cancel()
      while first.state == Jobs.State.Queued do Thread.sleep(5)
      first.cancel()
      val third = jobs.submit("third")(_ => "x" * 50_000)
      while third.state != Jobs.State.Done do Thread.sleep(5)
      assertEquals(first.state, Jobs.State.Cancelled)
      assertEquals(second.state, Jobs.State.Cancelled)
      assertEquals(second.output, "")
      assertEquals(third.output.length, Jobs.most)
    finally jobs.close()
  }

  test("the change applied last is taken back first, and size is counted as it lies on the disk") {
    val root = project()
    val first = ChangeSets.propose(root, "First", Vector("x.txt" -> Some("x\n"))).toOption.get
    Thread.sleep(5)
    val second = ChangeSets.propose(root, "Second", Vector("y.txt" -> Some("y\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, second.id), Right(()))
    assertEquals(ChangeSets.apply(root, first.id), Right(()))
    assertEquals(ChangeSets.made(root).map(_.title), Vector("Second", "First"))
    assert(ChangeSets.propose(root, "Large", Vector("z.txt" -> Some("€" * (3 * 1024 * 1024)))).isLeft)
  }

  test("tests of two modules are run by their own builds") {
    val root = project()
    val files = Vector("one", "two").map { module =>
      Files.createDirectories(root.resolve(module).resolve("src/test/java"))
      Files.writeString(root.resolve(module).resolve("pom.xml"), "<project/>")
      Files.writeString(root.resolve(module).resolve("src/test/java/ATest.java"), "class ATest {}")
    }
    val builds = AffectedTests.builds(root, files).toOption.get
    assertEquals(
      builds.map((_, folder, chosen) => folder -> chosen),
      files.map(file => root.resolve(root.relativize(file).getName(0)) -> Vector(file))
    )
  }

  test("an undo that cannot finish leaves the whole change in place") {
    assume(!PlatformTools.windows)
    val root = project()
    Files.createDirectories(root.resolve("locked"))
    Files.writeString(root.resolve("locked/b.txt"), "old\n")
    val made =
      ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("new\n"), "locked/b.txt" -> Some("new\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, made.id), Right(()))
    val locked = root.resolve("locked").toFile
    locked.setWritable(false)
    try
      assume(!locked.canWrite)
      assert(ChangeSets.undo(root, made.id).isLeft)
      assertEquals(Files.readString(root.resolve("a.txt")), "new\n")
    finally locked.setWritable(true)
    assertEquals(ChangeSets.undo(root, made.id), Right(()))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
  }

  test("a link in place of the journal is not written through") {
    assume(!PlatformTools.windows)
    val root = project()
    val outside = Files.createTempFile("aivrelon-outside", ".txt")
    Files.writeString(outside, "mine\n")
    val made = ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("new\n"))).toOption.get
    Files.createDirectories(root.resolve(".aivrelon/journal"))
    Files.createSymbolicLink(root.resolve(".aivrelon/journal/" + made.id + ".json"), outside)
    assert(ChangeSets.apply(root, made.id).isLeft)
    assertEquals(Files.readString(outside), "mine\n")
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
  }

  test("a deleted file comes back with the rights it had") {
    assume(!PlatformTools.windows)
    val root = project()
    val wanted = java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")
    Files.setPosixFilePermissions(root.resolve("gone.txt"), wanted)
    val made = ChangeSets.propose(root, "Change", Vector("gone.txt" -> None)).toOption.get
    assertEquals(ChangeSets.apply(root, made.id), Right(()))
    assertEquals(ChangeSets.undo(root, made.id), Right(()))
    assertEquals(Files.getPosixFilePermissions(root.resolve("gone.txt")), wanted)
  }

  test("a test that cannot be read makes all tests run") {
    val choice = AffectedTests.choose(
      Vector("src/A.java"),
      Vector("src/A.java", "test/BTest.java"),
      _ => throw IllegalStateException("too large")
    )
    assertEquals(choice.files, None)
  }

  test("a proposal rewritten after it was shown is not made") {
    val root = project()
    val shown = ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("seen\n"))).toOption.get
    val file = root.resolve(".aivrelon/proposals/" + shown.id + ".json")
    Files.writeString(file, Files.readString(file).replace("seen", "other"))
    assert(ChangeSets.apply(root, shown.id, reviewed = Some(shown)).isLeft)
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
  }

  test("a file is not turned into a folder by one proposal") {
    val root = project()
    assert(ChangeSets.propose(root, "Change", Vector("a.txt" -> None, "a.txt/b.txt" -> Some("b\n"))).isLeft)
    assert(Files.isRegularFile(root.resolve("a.txt")))
  }

  test("changes that are made stay made when the proposal cannot be removed") {
    val root = project()
    val one = ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("new\n"))).toOption.get
    val folder = root.resolve(".aivrelon/proposals")
    assume(folder.toFile.setWritable(false))
    try
      assertEquals(ChangeSets.apply(root, one.id), Right(()))
      assertEquals(Files.readString(root.resolve("a.txt")), "new\n")
      assertEquals(ChangeSets.proposals(root), Vector.empty)
    finally folder.toFile.setWritable(true)
  }

  test("a change stays whole when its entry cannot be removed") {
    val root = project()
    val one = ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("new\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, one.id), Right(()))
    val folder = root.resolve(".aivrelon/journal")
    assume(folder.toFile.setWritable(false))
    try
      assert(ChangeSets.undo(root, one.id).isLeft)
      assertEquals(Files.readString(root.resolve("a.txt")), "new\n")
    finally folder.toFile.setWritable(true)
    assertEquals(ChangeSets.undo(root, one.id), Right(()))
  }

  test("a change of line endings alone is seen") {
    val root = project()
    val one = ChangeSets.propose(root, "Change", Vector("a.txt" -> Some("one\r\ntwo\r\n"))).toOption.get
    assert(ChangeSets.diff(root, one).contains("+two [CRLF]"), ChangeSets.diff(root, one))
  }

  test("a note among the tests is not picked as one") {
    val files = Vector("src/widget.py", "tests/README.md", "tests/test_widget.py")
    assertEquals(
      AffectedTests.choose(Vector("src/widget.py"), files, _ => "widget").files,
      Some(Vector("tests/test_widget.py"))
    )
  }

  test("a file that became a folder by two proposals comes back when both are taken back") {
    val root = project()
    val first = ChangeSets.propose(root, "Delete", Vector("a.txt" -> None)).toOption.get
    assertEquals(ChangeSets.apply(root, first.id), Right(()))
    val second = ChangeSets.propose(root, "Create", Vector("a.txt/deep/b.txt" -> Some("b\n"))).toOption.get
    assertEquals(ChangeSets.apply(root, second.id), Right(()))
    assertEquals(ChangeSets.undo(root, second.id), Right(()))
    assert(!Files.exists(root.resolve("a.txt")))
    assertEquals(ChangeSets.undo(root, first.id), Right(()))
    assertEquals(Files.readString(root.resolve("a.txt")), "one\ntwo\n")
  }
