package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

import SpecFormats.{Format, Found, FoundRequirement, Layout, Loss, Reading}

/** The Kiro adapter, without Kiro. Kiro is not open, so it follows its documents (kiro.dev/docs/specs, pages of 2026-11
  * and 2026-12) and the files it writes in public projects:
  *
  *   - a spec is `.kiro/specs/<feature>/` with `requirements.md`, `design.md` and `tasks.md` (a bugfix spec has
  *     `bugfix.md` instead of `requirements.md`); the rules are `.kiro/steering/` (its Markdown files);
  *   - `requirements.md` has `### Requirement N: Title` (or `### Requirement N`), a `**User Story:** ...` line and
  *     `#### Acceptance Criteria` numbered in EARS: `1. WHEN <event>, THE <system> SHALL ...`, `IF <condition>, THEN
  *     <system> SHALL ...`, `THE <system> SHALL ...`;
  *   - `bugfix.md` has `### Expected Behavior (Correct)` and `### Unchanged Behavior (Regression Prevention)` with
  *     lines `2.1 WHEN ... THEN the system SHALL ...`; the current behaviour is the defect, not a criterion.
  *
  * Each requirement is a requirement, each criterion a criterion. Its number in Kiro moves when one is put before it;
  * the identity of aivrelon does not.
  */
