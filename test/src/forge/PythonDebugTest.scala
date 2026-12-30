package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

class PythonDebugTest extends munit.FunSuite:
  private def python = PlatformTools.program(PythonHome.name)

  private def project(files: (String, String)*): Path =
    val folder = Files.createTempDirectory("pydebug").toRealPath()
    files.foreach { (name, code) =>
      Files.createDirectories(folder.resolve(name).getParent)
      Files.writeString(folder.resolve(name), code)
    }
    folder

  private class Run(program: PythonProgram, root: Path, points: Map[Path, Set[Int]], errors: Boolean):
    private val events = LinkedBlockingQueue[DebugEvent]()
    val output = StringBuilder()
    val debugger = PythonDebug(program, root, points, errors, events.put(_))
    def next(): DebugEvent =
      val found = events.poll(20, TimeUnit.SECONDS)
      assert(found != null, "no event: " + output)
      found match
        case DebugEvent.Output(text) =>
          output ++= text + "\n"
          next()
        case DebugEvent.Running => next()
        case other              => other
    def paused(): DebugEvent.Paused = next() match
      case found: DebugEvent.Paused => found
      case other                    => fail(s"not paused: $other $output")
    def values(frame: DebugFrame) = debugger.values(frame.scopes.head._2).get(10, TimeUnit.SECONDS)
    def ask(frame: DebugFrame, text: String) = debugger.evaluate(Some(frame.id), text).get(10, TimeUnit.SECONDS).value

  test("A breakpoint with a condition stops only when it holds, and a broken condition says so") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project("loop.py" -> "for one in range(10):\n    print(one)\nlast = 1\n")
    val file = folder.resolve("loop.py")
    val events = LinkedBlockingQueue[DebugEvent]()
    val debugger = PythonDebug(
      PythonProgram.of(file, Files.readString(file), folder),
      folder,
      Map(file -> Set(1, 2)),
      false,
      events.put(_),
      Map(file -> Map(1 -> "one == 7", 2 -> "missing > 1"))
    )
    def paused(): DebugEvent.Paused = events.poll(20, TimeUnit.SECONDS) match
      case found: DebugEvent.Paused                  => found
      case DebugEvent.Output(_) | DebugEvent.Running => paused()
      case other                                     => fail(s"not paused: $other")
    try
      val first = paused()
      assertEquals((first.frames.head.line, first.reason), (1, ""))
      assertEquals(debugger.evaluate(Some(first.frames.head.id), "one").get(10, TimeUnit.SECONDS).value, "7")
      debugger.resume()
      val broken = paused()
      assert(broken.reason.startsWith("Condition failed: NameError"), broken.reason)
    finally debugger.stop()
  }

  test("A program stops at a line, steps, shows values and goes on") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project("shop.py" -> """def total(items):
                                        |    result = 0
                                        |    for one in items:
                                        |        result += one
                                        |    return result
                                        |
                                        |found = total([2, 3])
                                        |print("итого", found)
                                        |""".stripMargin)
    val file = folder.resolve("shop.py")
    val run = Run(PythonProgram.of(file, Files.readString(file), folder), folder, Map(file -> Set(6)), errors = false)
    try
      val first = run.paused()
      assertEquals(
        (first.frames.head.name, first.frames.head.line, first.frames.head.file),
        ("(top level)", 6, Some(file))
      )
      run.debugger.into()
      val inside = run.paused().frames
      assertEquals(inside.map(_.name), Vector("total", "(top level)"))
      assertEquals(inside.head.line, 1)
      run.debugger.over()
      val second = run.paused().frames.head
      assertEquals(second.line, 2)
      assertEquals(
        run.values(second).map(one => one.name -> one.value).toMap,
        Map("items" -> "list · 2", "result" -> "0")
      )
      assertEquals(run.ask(second, "sum(items) * 10"), "50")
      assert(run.ask(second, "nothing").startsWith("NameError"))
      run.debugger.out()
      assertEquals(run.paused().frames.head.line, 7)
      run.debugger.resume()
      assertEquals(run.next(), DebugEvent.Ended(0))
      assert(run.output.toString.contains("итого 5"), run.output.toString)
    finally run.debugger.stop()
  }

  test("A module of a package stops at its errors, also in another thread") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project(
      "app/__init__.py" -> "",
      "app/work.py" -> "def fail():\n    raise ValueError(\"no stock\")\n",
      "app/main.py" -> """import threading
                         |from app import work
                         |
                         |def job():
                         |    try:
                         |        work.fail()
                         |    except ValueError:
                         |        print("caught")
                         |
                         |if __name__ == "__main__":
                         |    thread = threading.Thread(target=job)
                         |    thread.start()
                         |    thread.join()
                         |""".stripMargin
    )
    val file = folder.resolve("app/main.py")
    val program = PythonProgram.of(file, Files.readString(file), folder)
    assertEquals((program.mode, program.target), ("module", "app.main"))
    val run = Run(program, folder, Map.empty, errors = true)
    try
      val stopped = run.paused()
      assertEquals(stopped.reason, "ValueError: no stock")
      assertEquals(stopped.frames.map(_.name), Vector("fail", "job"))
      run.debugger.resume()
      assertEquals(run.next(), DebugEvent.Ended(0))
      assert(run.output.toString.contains("caught"), run.output.toString)
    finally run.debugger.stop()
  }

  test("Stepping over an await stays in the same function") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project("waits.py" -> """import asyncio
                                         |
                                         |async def other():
                                         |    for _ in range(3):
                                         |        await asyncio.sleep(0.01)
                                         |
                                         |async def main():
                                         |    task = asyncio.create_task(other())
                                         |    await asyncio.sleep(0.05)
                                         |    done = 1
                                         |    await task
                                         |
                                         |asyncio.run(main())
                                         |""".stripMargin)
    val file = folder.resolve("waits.py")
    val run = Run(PythonProgram.of(file, Files.readString(file), folder), folder, Map(file -> Set(8)), errors = false)
    try
      assertEquals(run.paused().frames.head.line, 8)
      run.debugger.over()
      val after = run.paused().frames.head
      assertEquals((after.name, after.line), ("main", 9))
      run.debugger.resume()
      assertEquals(run.next(), DebugEvent.Ended(0))
    finally run.debugger.stop()
  }

  test("A FastAPI application without a start of its own is started by uvicorn") {
    val folder = project("app/__init__.py" -> "", "app/main.py" -> "from fastapi import FastAPI\nshop = FastAPI()\n")
    val program =
      PythonProgram.of(folder.resolve("app/main.py"), Files.readString(folder.resolve("app/main.py")), folder)
    assertEquals((program.target, program.arguments.head, program.folder), ("uvicorn", "app.main:shop", folder))
  }

  test("A value can be changed, and errors of a chosen kind go by") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project("set.py" -> """class Missing(Exception):
                                       |    pass
                                       |def count():
                                       |    number = 1
                                       |    try:
                                       |        raise Missing("not here")
                                       |    except Missing:
                                       |        pass
                                       |    print("number is", number)
                                       |count()
                                       |""".stripMargin)
    val file = folder.resolve("set.py")
    val run = Run(PythonProgram.of(file, Files.readString(file), folder), folder, Map(file -> Set(4)), errors = true)
    try
      run.debugger.ignoreErrors(Set("Missing"))
      val at = run.paused()
      assertEquals(run.ask(at.frames.head, "number = 41"), "Done")
      assertEquals(run.ask(at.frames.head, "number + 1"), "42")
      run.debugger.resume()
      assertEquals(run.next(), DebugEvent.Ended(0))
      assert(run.output.toString.contains("number is 41"), run.output.toString)
    finally run.debugger.stop()
  }

  test("A process that the program starts stops at a breakpoint too") {
    assume(python.nonEmpty, "Python is not installed")
    val folder = project(
      "worker.py" -> "def work(one):\n    doubled = one * 2\n    print(\"worker\", doubled)\n",
      "start.py" -> """import multiprocessing, subprocess, sys
                      |import worker
                      |if __name__ == "__main__":
                      |    one = multiprocessing.Process(target=worker.work, args=(21,))
                      |    one.start()
                      |    one.join()
                      |    subprocess.run([sys.executable, "-c", "import worker; worker.work(5)"])
                      |    print("end", one.exitcode)
                      |""".stripMargin
    )
    val file = folder.resolve("start.py")
    val worker = folder.resolve("worker.py")
    val run = Run(PythonProgram.of(file, Files.readString(file), folder), folder, Map(worker -> Set(2)), errors = false)
    try
      for expected <- Vector("42", "10") do
        val at = run.paused()
        assertEquals((at.frames.head.file, at.frames.head.line), (Some(worker), 2))
        assertEquals(run.ask(at.frames.head, "doubled"), expected)
        run.debugger.resume()
      assertEquals(run.next(), DebugEvent.Ended(0))
      assert(run.output.toString.contains("end 0"), run.output.toString)
    finally run.debugger.stop()
  }

  test("A file of tests is debugged through pytest") {
    val folder = project("test_shop.py" -> "def test_one():\n    assert 1\n")
    val file = folder.resolve("test_shop.py")
    val program = PythonProgram.of(file, Files.readString(file), folder)
    assertEquals((program.mode, program.target, program.arguments.head), ("module", "pytest", file.toString))
  }
