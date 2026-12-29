package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success, Try, Using}

/** Features kept as plain files: `specs/<name>/requirements.md`, with requirements `R-N` and their criteria `AC-N.M`.
  */
object Specs:
  case class Criterion(requirement: Int, number: Int, text: String, line: Int):
    def id: String = s"AC-$requirement.$number"

  case class Requirement(number: Int, title: String, line: Int, criteria: Vector[Criterion]):
    def id: String = s"R-$number"

  case class Feature(name: String, file: Path, requirements: Vector[Requirement], problems: Vector[Diagnostic])

  private val heading = """##\s+R-(\d{1,6})\b[.:]?\s*(.*)""".r
  private val item = """\s*[-*]\s+(?:\[[ xX]\]\s+)?AC-(\d{1,6})\.(\d{1,6})\b[.:]?\s*(.*)""".r

  def isRequirements(name: String): Boolean = name.matches("(.*/)?specs/[^/]+/requirements\\.md")

  /** What the numbers of the open file have wrong; nothing for any other file. */
  def problems(name: String, text: String): Vector[Diagnostic] =
    if isRequirements(name) then parse(name, text)._2 else Vector.empty

  /** Every folder of `specs` that has requirements, by name. */
  def read(root: Path): Vector[Feature] =
    val specs = root.resolve("specs")
    if !Files.isDirectory(specs) then Vector.empty
    else
      val folders = Using.resource(Files.list(specs))(_.iterator.asScala.toVector).sortBy(_.getFileName.toString)
      folders.flatMap { folder =>
        val file = folder.resolve("requirements.md")
        if !Files.isRegularFile(file) then None
        else
          Try(Files.readString(file)) match
            case Success(text) =>
              val name = folder.getFileName.toString
              val (requirements, found) = parse(s"specs/$name/requirements.md", text)
              Some(Feature(name, file, requirements, found))
            case Failure(error) =>
              Problems.note("Specification " + file, error)
              None
      }

  def parse(file: String, text: String): (Vector[Requirement], Vector[Diagnostic]) =
    var requirements = Vector.empty[Requirement]
    var found = Vector.empty[Diagnostic]
    var fenced = false
    def problem(line: Int, message: String): Unit =
      found :+= Diagnostic(line, 1, message, "Change the number", None, "spec", warning = true, file = Some(file))
    text.linesIterator.zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      if row.trim.startsWith("```") then fenced = !fenced
      else if !fenced then
        row match
          case heading(number, title)    => requirements :+= Requirement(number.toInt, title.trim, line, Vector.empty)
          case item(major, minor, words) =>
            val criterion = Criterion(major.toInt, minor.toInt, words.trim, line)
            requirements.lastOption match
              case None       => problem(line, s"${criterion.id} is not under a requirement")
              case Some(last) =>
                if last.number != criterion.requirement then problem(line, s"${criterion.id} is under ${last.id}")
                requirements = requirements.init :+ last.copy(criteria = last.criteria :+ criterion)
          case _ => ()
    }
    numbers(requirements.map(r => r.number -> r.line), "R-", problem)
    requirements.flatMap(r => r.criteria.filter(_.requirement == r.number)).groupBy(
      _.requirement
    ).toVector.sortBy(_._1).foreach {
      (requirement, criteria) => numbers(criteria.map(c => c.number -> c.line), s"AC-$requirement.", problem)
    }
    (requirements, found.sortBy(_.line))

  /** A number used twice is reported where it comes again; a number left out, at the one after the gap. */
  private def numbers(used: Vector[(Int, Int)], prefix: String, problem: (Int, String) => Unit): Unit =
    used.groupBy(_._1).values.foreach(_.drop(1).foreach((number, line) =>
      problem(line, s"$prefix$number is used twice")
    ))
    val first = used.distinctBy(_._1).sortBy(_._1)
    (0 +: first.map(_._1)).zip(first).foreach { case (before, (number, line)) =>
      if number > before + 1 then problem(line, s"$prefix${before + 1} is missing")
    }
