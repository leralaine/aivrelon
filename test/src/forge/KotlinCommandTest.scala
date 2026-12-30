package forge

import java.nio.file.Path
import munit.FunSuite

class KotlinCommandTest extends FunSuite:
  test("With a compiler library the Java runs the compiler's main class, with the library on the class path") {
    val lib = Path.of("C:/Program Files/JetBrains/IntelliJ IDEA/plugins/Kotlin/kotlinc/lib")
    assertEquals(
      KotlinCommand.build(Some(lib), "java", Seq("a.kt", "-d", "p.jar")),
      Seq(
        "java",
        "-cp",
        lib.toString + java.io.File.separator + "*",
        "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        "a.kt",
        "-d",
        "p.jar"
      )
    )
  }

  test("Without one the plain kotlinc is used, as before") {
    assertEquals(KotlinCommand.build(None, "java", Seq("a.kt")), Seq("kotlinc", "a.kt"))
  }
