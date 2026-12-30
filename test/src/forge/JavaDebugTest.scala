package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import scala.collection.mutable

/** A real program is built, started and held at its lines. */
class JavaDebugTest extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private val program = """package shop;
    |import java.util.ArrayList;
    |public class Cart {
    |  record Item(String name, int price) {}
    |  static int total(ArrayList<Item> items) {
    |    int sum = 0;
    |    for (var item : items) sum += item.price();
    |    return sum;
    |  }
    |  public static void main(String[] args) {
    |    var items = new ArrayList<Item>();
    |    items.add(new Item("tea", 3));
    |    int[] counts = {7, 8};
    |    int result = total(items);
    |    System.out.println("total " + result);
    |    try { Integer.parseInt("x"); } catch (NumberFormatException ignored) {}
    |    throw new IllegalStateException("broken on purpose");
    |  }
    |}
    |""".stripMargin

  test("breakpoints, steps, values and errors of a Java program") {
    val root = Files.createTempDirectory("aivrelon-debugged-").toRealPath()
    val path = Files.createDirectory(root.resolve("shop")).resolve("Cart.java")
    Files.writeString(path, program)
    val file = SourceFile("shop/Cart.java", Language.Java, program)
    val events = LinkedBlockingQueue[DebugEvent]()
    val output = mutable.Buffer.empty[String]
    def next(): DebugEvent = events.poll(60, TimeUnit.SECONDS) match
      case null                    => fail("the program is silent: " + output.mkString("\n"))
      case DebugEvent.Output(text) => output += text; next()
      case DebugEvent.Running      => next()
      case other                   => other
    def stopped(): DebugEvent.Paused = next() match
      case paused: DebugEvent.Paused => paused
      case other                     => fail(s"$other: " + output.mkString("\n"))
    // Line 13 of the file is `int result = total(items);`, counted from 0.
    val debug = JavaDebug(
      JavaProgram.of(file, path, root, Vector(file -> path)),
      Vector(path),
      Map(path -> Set(13)),
      atErrors = true,
      events.put(_)
    )
    // A kind above the one thrown by parseInt is enough to pass it by.
    debug.ignoreErrors(Set("IllegalArgumentException"))
    try
      val first = stopped()
      assertEquals(first.frames.head.line, 13)
      assertEquals(first.frames.head.name, "Cart.main")
      assertEquals(first.frames.head.file, Some(path))
      def values(id: String) = debug.values(id).get(30, TimeUnit.SECONDS)
      val locals = values(first.frames.head.scopes.head._2)
      assertEquals(locals.map(_.name), Vector("args", "items", "counts"))
      val items = locals.find(_.name == "items").get
      assertEquals(items.value, "ArrayList · 1")
      assertEquals(
        values(values(items.more.get).head.more.get).map(found => found.name -> found.value),
        Vector("name" -> "\"tea\"", "price" -> "3")
      )
      def read(text: String) = debug.evaluate(Some(first.frames.head.id), text).get(30, TimeUnit.SECONDS).value
      assertEquals(read("counts[1]"), "8")
      assertEquals(read("counts.length"), "2")
      assertEquals(read("items[0].name"), "\"tea\"")
      assert(read("1 + 2").startsWith("Cannot be read here"))
      assertEquals(read("counts[1] = 9"), "9")
      assertEquals(read("counts[1]"), "9")
      assert(read("counts[1] = \"text\"").startsWith("Cannot be changed"))

      debug.into()
      assertEquals(stopped().frames.head.name, "Cart.total")
      debug.out()
      assertEquals(stopped().frames.head.name, "Cart.main")
      debug.over()
      assertEquals(stopped().frames.head.line, 14)
      // The error that is caught inside of the JDK does not stop; the thrown one of our line does.
      debug.resume()
      val found = stopped()
      assertEquals(found.reason, "java.lang.IllegalStateException: broken on purpose")
      assertEquals(found.frames.head.line, 16)
      debug.resume()
      next() match
        case DebugEvent.Ended(exit) => assertEquals(exit, 1)
        case other                  => fail(other.toString)
      assert(output.contains("total 3"), output)
    finally debug.stop()
  }

  test("a breakpoint with a condition stops only when it holds") {
    val code =
      "public class Loop {\n  public static void main(String[] args) {\n    for (int one = 0; one < 10; one++) {\n      System.out.println(one);\n    }\n  }\n}\n"
    val root = Files.createTempDirectory("aivrelon-debugged-").toRealPath()
    val path = root.resolve("Loop.java")
    Files.writeString(path, code)
    val file = SourceFile("Loop.java", Language.Java, code)
    val events = LinkedBlockingQueue[DebugEvent]()
    val debug = JavaDebug(
      JavaProgram.of(file, path, root, Vector(file -> path)),
      Vector(path),
      Map(path -> Set(3)),
      atErrors = false,
      events.put(_),
      Map(path -> Map(3 -> "one >= 7"))
    )
    def stopped(): DebugEvent.Paused = events.poll(60, TimeUnit.SECONDS) match
      case paused: DebugEvent.Paused                 => paused
      case DebugEvent.Output(_) | DebugEvent.Running => stopped()
      case other                                     => fail(s"not paused: $other")
    try assertEquals(debug.evaluate(Some(stopped().frames.head.id), "one").get(30, TimeUnit.SECONDS).value, "7")
    finally debug.stop()
  }

  test("conditions compare a value with a plain value") {
    val values = Map("count" -> "5", "name" -> "\"tea\"", "ready" -> "false", "gone" -> "null")
    def holds(text: String) = Condition.holds(text, values.get)
    assertEquals(holds("count > 3"), Right(true))
    assertEquals(holds("count != 5"), Right(false))
    assertEquals(holds("name == \"tea\""), Right(true))
    assertEquals(holds("!ready"), Right(true))
    assertEquals(holds("gone == null"), Right(true))
    assert(holds("missing == 1").isLeft && holds("count + 1 > 2").isLeft && holds("name > 1").isLeft)
  }
