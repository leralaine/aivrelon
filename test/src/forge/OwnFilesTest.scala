package forge

import java.nio.file.Files

class OwnFilesTest extends munit.FunSuite:
  test("a file of the project is written, never through a link that leads outside") {
    val root = Files.createTempDirectory("aivrelon-own").toRealPath()
    val outside = Files.createTempDirectory("aivrelon-outside").toRealPath()
    Files.writeString(outside.resolve("keep.txt"), "keep")
    assert(OwnFiles.write(root, "workflows/a.workflow", "a: report").isRight)
    assert(OwnFiles.write(root, "../x", "x").isLeft)
    assume(!PlatformTools.windows, "Making a link needs a right of its own on Windows")
    Files.createSymbolicLink(root.resolve("linked"), outside)
    Files.createSymbolicLink(root.resolve("workflows/b"), outside.resolve("keep.txt"))
    assert(OwnFiles.write(root, "linked/keep.txt", "gone").isLeft)
    assert(OwnFiles.write(root, "workflows/b", "gone").isLeft)
    assertEquals(Files.readString(outside.resolve("keep.txt")), "keep")
  }

  test("copies left by battles go after a day, other copies stay") {
    val root = Files.createTempDirectory("aivrelon-left").toRealPath()
    val into = Files.createTempDirectory("aivrelon-copies").toRealPath()
    Files.writeString(root.resolve("a.txt"), "a")
    // Left by a program that is gone; a copy this one still shows stays.
    val battle = Files.createDirectory(into.resolve("battle-A-left"))
    val shown = Copies.make(root, "battle-B", into).toOption.get
    val other = Copies.make(root, "copy", into).toOption.get
    Copies.forgetBattles(into)
    assert(Files.exists(battle))
    Copies.forgetBattles(into, System.currentTimeMillis() + 25L * 60 * 60 * 1000)
    assert(!Files.exists(battle) && Files.exists(other) && Files.exists(shown))
  }

  test("a copy that could not be finished leaves nothing behind") {
    val root = Files.createTempDirectory("aivrelon-big").toRealPath()
    val into = Files.createTempDirectory("aivrelon-copies").toRealPath()
    Files.writeString(root.resolve("a.txt"), "more than four bytes")
    assert(Copies.make(root, "c", into, limit = 4).isLeft)
    assertEquals(Copies.list(into), Vector.empty)
  }
