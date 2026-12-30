package forge

import munit.FunSuite
import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters.*
import java.net.ServerSocket
import java.util.prefs.Preferences

final class LaunchTest extends FunSuite:
  private def waitUntil(p: => Boolean): Unit =
    val until = System.nanoTime() + 15000000000L
    while !p && System.nanoTime() < until do Thread.sleep(25)
    assert(p)
  private def check(body: (Supervisor,ConcurrentLinkedQueue[String]) => Unit): Unit =
    val events = ConcurrentLinkedQueue[String]()
    val runner = Supervisor((n,s,l) => { events.add(n + ":" + s + ":" + l); () })
    try body(runner,events)
    finally runner.close()

  test("Editor uses the current buffer, not a list of known runnable filenames") {
    assertEquals(DemoData.files.filter(EntryPoint.runnable).map(_.name).toSet,
      Set("main.swift","engine.cpp","Application.java","Pipeline.kt","server.go","main.rs"))
    val src = SourceFile("x.kt",Language.Kotlin,"// fun main() {}\nval message = \"fun main() {}\"")
    assert(!EntryPoint.runnable(src))
    src.code = "fun main(args: Array<String>) { println(args) }"
    assert(EntryPoint.runnable(src))
    assert(EntryPoint.runnable(SourceFile("x.py",Language.Python,"if __name__ == '__main__':\n    print(1)")))
  }

  test("Quoted argv stays intact and invalid configs fail before launch") {
    // On Windows a backslash separates folders, so it does not escape
    assertEquals(Service.arguments(""""/a b/tool" -u 'hi world' "" x\ y""").toList,List("/a b/tool","-u","hi world","") ++ (if PlatformTools.windows then List("x\\","y") else List("x y")))
    intercept[IllegalArgumentException](Service.arguments("foo 'a"))
    intercept[IllegalArgumentException](Service("X",sys.props("user.dir"),"abc",Gate.Port,"65536").plan)
  }

  test("Names, order and readiness survive saving") {
    val p = Preferences.userRoot().node("aivrelon-test-" + java.util.UUID.randomUUID())
    val rows = Gate.values.toVector.map(g => Service(g.title,sys.props("user.dir"),"echo 1",g,"1234",12,false))
    try
      ServiceStore.save(p,rows)
      assertEquals(ServiceStore.read(p),rows)
      ServiceStore.save(p,rows.reverse.tail)
      assertEquals(ServiceStore.read(p),rows.reverse.tail)
    finally p.removeNode()
  }

  test("No-wait overlaps live services, log barrier starts next only on match") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    check { (r,q) =>
      r.start(Vector(Service("first",sys.props("user.dir"),"/bin/sleep 20").plan,
        Service("second",sys.props("user.dir"),"python3 -u -c 'import time; time.sleep(.25); print(42); time.sleep(20)'",Gate.Output,"42").plan,
        Service("third",sys.props("user.dir"),"/bin/echo three",Gate.Success).plan))
      waitUntil(q.contains("third:Exit 0:"))
      assertEquals(r.active,Set("first","second"))
      assert(q.asScala.toList.indexOf("second::42") < q.asScala.toList.indexOf("third:Starting:"))
      r.stop("second")
      waitUntil(r.active == Set("first"))
      r.start(Vector(Service("fourth",sys.props("user.dir"),"/bin/sleep 20").plan))
      waitUntil(q.contains("fourth:Running:"))
      r.stopAll()
      waitUntil(r.active.isEmpty)
    }
  }

  test("Failed prerequisite skips remaining steps") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    check { (r,q) =>
      r.start(Vector(Service("one",sys.props("user.dir"),"/usr/bin/false",Gate.Success).plan,Service("two",sys.props("user.dir"),"/bin/echo not-run").plan))
      waitUntil(q.contains("two:Skipped:"))
      assert(!q.contains("two:Starting:"))
    }
  }

  test("Timeout terminates pending service and skips next") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    check { (r,q) =>
      r.start(Vector(Service("slow",sys.props("user.dir"),"/bin/sleep 20",Gate.Output,"ready",1).plan,Service("two",sys.props("user.dir"),"/bin/echo nope").plan))
      waitUntil(r.active.isEmpty)
      assert(q.asScala.exists(_.startsWith("slow:Timeout:")))
      assert(q.contains("two:Skipped:"))
    }
  }

  test("TCP readiness uses a newly opened local port") {
    assume(!PlatformTools.windows,"uses Unix paths or programs")
    val server = new ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))
    val port = server.getLocalPort
    val plan = Service("web",sys.props("user.dir"),s"python3 -u -m http.server $port --bind 127.0.0.1",Gate.Port,port.toString,10).plan
    try check { (r,q) =>
      r.start(Vector(plan))
      waitUntil(r.active.isEmpty)
      assert(q.asScala.exists(_.startsWith("web:Failed:")))
    } finally server.close()
    check { (r,q) =>
      r.start(Vector(plan,Service("next",sys.props("user.dir"),"/bin/echo ok").plan))
      waitUntil(q.contains("next::ok"))
      assert(q.contains("web:Ready:"))
      r.stopAll()
      waitUntil(r.active.isEmpty)
    }
  }

  test("Run reads edited source and returns real process output") {
    check { (r,q) =>
      val file = SourceFile("test.py",Language.Python,"if __name__ == '__main__':\n    print(6*7)")
      r.start(Vector(LaunchPlan.file(file)))
      waitUntil(q.contains("test.py:Exit 0:"))
      assert(q.contains("test.py::42"))
    }
  }


  test("A Java main with a package launches from the editor") {
    check { (r,q) =>
      val file = DemoData.files.find(_.name == "Application.java").get
      r.start(Vector(LaunchPlan.file(file)))
      waitUntil(r.active.isEmpty)
      assert(q.contains("Application.java::core online"),q.toString)
    }
  }

/** Long strings and a lone apostrophe once broke the reading of a file, on Windows first. */
class LongTextTest extends munit.FunSuite:
  test("a long file is read and coloured without running out of stack") {
    val long = "x = 1  # don't\n" + "y = 2\n" * 100000 + "s = '" + "a" * 100000 + "\\''\n"
    var failed = Option.empty[Throwable]
    // As small a stack as a thread has on Windows.
    val reading = Thread(null, () =>
      try
        EntryPoint.runnable(SourceFile("a.py", Language.Python, long))
        SyntaxHighlighter.compute("a.py", Language.Python, long)
      catch case error: (Exception | Error) => failed = Some(error), "small", 512 * 1024)
    reading.start()
    reading.join()
    assertEquals(failed.map(_.toString), None)
  }

  test("ready text is found when its line comes in pieces, and not across lines") {
    val gate = OutputGate("ready")
    assert(!gate.seen("server rea", ended = false))
    assert(gate.seen("dy on 8080", ended = true))
    val lines = OutputGate("ready")
    assert(!lines.seen("rea", ended = true))
    assert(!lines.seen("dy", ended = true))
    assert(OutputGate("ready").seen("all ready", ended = false))
  }
