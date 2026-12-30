package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The parts of the main window run on the window's thread: work with the disk, waiting for a process and the compiler
  * belong beside it (`InBackground`, `Tasks`). The numbers are what there is today; they may only go down.
  */
class WindowRuleTest extends munit.FunSuite:
  private val allowed = Map(
    "IdeCodeNavigation.scala" -> 3,
    "IdeDownloads.scala" -> 3,
    "IdeFiles.scala" -> 6,
    "IdeMenus.scala" -> 1,
    "IdePlugins.scala" -> 1,
    "IdeProjects.scala" -> 3,
    "IdeRefactoring.scala" -> 1,
    "IdeViews.scala" -> 1,
    "IdeVoice.scala" -> 5
  )
  private val slow = raw"\bFiles\.|\.waitFor\(|JavaCode\.".r

  test("the parts of the window get no new slow work") {
    val sources = scala.util.Using.resource(Files.walk(Path.of("src/forge")))(_.iterator.asScala.toVector)
      .filter(_.getFileName.toString.matches("Ide.*\\.scala"))
    assert(sources.size > 10, "the sources are not where the test looks")
    val more = sources.flatMap { file =>
      val (name, count) = (file.getFileName.toString, slow.findAllIn(Files.readString(file)).size)
      Option.when(count > allowed.getOrElse(name, 0))(s"$name: $count instead of ${allowed.getOrElse(name, 0)}")
    }
    assert(more.isEmpty, "Move this work beside the window: " + more.mkString(", "))
  }

  test("every window and question is made through Ui, so it has the colours of the theme") {
    val sources = scala.util.Using.resource(Files.walk(Path.of("src/forge")))(_.iterator.asScala.toVector)
      .filter(file => file.toString.endsWith(".scala") && file.getFileName.toString != "Ui.scala")
    val made = raw"(?<![\w.])(new\s+)?(Alert|Stage|Dialog\[[^\]]*\]|TextInputDialog|ChoiceDialog\[[^\]]*\])\(".r
    val past = sources.flatMap(file =>
      Files.readAllLines(file).asScala.zipWithIndex.collect {
        case (line, at) if made.findFirstIn(line).nonEmpty && !line.trim.startsWith("\"") =>
          s"${file.getFileName}:${at + 1}"
      }
    )
    assertEquals(past, Vector.empty)
  }