object Kiro extends SpecFormats.Adapter:
  val format: Format = Format.Kiro
  val stableKeys = false

  def present(root: Path): Boolean = Files.isDirectory(root.resolve(".kiro").resolve("specs"))

  private val requirement = """\s*###\s+Requirement\s+(\d+)\s*[:.-]?\s*(.*?)\s*""".r
  private val story = """\s*\*\*User Story:?\*\*:?\s*(.*\S)\s*""".r
  private val numbered = """\s*(\d+)\.\s+(.*\S)\s*""".r
  private val bugLine = """\s*(\d+\.\d+)\.?\s+(.*\S)\s*""".r

  private def specs(root: Path): Path = root.resolve(".kiro").resolve("specs")

  def read(root: Path): Vector[Reading] =
    SpecFormats.folders(specs(root)).flatMap { folder =>
      val name = folder.getFileName.toString
      Vector("requirements.md", "bugfix.md").find(f => Files.isRegularFile(folder.resolve(f))).flatMap(one =>
        val file = SpecFormats.relative(root, folder.resolve(one))
        SpecFormats.text(folder.resolve(one)).map(text =>
          if one == "bugfix.md" then parseBugfix(name, file, text) else parse(name, file, text)
        )
      )
    }

  /** An EARS criterion as Kiro writes it: the system SHALL, after WHEN, IF, WHILE or WHERE or on its own. */
  def ears(text: String): Boolean = text.matches("(?s).*\\bSHALL\\b.*")

  def parse(name: String, file: String, text: String): Reading =
    var requirements = Vector.empty[FoundRequirement]
    var problems = Vector.empty[Diagnostic]
    var losses = Vector.empty[Loss]
    var criteria = false
    var fenced = false
    text.split("\n", -1).toVector.map(_.stripSuffix("\r")).zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      if row.trim.startsWith("```") then fenced = !fenced
      else if !fenced then
        row match
          case requirement(number, title) =>
            criteria = false
            requirements :+= FoundRequirement(number, title, file, line, Vector.empty)
          case story(words) if requirements.nonEmpty && requirements.last.title.isEmpty =>
            requirements = requirements.init :+ requirements.last.copy(title = words)
          case _ if row.trim.matches("####\\s+Acceptance Criteria.*") => criteria = requirements.nonEmpty
          case _ if row.trim.startsWith("#")                          => criteria = false
          case numbered(number, words) if criteria                    =>
            val last = requirements.last
            requirements = requirements.init :+
              last.copy(criteria = last.criteria :+ Found(s"${last.key}.$number", words, words, file, line))
          case _ if criteria =>
            SpecFormats.goesOn(requirements, row, line).foreach(more => requirements = more)
          case _ => ()
    }
    requirements.flatMap(_.criteria).filterNot(c => ears(c.text)).foreach(c =>
      problems :+= SpecFormats.warning(file, c.line, s"${c.key} is not in EARS: it has no SHALL")
    )
    if requirements.isEmpty && text.trim.nonEmpty then
      losses :+= Loss(file, 1, "no \"### Requirement N\" heading, so nothing of it is read as a criterion")
    Reading(name, file, requirements, losses, problems)

  def parseBugfix(name: String, file: String, text: String): Reading =
    var requirements = Vector.empty[FoundRequirement]
    var losses = Vector.empty[Loss]
    var section = ""
    text.split("\n", -1).toVector.map(_.stripSuffix("\r")).zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      if row.trim.startsWith("### ") then
        val title = row.trim.stripPrefix("### ").trim
        section = title.toLowerCase
        if section.startsWith("expected") || section.startsWith("unchanged") then
          requirements :+= FoundRequirement(title.takeWhile(_ != '(').trim, title, file, line, Vector.empty)
      else
        row match
          case bugLine(number, _) if section.startsWith("current") =>
            losses :+= Loss(file, line, s"$number describes the defect, not a check")
          case bugLine(number, words)
              if requirements.nonEmpty && (section.startsWith("expected") || section.startsWith("unchanged")) =>
            requirements = requirements.init :+
              requirements.last.copy(criteria = requirements.last.criteria :+ Found(number, words, words, file, line))
          // A criterion may go on in indented lines, as in the requirements: they are part of what it checks.
          case _ if section.startsWith("expected") || section.startsWith("unchanged") =>
            SpecFormats.goesOn(requirements, row, line).foreach(more => requirements = more)
          case _ => ()
    }
    Reading(name, file, requirements, losses)

  def layout(root: Path, task: String): Layout =
    val folder = s".kiro/specs/${SpecFormats.folderName(task)}"
    val file = s"$folder/requirements.md"
    Layout(
      format,
      folder,
      Vector(file, s"$folder/design.md", s"$folder/tasks.md"),
      file,
      s"""The project keeps its requirements in Kiro specs and follows its steering. Write $file as Kiro does:
         |"# Requirements Document", "## Introduction", "## Requirements", then for each "### Requirement 1: Title", a
         |"**User Story:** As a ..., I want ..., so that ..." line and "#### Acceptance Criteria" numbered in EARS: "1. WHEN
         |<event>, THE <System> SHALL ...", "2. IF <condition>, THEN THE <System> SHALL ...". Write $folder/design.md
         |(overview, architecture, components, data, errors, testing) and $folder/tasks.md ("- [ ] 1. Title" with "  - [ ]
         |1.1 step" and "_Requirements: 1.1_"). $file is the one requirements document of the task.""".stripMargin,
      (_, texts) =>
        texts(file).map(parse(task, file, _)) match
          case None => Some("Write " + file)
          case Some(reading) if reading.requirements.isEmpty || reading.requirements.exists(_.criteria.isEmpty) =>
            Some(s"$file: every \"### Requirement N\" needs \"#### Acceptance Criteria\" with numbered criteria")
          case Some(reading) if reading.problems.nonEmpty =>
            Some(s"$file: " + reading.problems.take(5).map(p => s"line ${p.line}: ${p.message}").mkString("; "))
          case _ => None
    )

  def rewrite(root: Path, reading: Reading, found: Found, text: String, task: Option[String]): Either[String, Unit] =
    SpecFormats.replaceLine(
      root,
      found.file,
      found.line,
      line =>
        line match
          case bugLine(number, _) if found.key == number =>
            Some(line.substring(0, line.indexOf(number) + number.length) + " " + SpecFormats.oneLine(text))
          case numbered(number, _) if found.key.endsWith("." + number) =>
            Some(line.substring(0, line.indexOf(number + ".") + number.length + 1) + " " + SpecFormats.oneLine(text))
          case _ => None,
      found.span
    )

  override def rules(root: Path): Vector[(String, String)] =
    SpecFormats.folders(root.resolve(".kiro")).find(_.getFileName.toString == "steering").toVector.flatMap { folder =>
      scala.util.Using.resource(Files.list(folder))(_.iterator.asScala.toVector)
        .filter(p => p.getFileName.toString.endsWith(".md")).sortBy(_.getFileName.toString)
        .flatMap(p => SpecFormats.text(p).map(SpecFormats.relative(root, p) -> _))
    }
