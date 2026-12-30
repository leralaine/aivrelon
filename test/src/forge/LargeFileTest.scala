package forge

import java.nio.file.Files

class LargeFileTest extends munit.FunSuite:
  test("a large file is read line by line from where it is") {
    val path = Files.createTempFile("aivrelon-large", ".log")
    Files.writeString(
      path,
      (0 until 2500).map(i => s"line $i\r").mkString("", "\n", "\n") + "x" * 20000 + "\nlast Needle"
    )
    val large = LargeFile(path)
    try
      assertEquals(large.lines, 2502)
      // The window asks only for what was read; reading is done apart, and a reading that is stopped keeps nothing.
      assertEquals(large.ready(2500), None)
      large.load(2500, () => true)
      assertEquals(large.ready(2500), None)
      large.load(2500, () => false)
      assertEquals(large.ready(2500).map(_.length), Some(8000))
      assertEquals(large.line(0), "line 0")
      assertEquals(large.line(2499), "line 2499")
      assertEquals(large.line(2500).length, 8000)
      assertEquals(large.line(2501), "last Needle")
      assertEquals(large.find("needle", 10, () => false), Some(2501))
      assertEquals(large.find("line 5", 100, () => false), Some(500))
      assertEquals(large.find("nothing", 0, () => false), None)
      // Past what is shown of a long line.
      assertEquals(large.find("x" * 15000, 0, () => false), Some(2500))
    finally large.close()
    Files.writeString(path, "")
    val empty = LargeFile(path)
    try assertEquals(empty.lines, 0)
    finally empty.close()
  }
