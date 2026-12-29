package forge

import java.nio.file.Files
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

class BrowserDebugTest extends munit.FunSuite:
  test("a script of a page stops at a line and shows its values") {
    assume(NodeDebug.browser.nonEmpty, "No browser with the V8 inspector is installed")
    val folder = Files.createTempDirectory("aivrelon-page").toRealPath()
    val page = Files.writeString(folder.resolve("index.html"), "<script src=\"app.js\"></script>")
    val script = Files.writeString(
      folder.resolve("app.js"),
      "function total(a) {\n  const doubled = a * 2;\n  console.log('total', doubled);\n}\nsetTimeout(() => total(21), 200);\n"
    )
    val events = LinkedBlockingQueue[DebugEvent]()
    val debugger = NodeDebug(
      Vector.empty,
      folder,
      Map(script -> Set(2)),
      false,
      events.put(_),
      page = Some(BrowserPage(page.toUri.toString, NodeDebug.browser.get, headless = true))
    )
    val output = StringBuilder()
    def next(): DebugEvent = events.poll(60, TimeUnit.SECONDS) match
      case DebugEvent.Output(text) => output ++= text + "\n"; next()
      case DebugEvent.Running      => next()
      case found                   => found
    try
      next() match
        case paused: DebugEvent.Paused =>
          assertEquals((paused.frames.head.file, paused.frames.head.line), (Some(script), 2))
          assertEquals(debugger.evaluate(Some(paused.frames.head.id), "doubled").get(20, TimeUnit.SECONDS).value, "42")
        case other => fail(s"not paused: $other $output")
      debugger.resume()
    finally debugger.stop()
  }

  test("a page stops at a line of the file that its script was built from") {
    assume(NodeDebug.browser.nonEmpty, "No browser with the V8 inspector is installed")
    val folder = Files.createTempDirectory("aivrelon-page").toRealPath()
    val page = Files.writeString(folder.resolve("index.html"), "<script src=\"app.js\"></script>")
    val written = Files.writeString(
      folder.resolve("app.ts"),
      "const answer: number = 41 + 1;\nsetTimeout(() => console.log(answer), 200);\n"
    )
    val map = java.util.Base64.getEncoder.encodeToString(
      """{"version":3,"sources":["app.ts"],"mappings":";AAAA;AACA"}""".getBytes("UTF-8")
    )
    Files.writeString(
      folder.resolve("app.js"),
      "// built\nconst answer = 41 + 1;\nsetTimeout(() => console.log(answer), 200);\n//# sourceMappingURL=data:application/json;base64," +
        map + "\n"
    )
    val events = LinkedBlockingQueue[DebugEvent]()
    val debugger = NodeDebug(
      Vector.empty,
      folder,
      Map(written -> Set(1)),
      false,
      events.put(_),
      page = Some(BrowserPage(page.toUri.toString, NodeDebug.browser.get, headless = true))
    )
    def next(): DebugEvent = events.poll(60, TimeUnit.SECONDS) match
      case DebugEvent.Output(_) | DebugEvent.Running => next()
      case found                                     => found
    try
      next() match
        case paused: DebugEvent.Paused =>
          assertEquals((paused.frames.head.file, paused.frames.head.line), (Some(written), 1))
        case other => fail(s"not paused: $other")
    finally debugger.stop()
  }

  test("an address of a server is matched to a file of the project") {
    val root = Files.createTempDirectory("aivrelon-served").toRealPath()
    Files.createDirectories(root.resolve("public/js"))
    val file = Files.writeString(root.resolve("public/js/app.js"), "1")
    assertEquals(NodeDebug.served(root, "http://localhost:3000/js/app.js?v=2"), Some(file))
    assertEquals(NodeDebug.served(root, "http://localhost:3000/../../etc/passwd"), None)
    val pattern = NodeDebug.pageAddress(root, file).r
    assert(pattern.findFirstIn("http://localhost:5173/js/app.js?v=1").nonEmpty)
    assert(pattern.findFirstIn("http://localhost:5173/other/app.js").isEmpty)
  }
