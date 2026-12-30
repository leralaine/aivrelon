package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Every program aivrelon starts begins in Processes, and Processes.end takes the program's children with it. Every
  * thread and pool begins in Threads.
  */
class ProcessesTest extends munit.FunSuite:
  test("no program is started past Processes") {
    val files =
      Using.resource(Files.walk(Path.of("src")))(_.iterator().asScala.filter(_.toString.endsWith(".scala")).toVector)
    val past = files.filterNot(_.getFileName.toString == "Processes.scala").flatMap(file =>
      Files.readAllLines(file).asScala.zipWithIndex.collect {
        case (line, at)
            if "(?<![\\w.])ProcessBuilder\\(|Runtime\\.getRuntime\\(\\)\\.exec".r.findFirstIn(line).nonEmpty =>
          s"$file:${at + 1}"
      }
    )
    assertEquals(past, Vector.empty)
  }

  test("a program and the program it started end together") {
    assume(!PlatformTools.windows, "uses sh")
    val process = Processes.builder("sh", "-c", "sleep 30 & wait").start()
    val end = System.nanoTime() + 5_000_000_000L
    while process.descendants().count() == 0 && System.nanoTime() < end do Thread.sleep(20)
    val children = process.descendants().iterator.asScala.toVector
    assert(children.nonEmpty)
    Processes.end(process, 200)
    assert(process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
    // In a container without an init the stopped child stays a zombie that nobody collects, and Java calls it alive.
    def ended(child: ProcessHandle) =
      !child.isAlive ||
        scala.util.Try(Files.readString(Path.of(s"/proc/${child.pid}/stat"))).toOption
          .exists(stat => stat.substring(stat.lastIndexOf(')') + 1).trim.startsWith("Z"))
    val gone = System.nanoTime() + 5_000_000_000L
    while !children.forall(ended) && System.nanoTime() < gone do Thread.sleep(20)
    assert(children.forall(ended), children.map(child => child.pid -> child.info().command()).toString)
  }

  test("no thread or pool is made past Threads") {
    val files =
      Using.resource(Files.walk(Path.of("src")))(_.iterator().asScala.filter(_.toString.endsWith(".scala")).toVector)
    val past = files.filterNot(_.getFileName.toString == "Threads.scala").flatMap(file =>
      Files.readAllLines(file).asScala.zipWithIndex.collect {
        // Lines of code only: snippets for the person's own programs are in quotes.
        case (line, at)
            if !line.trim.startsWith("\"") &&
              "Thread\\.of(Virtual|Platform)|new Thread\\(|(?<![\\w.])Thread\\((r|work|run)\\b|Executors\\.new|parallelStream\\(|\\.parallel\\(\\)|ForkJoinPool".r.findFirstIn(
                line
              ).nonEmpty =>
          s"$file:${at + 1}"
      }
    )
    assertEquals(past, Vector.empty)
  }

  test("work side by side runs every item on the pool of Threads and throws the first error again") {
    val seen = java.util.concurrent.ConcurrentHashMap.newKeySet[String]()
    Threads.parallel(1 to 20)(_ => seen.add(Thread.currentThread.getName))
    assertEquals(seen.asScala.toSet, Set("aivrelon-cores"))
    val count = java.util.concurrent.atomic.AtomicInteger()
    val error = intercept[IllegalStateException](Threads.parallel(1 to 5)(item =>
      count.incrementAndGet()
      if item == 3 then throw IllegalStateException("three")
    ))
    assertEquals(error.getMessage, "three")
  }

  test("an empty command is refused before anything starts") {
    intercept[IllegalArgumentException](Processes.builder())
    intercept[IllegalArgumentException](Processes.builder(""))
  }
