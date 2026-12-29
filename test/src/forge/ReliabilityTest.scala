package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.*

class ReliabilityTest extends munit.FunSuite:
  private val here = Path.of(System.getProperty("java.io.tmpdir"))

  test("Output without end is cut, and the program is not left waiting") {
    assume(!PlatformTools.windows)
    val result = CliRunner.start(
      Seq("/bin/sh", "-c", "head -c 9000000 /dev/zero | tr '\\0' x"),
      here
    ).result.get(60, TimeUnit.SECONDS)
    assertEquals(result.exitCode, 0)
    assert(result.stdout.endsWith(CliRunner.cut), result.stdout.takeRight(100))
    assertEquals(result.stdout.length, CliRunner.most + CliRunner.cut.length)
  }

  test("A program that runs too long ends with its children") {
    assume(!PlatformTools.windows)
    val note = Files.createTempFile("child", ".pid")
    val result = CliRunner.start(
      Seq("/bin/sh", "-c", s"sleep 60 & echo $$! > $note; wait"),
      here,
      1.second
    ).result.get(30, TimeUnit.SECONDS)
    assert(result.timedOut)
    val child = ProcessHandle.of(Files.readString(note).trim.toLong)
    Thread.sleep(800)
    // In a container nobody collects an orphan: it has ended, and Linux still lists it, as a zombie.
    def ended = scala.util.Try(Files.readString(Path.of(s"/proc/${child.get.pid}/stat"))).toOption.exists(stat =>
      stat.substring(stat.lastIndexOf(')') + 2).startsWith("Z")
    )
    assert(!child.isPresent || !child.get.isAlive || ended)
    Files.delete(note)
  }

  test("A broken size in a message of a language server is not believed") {
    def read(text: String) = ServerProcess.read(java.io.ByteArrayInputStream(text.getBytes("UTF-8")))
    assertEquals(read("Content-Length: 2\r\n\r\n{}"), Some("{}"))
    assertEquals(read("Content-Length: -5\r\n\r\n"), None)
    assertEquals(read("Content-Length: 999999999\r\n\r\n"), None)
    assertEquals(read("x" * 20000), None)
  }

  test("The last words of a server that ends by itself are reported") {
    assume(!PlatformTools.windows)
    val said = java.util.concurrent.LinkedBlockingQueue[String]()
    val before = ServerProcess.report
    ServerProcess.report = (_, words) => said.put(words)
    try
      val server =
        ServerProcess(Vector("/bin/sh", "-c", "echo no java here >&2; exit 1"), here, Map.empty, _ => (), () => ())
      assertEquals(said.poll(10, TimeUnit.SECONDS), "no java here")
    finally ServerProcess.report = before
  }

  test("The settings promise for a language only what there is") {
    assert(Abilities.of(Language.Scala).contains("debug") && !Abilities.of(Language.Scala).contains("no debugger"))
    assert(Abilities.of(Language.CSharp).contains("no debugger"))
    assert(Abilities.of(Language.Python).contains("debug"))
    assertEquals(Language.values.map(Abilities.of).count(_.isEmpty), 0)
  }

  test("A line without an end is cut, and the next one is read as usual") {
    def lines(text: String) = Lines.of(java.io.StringReader(text), 10).toVector
    assertEquals(lines("one\ntwo\r\nthree"), Vector("one", "two", "three"))
    assertEquals(lines("a" * 100000 + "\nnext\n"), Vector("a" * 10 + Lines.cut, "next"))
    assertEquals(lines("a\n\nb\n"), Vector("a", "", "b"))
    assertEquals(lines(""), Vector.empty)
  }

  test("Headers without end are not read without end") {
    assertEquals(
      ServerProcess.read(
        java.io.ByteArrayInputStream(("X: y\r\n" * 10000 + "Content-Length: 2\r\n\r\n{}").getBytes("UTF-8"))
      ),
      None
    )
  }

  test("A FastAPI file is started by uvicorn unless it starts itself") {
    val root = Files.createTempDirectory("fastapi")
    val file = root.resolve("main.py")
    def target(code: String) = PythonProgram.of(file, code, root).target
    assertEquals(target("app: FastAPI = FastAPI()\n"), "uvicorn")
    assertEquals(target("app = fastapi.FastAPI()  # not __main__\n"), "uvicorn")
    assertEquals(target("app = FastAPI()\nif __name__ == '__main__':\n    run()\n"), file.toString)
    Files.delete(root)
  }

class ProjectLimitsTest extends munit.FunSuite:
  test("Caches in hidden folders do not take the places of sources, and a large file can be opened") {
    val root = Files.createTempDirectory("walk")
    try
      Files.createDirectories(root.resolve(".venv/lib"))
      Files.writeString(root.resolve(".venv/lib/a.py"), "x = 1\n")
      Files.writeString(root.resolve(".env"), "A=1\n")
      Files.writeString(root.resolve("big.txt"), "line\n" * 400_000)
      Files.writeString(root.resolve("huge.txt"), "line\n" * 2_000_000)
      val project = Project.scan(root)
      assertEquals(project.files.map(_.name), Vector("big.txt", "huge.txt"))
      assertEquals(project.others, Vector(".env"))
      project.load(project.files.head)
      assertEquals(project.files.head.code.length, 2_000_000)
      intercept[IllegalArgumentException](project.peek(project.files.head))
      intercept[IllegalArgumentException](project.load(project.files(1)))
    finally
      scala.util.Using.resource(Files.walk(root))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(Files.delete(_))
      )
  }

class OutlineTest extends munit.FunSuite:
  test("The outline finds declarations and passes over endless lines") {
    assertEquals(Outline.of("A.java", "// x\nclass A {\n  record B() {}\n}\n"), Vector("A" -> 1, "B" -> 2))
    assertEquals(Outline.of("a.ts", "export const run = () => 1\n" + "class X " * 1000 + "\n"), Vector("run" -> 0))
  }
