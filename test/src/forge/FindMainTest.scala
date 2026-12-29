package forge

import java.nio.file.{Files, Path}

class FindMainTest extends munit.FunSuite:
  private def java(name: String, code: String) = SourceFile(name, Language.Java, code)
  private val app = java(
    "src/app/Main.java",
    "package app;\npublic class Main { public static void main(String[] args) { new Greeter().hello(); } }"
  )
  private val greeter = java(
    "src/app/Greeter.java",
    "package app;\npublic class Greeter { void hello() { System.out.println(\"Hello from two files\"); } }"
  )

  test("the programs of a project are found, tests and libraries are not") {
    val python = SourceFile("tool.py", Language.Python, "if __name__ == '__main__':\n    pass\n")
    val test = java("test/app/CheckTest.java", "class CheckTest { public static void main(String[] args) {} }")
    assertEquals(
      FindMain.in(Vector(greeter, app, test, python), None).map(_.name),
      Vector("tool.py", "src/app/Main.java")
    )
    assertEquals(
      FindMain.in(Vector(greeter, app, python), Some(Language.Java)).map(_.name),
      Vector("src/app/Main.java")
    )
    assertEquals(FindMain.in(Vector(greeter), None), Vector.empty)
    assertEquals(JvmMain.name(app), "app.Main")
    assertEquals(JvmMain.name(SourceFile("a/start.kt", Language.Kotlin, "package a\nfun main() {}")), "a.StartKt")
    assertEquals(JvmMain.name(SourceFile("Run.scala", Language.Scala, "@main def go(): Unit = ()")), "go")
  }
  test("a Java program of several files runs") {
    val root = Files.createTempDirectory("aivrelon-main-").toRealPath()
    val files = Vector(app, greeter).map { file =>
      val path = root.resolve(file.name)
      Files.createDirectories(path.getParent)
      Files.writeString(path, file.code)
      file -> path
    }
    val (folder, commands) = InPlace.of(app, files.head._2, root, files).get
    val outputs = commands.map { command =>
      val home =
        Path.of(System.getProperty("java.home"), "bin", command.head + (if PlatformTools.windows then ".exe" else ""))
      val builder = ProcessBuilder((home.toString +: command.tail)*).directory(folder.toFile).redirectErrorStream(true)
      // With it Java prints a line of its own before the program says anything.
      builder.environment.remove("JAVA_TOOL_OPTIONS")
      val process = builder.start()
      val output = String(process.getInputStream.readAllBytes())
      assertEquals(process.waitFor(), 0, output)
      output
    }
    assertEquals(outputs.last.trim, "Hello from two files")
    assertEquals(InPlace.of(app, files.head._2, root), None)
  }
