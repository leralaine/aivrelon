package forge

import java.nio.file.{Files, Path}

import SpecFormats.{Format, Found, FoundRequirement, Layout, Loss, Reading}

/** The GitHub Spec Kit adapter, without the `specify` program. It follows the templates of Spec Kit 1.5.1 (tag v1.5.1,
  * `templates/spec-template.md`, `plan-template.md`, `tasks-template.md`, `scripts/bash/create-new-feature.sh`):
  *
  *   - a feature is `specs/<NNN>-<name>/` with `spec.md`, `plan.md` and `tasks.md`; NNN is the highest number in
  *     `specs/` plus one, with three digits at least;
  *   - `spec.md` has user stories `### User Story N - Title (Priority: Pn)` with numbered acceptance scenarios
  *     `1. **Given** ..., **When** ..., **Then** ...`, functional requirements `- **FR-001**: System MUST ...` and
  *     measurable outcomes `- **SC-001**: ...`; open questions are marked `[NEEDS CLARIFICATION: ...]`;
  *   - the constitution, the project's rules, is `.specify/memory/constitution.md`.
  *
  * Each user story is a requirement with its scenarios as criteria; the functional requirements and the measurable
  * outcomes are two requirements more. Edge cases and open questions are not criteria, and are named as such.
  */
