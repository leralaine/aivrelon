package forge

import java.nio.file.Files

/** Errors and warnings of the Scala compiler, as scala-cli and sbt print them, become problems of the project. */
class ScalaChecksTest extends munit.FunSuite:
  test("the output of scala-cli and of sbt is read into places and words") {
    val root = Files.createTempDirectory("aivrelon-scala-check").toRealPath()
    val cli = """Compiling project (Scala 3.10.1, JVM (25))
      |[error] ./src/Main.scala:3:5
      |[error] Not found: foo
      |[error]     foo()
      |[error]     ^^^
      |[warn] ./src/Main.scala:1:8
      |[warn] unused import
      |[warn] import scala.util.Try
      |[warn]        ^^^^^^^^^^^^^^
      |[error] ./src/Other.scala:7:12
      |[error] Found:    Int
      |[error] Required: String
      |[error]   val s: String = 1
      |[error]                   ^
      |Error compiling project (Scala 3.10.1, JVM (25))""".stripMargin
    val found = Checks.scalac(root, root, cli)
    assertEquals(
      found.map(one => (one.file, one.line, one.column, one.message, one.warning)),
      Vector(
        (Some("src/Main.scala"), 3, 5, "Not found: foo", false),
        (Some("src/Main.scala"), 1, 8, "unused import", true),
        (Some("src/Other.scala"), 7, 12, "Found:    Int Required: String", false)
      )
    )
    val sbt =
      s"[info] compiling 2 Scala sources\n[error] $root/src/main/scala/A.scala:2:10: type mismatch;\n[error]  found   : Int\n"
    assertEquals(
      Checks.scalac(root, root, sbt).map(one => (one.file, one.line, one.message)),
      Vector((Some("src/main/scala/A.scala"), 2, "type mismatch;"))
    )
  }

  test("a project is compiled by sbt when it has build.sbt, by scala-cli otherwise") {
    val root = Files.createTempDirectory("aivrelon-scala-project").toRealPath()
    Files.writeString(root.resolve("project.scala"), "//> using scala 3\n")
    assertEquals(Checks.scalaCommands(root, name => Some("/bin/" + name)).map(_._1), Vector("Scala"))
    Files.writeString(root.resolve("build.sbt"), "scalaVersion := \"3.3.0\"\n")
    assertEquals(Checks.scalaCommands(root, name => Some("/bin/" + name)).map(_._1), Vector("sbt"))
    assertEquals(Checks.scalaCommands(root, _ => None), Vector.empty)
  }

  test("a real scala-cli project with a mistake gives its place") {
    val program = PlatformTools.locate("scala-cli").orElse(
      scala.util.Try(
        java.nio.file.Path.of(sys.props("user.dir")).resolve(".tools/scala-cli")
      ).toOption.filter(Files.isExecutable(_)).map(_.toString)
    )
    assume(program.nonEmpty, "scala-cli is not here")
    val root = Files.createTempDirectory("aivrelon-scala-real").toRealPath()
    Files.writeString(root.resolve("project.scala"), "//> using scala 3.10.1\n")
    Files.writeString(root.resolve("Main.scala"), "@main def run(): Unit =\n  val s: String = 1\n  println(s)\n")
    val result = ToolRun(
      Vector(program.get, "compile", ".", "--server=false", "--jvm", "system"),
      root,
      minutes = 3
    ).result()
    assume(
      !result.all.contains("not found in cache") && !result.all.contains("offline"),
      "the Scala compiler is not in the cache: " + result.all.take(300)
    )
    val found = Checks.scalac(root, root, result.all)
    assert(
      found.exists(one => one.file.contains("Main.scala") && one.line == 2 && !one.warning),
      result.all.takeRight(800)
    )
  }
