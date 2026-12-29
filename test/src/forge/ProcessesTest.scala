package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Every program aivrelon starts begins in Processes, and Processes.end takes the program's children with it. */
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
    val gone = System.nanoTime() + 5_000_000_000L
    while children.exists(_.isAlive) && System.nanoTime() < gone do Thread.sleep(20)
    assert(children.forall(!_.isAlive))
  }

  test("an empty command is refused before anything starts") {
    intercept[IllegalArgumentException](Processes.builder())
    intercept[IllegalArgumentException](Processes.builder(""))
  }