object SpecKit extends SpecFormats.Adapter:
  val format: Format = Format.SpecKit
  val stableKeys = false

  def present(root: Path): Boolean = Files.isDirectory(root.resolve(".specify"))

  private val story = """\s*###\s+User Story\s+(\d+)\s*[-–—:]?\s*(.*?)\s*(\(Priority:[^)]*\))?\s*""".r
  private val scenario = """\s*(\d+)\.\s+(.*\S)\s*""".r
  private val item = """\s*[-*]\s+\*\*((?:FR|SC)-\d+)\*\*\s*:?\s*(.*\S)\s*""".r
  private val numbered = "^\\d{3,}-.+".r

  private def features(root: Path): Vector[Path] =
    SpecFormats.folders(root.resolve("specs")).filter(folder => Files.isRegularFile(folder.resolve("spec.md")))

  def read(root: Path): Vector[Reading] =
    features(root).flatMap { folder =>
      val file = SpecFormats.relative(root, folder.resolve("spec.md"))
      SpecFormats.text(folder.resolve("spec.md")).map(text => parse(folder.getFileName.toString, file, text))
    }

  def parse(name: String, file: String, text: String): Reading =
    var requirements = Vector.empty[FoundRequirement]
    var losses = Vector.empty[Loss]
    var problems = Vector.empty[Diagnostic]
    var sub = ""
    var fenced = false
    def add(key: String, title: String, line: Int) = requirements :+=
      FoundRequirement(key, title, file, line, Vector.empty)
    def criterion(key: String, words: String, line: Int) =
      requirements.lastOption.foreach(last =>
        requirements = requirements.init :+ last.copy(criteria = last.criteria :+ Found(key, words, words, file, line))
      )
    text.split("\n", -1).toVector.map(_.stripSuffix("\r")).zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      if row.trim.startsWith("```") then fenced = !fenced
      else if !fenced then
        if row.contains("[NEEDS CLARIFICATION") then
          losses :+= Loss(file, line, "an open question, not a criterion: " + row.trim.take(200))
        if row.trim.startsWith("## ") then sub = ""
        row match
          case story(number, title, _) =>
            sub = "story"
            add(s"User Story $number", title.trim, line)
          case _ if row.trim.startsWith("### ") =>
            sub = row.trim.stripPrefix("### ").trim.toLowerCase
            if sub.startsWith("functional requirements") then add("FR", "Functional requirements", line)
            else if sub.startsWith("measurable outcomes") then add("SC", "Measurable outcomes", line)
          case scenario(number, words) if sub == "story" && requirements.nonEmpty =>
            criterion(s"${requirements.last.key}/$number", words, line)
          case item(key, words) if key.startsWith("FR") || key.startsWith("SC") =>
            val group = key.take(2)
            if !requirements.lastOption.exists(_.key == group) then
              add(group, if group == "FR" then "Functional requirements" else "Measurable outcomes", line)
            criterion(key, words, line)
          case bullet if sub.startsWith("edge cases") && bullet.trim.startsWith("-") =>
            losses :+= Loss(file, line, "an edge case is a question, not a criterion: " + bullet.trim.take(200))
          case _ => SpecFormats.goesOn(requirements, row, line).foreach(more => requirements = more)
    }
    // The numbers FR-001 and SC-001 are names: one used twice is told.
    requirements.flatMap(_.criteria).filter(c => c.key.startsWith("FR-") || c.key.startsWith("SC-"))
      .groupBy(_.key).filter(_._2.size > 1).values.foreach(_.drop(1).foreach(c =>
        problems :+= SpecFormats.warning(file, c.line, s"${c.key} is used twice")
      ))
    Reading(name, file, requirements, losses, problems.sortBy(_.line))

  /** The folder of a task: `specs/<task>` when the task is numbered already, the numbered folder made for it earlier,
    * or a new one with the next number.
    */
  def folder(root: Path, branch: String): String =
    val task = SpecFormats.folderName(branch)
    val existing = SpecFormats.folders(root.resolve("specs")).map(_.getFileName.toString)
    if numbered.matches(task) then s"specs/$task"
    else
      existing.find(name => name.matches("\\d{3,}-" + java.util.regex.Pattern.quote(task))) match
        case Some(name) => s"specs/$name"
        case None       =>
          val highest = existing.flatMap(name => "^(\\d{3,})-".r.findFirstMatchIn(name).map(_.group(1).toLong))
            .maxOption.getOrElse(0L)
          f"specs/${highest + 1}%03d-$task"

  def layout(root: Path, task: String): Layout =
    val at = folder(root, task)
    val spec = s"$at/spec.md"
    Layout(
      format,
      at,
      Vector(spec, s"$at/plan.md", s"$at/tasks.md"),
      spec,
      s"""The project keeps its requirements in GitHub Spec Kit, and follows its constitution. This task is the feature
         |$at/. Write $spec as Spec Kit does: "# Feature Specification: Name", "## User Scenarios & Testing" with
         |"### User Story 1 - Title (Priority: P1)" and numbered "**Acceptance Scenarios**:" lines "1. **Given** ...,
         |**When** ..., **Then** ...", "## Requirements" with "### Functional Requirements" lines "- **FR-001**: System
         |MUST ...", and "## Success Criteria" with "### Measurable Outcomes" lines "- **SC-001**: ...". Mark what is open
         |with [NEEDS CLARIFICATION: ...]. Write $at/plan.md (the technical plan) and $at/tasks.md (lines "- [ ] T001 [P]
         |[US1] step with its file"). $spec is the one requirements document of the task.""".stripMargin,
      (_, texts) =>
        texts(spec).map(parse(task, spec, _)) match
          case None                                                             => Some("Write " + spec)
          case Some(reading) if reading.requirements.forall(_.criteria.isEmpty) =>
            Some(s"$spec has no acceptance scenario, FR-001 or SC-001: nothing could be checked")
          case Some(reading) if reading.problems.nonEmpty =>
            Some(s"$spec: " + reading.problems.take(5).map(p => s"line ${p.line}: ${p.message}").mkString("; "))
          case _ => None
    )

  def rewrite(root: Path, reading: Reading, found: Found, text: String, task: Option[String]): Either[String, Unit] =
    SpecFormats.replaceLine(
      root,
      found.file,
      found.line,
      line =>
        line match
          case item(key, _) if key == found.key =>
            Some(line.substring(0, line.indexOf("**" + key + "**") + key.length + 4) + ": " + SpecFormats.oneLine(text))
          case scenario(number, _) if found.key.endsWith("/" + number) =>
            Some(line.substring(0, line.indexOf(number + ".") + number.length + 1) + " " + SpecFormats.oneLine(text))
          case _ => None,
      found.span
    )

  override def rules(root: Path): Vector[(String, String)] =
    SpecFormats.text(root.resolve(".specify/memory/constitution.md")).map(".specify/memory/constitution.md" -> _)
      .toVector
