package forge

import munit.FunSuite
import java.nio.file.{Files, Path}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

class NodeDebugTest extends FunSuite:
  override def munitTimeout = scala.concurrent.duration.Duration(60, "s")
  test("a program stops at a breakpoint, shows its values, steps and goes on") {
    assume(PlatformTools.program("node").nonEmpty, "Node is not installed")
    // A space and letters of another alphabet are usual in the names of folders.
    val root = Files.createDirectory(Files.createTempDirectory("aivrelon-debug").toRealPath().resolve("мой проект"))
    Files.writeString(
      root.resolve("lib.ts"),
      "export function add(a: number, b: number): number {\n  const sum = a + b;\n  return sum;\n}\n"
    )
    val file = root.resolve("main.ts")
    Files.writeString(
      file,
      "import { add } from './lib.ts';\nconst user = { name: 'Ann', tags: ['x', 'y'] };\nconst total = add(2, 3);\nconst more = total + 1;\nconsole.log(user.name, total);\nthrow new Error('at the end');\n"
    )
    val events = LinkedBlockingQueue[DebugEvent]()
    val debug = NodeDebug(Vector(file.toString), root, Map(file -> Set(2)), true, events.add(_))
    val said = Vector.newBuilder[String]
    def paused(): (Vector[DebugFrame], String) =
      events.poll(20, TimeUnit.SECONDS) match
        case DebugEvent.Paused(frames, reason) => (frames, reason)
        case DebugEvent.Output(text)           => { said += text; paused() }
        case DebugEvent.Running                => paused()
        case other                             => fail(s"$other ${said.result()}")
    try
      val (first, _) = paused()
      assertEquals((first.head.file, first.head.line), (Some(file), 2))
      val values = first.head.scopes.flatMap((_, id) => debug.values(id).get(10, TimeUnit.SECONDS))
      val user = values.find(_.name == "user").getOrElse(fail(values.toString))
      val inside = debug.values(user.more.get).get(10, TimeUnit.SECONDS)
      assertEquals(inside.map(item => item.name -> item.value), Vector("name" -> "\"Ann\"", "tags" -> "Array(2)"))
      assertEquals(debug.evaluate(Some(first.head.id), "user.tags.length + 1").get(10, TimeUnit.SECONDS).value, "3")
      assertEquals(debug.evaluate(Some(first.head.id), "user.name = 'Ann'").get(10, TimeUnit.SECONDS).value, "\"Ann\"")
      assert(debug.evaluate(
        Some(first.head.id),
        "nothing.here"
      ).get(10, TimeUnit.SECONDS).value.contains("not defined"))
      debug.into()
      val (inner, _) = paused()
      assertEquals((inner.head.file, inner.head.name, inner.head.line), (Some(root.resolve("lib.ts")), "add", 1))
      debug.over()
      assertEquals(paused()._1.head.line, 2)
      debug.out()
      assertEquals(paused()._1.head.file, Some(file))
      debug.point(file, 4, on = true)
      debug.resume()
      assertEquals(paused()._1.head.line, 4)
      debug.point(file, 4, on = false)
      debug.resume()
      val (_, reason) = paused()
      assert(reason.contains("at the end"), reason)
      assert(said.result().contains("Ann 5"), said.result().toString)
      debug.resume()
      assertEquals(
        Iterator.continually(events.poll(20, TimeUnit.SECONDS)).takeWhile(_ != null).collectFirst {
          case DebugEvent.Ended(exit) => exit
        },
        Some(1)
      )
    finally debug.stop()
  }
  test("a breakpoint with a condition stops only when it holds") {
    assume(PlatformTools.program("node").nonEmpty, "Node is not installed")
    val root = Files.createTempDirectory("aivrelon-debug").toRealPath()
    val file = root.resolve("loop.js")
    Files.writeString(file, "for (let one = 0; one < 10; one++) {\n  console.log(one);\n}\n")
    val events = LinkedBlockingQueue[DebugEvent]()
    val debug = NodeDebug(
      Vector(file.toString),
      root,
      Map(file -> Set(1)),
      false,
      events.add(_),
      Map(file -> Map(1 -> "one === 7"))
    )
    def paused(): Vector[DebugFrame] = events.poll(20, TimeUnit.SECONDS) match
      case DebugEvent.Paused(frames, _)              => frames
      case DebugEvent.Output(_) | DebugEvent.Running => paused()
      case other                                     => fail(s"$other")
    try assertEquals(debug.evaluate(Some(paused().head.id), "one").get(10, TimeUnit.SECONDS).value, "7")
    finally debug.stop()
  }
  test("errors of the named kinds do not stop") {
    assume(PlatformTools.program("node").nonEmpty, "Node is not installed")
    val root = Files.createTempDirectory("aivrelon-debug").toRealPath()
    val file = root.resolve("throws.js")
    Files.writeString(file, "try { null.x; } catch {}\nthrow new RangeError('this one');\n")
    val events = LinkedBlockingQueue[DebugEvent]()
    val debug = NodeDebug(Vector(file.toString), root, Map.empty, true, events.add(_))
    debug.ignoreErrors(Set("TypeError"))
    def paused(): String = events.poll(20, TimeUnit.SECONDS) match
      case DebugEvent.Paused(_, reason)              => reason
      case DebugEvent.Output(_) | DebugEvent.Running => paused()
      case other                                     => fail(s"$other")
    try assert(paused().contains("RangeError"))
    finally debug.stop()
  }
  test("a breakpoint of a written file stops in the built one") {
    assume(PlatformTools.program("node").nonEmpty, "Node is not installed")
    val root = Files.createTempDirectory("aivrelon-debug").toRealPath()
    Files.createDirectory(root.resolve("dist"))
    val written = root.resolve("main.ts")
    Files.writeString(written, "const total: number = 2 + 3;\nconsole.log(total);\n")
    val built = root.resolve("dist/main.js")
    // The built text has one line more, so the lines differ.
    Files.writeString(built, "// built\nconst total = 2 + 3;\nconsole.log(total);\n//# sourceMappingURL=main.js.map\n")
    Files.writeString(
      root.resolve("dist/main.js.map"),
      """{"version":3,"sources":["../main.ts"],"mappings":";AAAA;AACA"}"""
    )
    val events = LinkedBlockingQueue[DebugEvent]()
    val debug = NodeDebug(Vector(built.toString), root, Map(written -> Set(1)), false, events.add(_))
    def paused(): DebugFrame = events.poll(20, TimeUnit.SECONDS) match
      case DebugEvent.Paused(frames, _)              => frames.head
      case DebugEvent.Output(_) | DebugEvent.Running => paused()
      case other                                     => fail(s"$other")
    try
      val first = paused()
      assertEquals((first.file, first.line), (Some(written), 1))
      assertEquals(debug.evaluate(Some(first.id), "total").get(10, TimeUnit.SECONDS).value, "5")
    finally debug.stop()
  }
  test("addresses are written like Node.js writes them") {
    assume(PlatformTools.program("node").nonEmpty, "Node is not installed")
    val file =
      Files.createTempDirectory("aivrelon-url").toRealPath().resolve("мой проект [id] ~é#1").resolve("a+b (1)&'%20.ts")
    val told = ToolRun(
      Vector("node", "-e", "console.log(require('node:url').pathToFileURL(process.argv[1]).href)", file.toString),
      file.getParent.getParent
    ).result().output.trim
    val pattern = NodeDebug.address(file).r
    assert(pattern.matches(told), pattern.regex + "\n" + told)
    assert(pattern.matches(told.replace("%5B", "[").replace("%5D", "]").replace("%7E", "~")) &&
      !pattern.matches(told + "x") && !NodeDebug.address(Path.of("/a.ts")).r.matches("file:///abts"))
  }
  test("commands that can be debugged") {
    assertEquals(NodeDebug.script("node --watch src/index.js -p 1"), Some(Vector("src/index.js", "-p", "1")))
    Vector("vite", "node --test", "node a.js && node b.js", "node --version").foreach(text =>
      assertEquals(NodeDebug.script(text), None, text)
    )
  }
  test("pieces of code fit the library and have valid fields") {
    val all = WebLibrary.values.toVector
    for
      runner <- TestRunner.values; name <- Vector("a.tsx", "a.js", "a.test.ts");
      item <- WebSnippets.of(all, runner, name) ++ all.flatMap(one => WebSnippets.of(Vector(one), runner, name))
    do
      val ready = SnippetText(item.insert, item.fields)
      assert(!ready.text.contains("$"), ready.text)
      assert(item.fields.forall(field => item.insert.contains("$" + field.name + "$")), item.label)
    assertEquals(WebSnippets.of(Vector(WebLibrary.React), TestRunner.Node, "App.tsx").head.detail, "React component")
  }
