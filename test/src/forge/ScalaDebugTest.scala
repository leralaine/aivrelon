package forge

import java.nio.file.Files
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

class ScalaDebugTest extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.DurationInt(5).minutes

  test("a Scala program stops at a line and shows its values") {
    assume(PlatformTools.program(ScalaHome.name).nonEmpty, "Scala CLI is not installed")
    val folder = Files.createTempDirectory("aivrelon-scala").toRealPath()
    val code =
      "object Shop:\n  def main(args: Array[String]): Unit =\n    val price = 20\n    val total = price * 2\n    println(total)\n"
    val path = Files.writeString(folder.resolve("Shop.scala"), code)
    val file = SourceFile("Shop.scala", Language.Scala, code)
    val events = LinkedBlockingQueue[DebugEvent]()
    val output = StringBuilder()
    val debugger = JavaDebug(
      JavaProgram.of(file, path, folder, Vector(file -> path)),
      Vector(path),
      Map(path -> Set(4)),
      false,
      events.put(_)
    )
    def next(): DebugEvent = events.poll(120, TimeUnit.SECONDS) match
      case DebugEvent.Output(text) => output ++= text + "\n"; next()
      case DebugEvent.Running      => next()
      case found                   => found
    try
      next() match
        case paused: DebugEvent.Paused =>
          assertEquals(paused.frames.head.line, 4)
          assertEquals(debugger.evaluate(Some(paused.frames.head.id), "total").get(20, TimeUnit.SECONDS).value, "40")
        case other => fail(s"not paused: $other $output")
      debugger.resume()
      assertEquals(next(), DebugEvent.Ended(0), output.toString)
    finally debugger.stop()
  }

  test("a worksheet shows what every line gives") {
    assume(PlatformTools.program(ScalaHome.name).nonEmpty, "Scala CLI is not installed")
    val folder = Files.createTempDirectory("aivrelon-sheet").toRealPath()
    val path = Files.writeString(folder.resolve("w.sc"), "val x = 20 + 1\ndef twice(n: Int) = n * 2\ntwice(x)\n")
    val result = Worksheet.run(path, folder)
    assert(result.exists(text => text.contains("val x: Int = 21") && text.contains("= 42")), result.toString)
  }
