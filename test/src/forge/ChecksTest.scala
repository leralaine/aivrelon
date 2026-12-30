package forge

import java.nio.file.Path

/** What JVM builds print about a file that does not compile becomes problems of that file (aivrelon-137). */
class ChecksTest extends munit.FunSuite:
  private val root = Path.of("/work/shop").toAbsolutePath
  private def at(name: String) = root.resolve(name).toString

  test("Maven, javac, Gradle and kotlinc lines give problems with file, line, column and source") {
    val output = Vector(
      "[INFO] Compiling 3 source files",
      s"[ERROR] ${at("src/main/java/shop/A.java")}:[16,38] ';' expected",
      s"[WARNING] ${at("src/main/java/shop/B.java")}:[3,1] [deprecation] old() in Old has been deprecated",
      s"${at("src/main/java/shop/C.java")}:7: error: cannot find symbol",
      s"e: file://${at("src/main/kotlin/D.kt")}:12:5 Unresolved reference 'x'.",
      s"w: ${at("src/main/kotlin/E.kt")}: (2, 9): Variable 'y' is never used",
      "\u001b[1;31m[ERROR]\u001b[m Failed to execute goal compile"
    ).mkString("\n")
    val found = Checks.jvm(root, output)
    assertEquals(
      found.map(item => (item.file.get, item.line, item.column, item.source, item.warning)),
      Vector(
        ("src/main/java/shop/A.java", 16, 38, "Maven", false),
        ("src/main/java/shop/B.java", 3, 1, "Maven", true),
        ("src/main/java/shop/C.java", 7, 1, "javac", false),
        ("src/main/kotlin/D.kt", 12, 5, "kotlinc", false),
        ("src/main/kotlin/E.kt", 2, 9, "kotlinc", true)
      )
    )
    assertEquals(found.head.message, "';' expected")
    assert(found.forall(_.fixedCode.isEmpty))
  }

  test("a path with spaces is read to its place") {
    val spaced = Path.of("/work/my shop").toAbsolutePath
    def in(name: String) = spaced.resolve(name).toString
    val output = Vector(
      s"[ERROR] ${in("src/A.java")}:[4,2] ';' expected",
      s"${in("src/B.java")}:5: error: cannot find symbol",
      // As kotlinc writes it: file:///work/my%20shop/... here, file:///D:/work/my%20shop/... on Windows.
      s"e: ${spaced.resolve("src/C.kt").toUri}:6:3 Unresolved reference 'x'.",
      s"w: ${in("src/D.kt")}: (7, 1): Variable 'y' is never used"
    ).mkString("\n")
    assertEquals(
      Checks.jvm(spaced, output).map(item => (item.file.get, item.line)),
      Vector(("src/A.java", 4), ("src/B.java", 5), ("src/C.kt", 6), ("src/D.kt", 7))
    )
  }

  test("a file outside the project keeps its whole path, and lines of other tools give nothing") {
    val outside = Path.of("/elsewhere/Lib.java").toAbsolutePath.toString
    assertEquals(Checks.jvm(root, s"$outside:2: error: oops").map(_.file.get), Vector(outside))
    val other =
      "src/a.ts(3,5): error TS2322: Type 'x'\n[error] ./src/Main.scala:3:5\nBUILD FAILURE\nException in thread main"
    assertEquals(Checks.jvm(root, other), Vector.empty)
  }

  test("the checker state says who looked at the file") {
    val bare =
      CheckerState.Seen(Language.Java, "javac", server = false, installed = false, later = false, notepad = false)
    assert(
      CheckerState.notice(bare).exists(_.startsWith("Java: only syntax is checked (javac)")),
      CheckerState.notice(bare)
    )
    assert(CheckerState.notice(bare).exists(_.contains(s"${JvmHelp.javaServer.megabytes} MB")))
    assertEquals(CheckerState.empty(bare), "No problems found by javac")
    assertEquals(CheckerState.notice(bare.copy(later = true)), None)
    assertEquals(CheckerState.notice(bare.copy(installed = true)), None)
    assertEquals(CheckerState.empty(bare.copy(server = true)), "No problems found by Java Code Help")
    val kotlin = bare.copy(language = Language.Kotlin, checker = "aivrelon")
    assert(CheckerState.notice(kotlin).exists(_.startsWith("Kotlin: only brackets and quotes are checked")))
    val python = bare.copy(language = Language.Python, checker = "aivrelon")
    assertEquals(CheckerState.notice(python), None)
    assertEquals(CheckerState.empty(python), "No problems found by aivrelon (brackets and quotes only)")
    assertEquals(CheckerState.empty(bare.copy(notepad = true)), "Checks are off in the Notepad profile")
  }
