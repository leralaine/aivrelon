package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import java.time.LocalDate
import scala.util.Try

import SpecFormats.{Format, Found, FoundRequirement, Layout, Loss, Reading}

/** The OpenSpec adapter, without the `openspec` program. It follows the files of OpenSpec 2.5.0 (tag v2.5.0,
  * `schemas/spec-driven`, `src/core/specs-apply.ts`, `src/core/archive.ts`):
  *
  *   - the truth is `openspec/specs/<capability>/spec.md` (a capability may be a path, `identity/user-auth`):
  *     `## Purpose`, `## Requirements`, then `### Requirement: <name>` with its text and `#### Scenario: <name>` with
  *     `- **WHEN**`, `- **THEN**` steps;
  *   - a change is `openspec/changes/<change>/` with `proposal.md`, `tasks.md`, maybe `design.md`, and deltas
  *     `specs/<capability>/spec.md` with the sections `## ADDED|MODIFIED|REMOVED|RENAMED Requirements`;
  *   - archive applies the deltas in the order RENAMED, REMOVED, MODIFIED, ADDED, matching requirements by their
  *     trimmed name, and moves the change to `openspec/changes/archive/<YYYY-MM-DD>-<change>`.
  *
  * A capability is a feature; each scenario is a criterion. The Passport shows a capability as the active changes would
  * leave it, and a criterion of a change points into its delta, the one document edited for that task.
  */
object OpenSpec extends SpecFormats.Adapter:
  val format: Format = Format.OpenSpec
  val stableKeys = true

  def present(root: Path): Boolean =
    val top = root.resolve("openspec")
    Files.isDirectory(top.resolve("specs")) || Files.isDirectory(top.resolve("changes")) ||
    Files.isRegularFile(top.resolve("config.yaml")) || Files.isRegularFile(top.resolve("project.md"))

  case class Scenario(name: String, text: String, line: Int, from: Int, until: Int)

  /** A requirement block: its name, its lines (the heading first, without blank lines at the end), where it stands and
    * from which change it comes.
    */
  case class Block(name: String, lines: Vector[String], file: String, line: Int, origin: String = ""):
    /** Whether line `i` heads a scenario: a heading inside a fenced example is none. */
    private def scenarioAt(i: Int): Boolean = !fenced(i) && scenarioHead.matches(lines(i))
    private lazy val fenced: Vector[Boolean] = OpenSpec.lines(lines.mkString("\n")).map(_._2)

    def scenarios: Vector[Scenario] =
      val heads = lines.indices.filter(scenarioAt).toVector
      heads.zipWithIndex.map { (head, n) =>
        val end = heads.lift(n + 1).getOrElse(lines.size)
        val body = lines.slice(head + 1, end).map(_.trim).filter(_.nonEmpty)
        val scenarioHead(name) = lines(head): @unchecked
        Scenario(name.trim, body.mkString("\n"), line + head, head, end)
      }

    /** The words of the requirement before its first scenario. */
    def body: String =
      lines.indices.drop(1).takeWhile(i => !scenarioAt(i)).map(lines(_).trim).filter(_.nonEmpty).mkString(" ")
    def text: String = lines.mkString("\n")
    def renamed(to: String): Block =
      copy(
        name = to,
        lines = lines.updated(
          0,
          lines.head.replaceFirst(
            "(###\\s*Requirement:\\s*).*",
            "$1" + java.util.regex.Matcher.quoteReplacement(to)
          )
        )
      )

  /** A main spec: what stands before its requirements, the requirements, and what comes after them. */
  case class Spec(head: Vector[String], blocks: Vector[Block], tail: Vector[String]):
    def render: String =
      val top = head.reverse.dropWhile(_.isBlank).reverse.mkString("\n")
      val parts = Vector(top) ++ blocks.map(_.text) ++ Option.when(tail.exists(_.nonBlank))(
        tail.dropWhile(_.isBlank).reverse.dropWhile(_.isBlank).reverse.mkString("\n")
      )
      parts.mkString("\n\n") + "\n"

  case class Delta(
    file: String,
    purpose: String,
    added: Vector[Block],
    modified: Vector[Block],
    removed: Vector[(String, Int)],
    renamed: Vector[(String, String, Int)],
    losses: Vector[Loss]
  ):
    def empty: Boolean = added.isEmpty && modified.isEmpty && removed.isEmpty && renamed.isEmpty

  private val requirementHead = """\s*###\s*Requirement:\s*(.+?)\s*(?:#+\s*)?""".r
  private val scenarioHead = """\s*####\s*Scenario:\s*(.+?)\s*(?:#+\s*)?""".r
  private val deltaHead = """(?i)\s*##\s+(ADDED|MODIFIED|REMOVED|RENAMED)\s+Requirements\s*(?:#+\s*)?""".r
  private val sectionHead = """\s*##\s+(.*)""".r
  private val removedItem = """\s*[-*+]?\s*`?###\s*Requirement:\s*(.+?)`?\s*""".r
  private val fromItem = """\s*[-*+]?\s*FROM:\s*`?###\s*Requirement:\s*(.+?)`?\s*""".r
  private val toItem = """\s*[-*+]?\s*TO:\s*`?###\s*Requirement:\s*(.+?)`?\s*""".r

  /** The lines of a text, and for each whether it is inside a fenced block of code, where headings are no headings. */
  private def lines(text: String): Vector[(String, Boolean)] =
    var fenced = false
    text.split("\n", -1).toVector.map { line =>
      val fence = line.trim.startsWith("```") || line.trim.startsWith("~~~")
      val inside = fenced || fence
      if fence then fenced = !fenced
      line.stripSuffix("\r") -> inside
    }

  /** Requirement blocks of a run of lines that starts at line `first` (from 1). */
  private def blocks(rows: Vector[(String, Boolean)], first: Int, file: String, origin: String)
    : (Vector[String], Vector[Block]) =
    val heads = rows.indices.filter(i => !rows(i)._2 && requirementHead.matches(rows(i)._1)).toVector
    val before = rows.take(heads.headOption.getOrElse(rows.size)).map(_._1)
    val found = heads.zipWithIndex.map { (head, n) =>
      val end = heads.lift(n + 1).getOrElse(rows.size)
      val own = rows.slice(head, end).map(_._1).reverse.dropWhile(_.isBlank).reverse
      val requirementHead(name) = own.head: @unchecked
      Block(name.trim, own, file, first + head, origin)
    }
    (before, found)

  def parseSpec(file: String, text: String): Spec =
    val rows = lines(text)
    val start = rows.indexWhere((line, code) => !code && line.trim.matches("##\\s+Requirements\\s*"))
    if start < 0 then
      // Without the section, requirements are read wherever they stand.
      val (before, found) = blocks(rows, 1, file, "")
      Spec(before, found, Vector.empty)
    else
      val end = rows.indexWhere((line, code) => !code && sectionHead.matches(line), start + 1) match
        case -1 => rows.size
        case at => at
      val (before, found) = blocks(rows.slice(start + 1, end), start + 2, file, "")
      Spec(rows.take(start + 1).map(_._1) ++ before, found, rows.drop(end).map(_._1))

  def parseDelta(file: String, text: String, origin: String): Delta =
    val rows = lines(text)
    val heads = rows.indices.filter(i => !rows(i)._2 && sectionHead.matches(rows(i)._1)).toVector
    var (purpose, added, modified) = ("", Vector.empty[Block], Vector.empty[Block])
    var (removed, renamed, losses) =
      (Vector.empty[(String, Int)], Vector.empty[(String, String, Int)], Vector.empty[Loss])
    def stray(at: Int, what: String) = losses :+= Loss(file, at + 1, what)
    rows.take(heads.headOption.getOrElse(rows.size)).zipWithIndex.foreach { case ((line, _), at) =>
      if line.nonBlank && !line.trim.startsWith("# ") then stray(at, "text before the first section is not read")
    }
    heads.zipWithIndex.foreach { (head, n) =>
      val end = heads.lift(n + 1).getOrElse(rows.size)
      val part = rows.slice(head + 1, end)
      rows(head)._1 match
        case deltaHead(kind) =>
          kind.toUpperCase match
            case "ADDED" | "MODIFIED" =>
              val (before, found) = blocks(part, head + 2, file, origin)
              before.zipWithIndex.filter(_._1.nonBlank).foreach((_, at) =>
                stray(head + 1 + at, s"text under ${kind.toUpperCase} Requirements that is in no requirement")
              )
              if kind.equalsIgnoreCase("ADDED") then added ++= found else modified ++= found
            case "REMOVED" =>
              part.zipWithIndex.foreach { case ((line, code), at) =>
                line match
                  case removedItem(name) if !code => removed :+= name.trim -> (head + 2 + at)
                  case _                          => ()
              }
            case _ =>
              var from = Option.empty[(String, Int)]
              part.zipWithIndex.foreach { case ((line, code), at) =>
                if !code then
                  line match
                    case fromItem(name) =>
                      from.foreach((old, where) => stray(where - 1, s"FROM \"$old\" has no TO"))
                      from = Some(name.trim -> (head + 2 + at))
                    case toItem(name) =>
                      from match
                        case Some((old, where)) => renamed :+= (old, name.trim, where)
                        case None               => stray(head + 1 + at, s"TO \"${name.trim}\" has no FROM")
                      from = None
                    case _ => ()
              }
              from.foreach((old, where) => stray(where - 1, s"FROM \"$old\" has no TO"))
        case sectionHead(title) if title.trim.equalsIgnoreCase("Purpose") =>
          purpose = part.map(_._1).mkString("\n").trim
        case sectionHead(title) =>
          if part.exists(_._1.nonBlank) then
            stray(head, s"the section \"${title.trim}\" is not a delta and is not read")
    }
    Delta(file, purpose, added, modified, removed, renamed, losses)

  /** Applies a delta to a spec (None: it does not exist yet), as the archive of OpenSpec does. Right: the new spec and
    * the warnings; Left: why it cannot be applied, and then nothing of it is.
    */
  def applyDelta(capability: String, spec: Option[Spec], delta: Delta, change: String)
    : Either[Vector[String], (Spec, Vector[String])] =
    def trimmed(name: String) = name.trim
    def twice(names: Vector[String], section: String) =
      names.groupBy(identity).filter(_._2.size > 1).keys.toVector.sorted.map(name =>
        s"\"$name\" is named twice in $section"
      )
    val added = delta.added.map(b => trimmed(b.name))
    val modified = delta.modified.map(b => trimmed(b.name))
    val removed = delta.removed.map(r => trimmed(r._1))
    val from = delta.renamed.map(r => trimmed(r._1))
    val to = delta.renamed.map(r => trimmed(r._2))
    var errors = twice(added, "ADDED") ++ twice(modified, "MODIFIED") ++ twice(removed, "REMOVED") ++
      twice(from, "RENAMED FROM") ++ twice(to, "RENAMED TO")
    Vector("ADDED" -> added, "MODIFIED" -> modified, "REMOVED" -> removed).combinations(2).foreach {
      case Vector((a, x), (b, y)) => (x intersect y).foreach(name => errors :+= s"\"$name\" is in both $a and $b")
      case _                      => ()
    }
    from.intersect(removed).foreach(name => errors :+= s"\"$name\" is renamed and removed")
    from.intersect(modified).foreach(name =>
      errors :+= s"MODIFIED must name \"$name\" by its new name, as it is renamed"
    )
    to.intersect(added).foreach(name => errors :+= s"\"$name\" is both the new name of a rename and ADDED")
    if delta.empty then errors :+= "The delta has no ADDED, MODIFIED, REMOVED or RENAMED requirement"
    (delta.added ++ delta.modified).filter(_.scenarios.isEmpty).foreach(b =>
      errors :+= s"\"${b.name}\" has no \"#### Scenario:\""
    )
    var warnings = Vector.empty[String]
    spec match
      case None =>
        if delta.modified.nonEmpty || delta.renamed.nonEmpty then
          errors :+= s"$capability does not exist yet: only ADDED requirements are allowed for a new spec"
        if delta.removed.nonEmpty then warnings :+= s"$capability does not exist: REMOVED is left out"
      case Some(_) => ()
    if errors.nonEmpty then Left(errors)
    else
      val purpose =
        if delta.purpose.nonEmpty then delta.purpose
        else s"TBD - created by archiving change $change. Update Purpose after archive."
      val start = spec.getOrElse(Spec(
        s"# $capability Specification\n\n## Purpose\n\n$purpose\n\n## Requirements".split("\n", -1).toVector,
        Vector.empty,
        Vector.empty
      ))
      var now = start.blocks
      def has(name: String) = now.exists(b => trimmed(b.name) == name)
      delta.renamed.foreach { (old, fresh, _) =>
        (has(trimmed(old)), has(trimmed(fresh))) match
          case (true, false)  => now = now.map(b => if trimmed(b.name) == trimmed(old) then b.renamed(fresh) else b)
          case (false, true)  => () // Renamed already.
          case (false, false) => errors :+= s"RENAMED: \"$old\" is not in $capability"
          case (true, true)   => errors :+= s"RENAMED: \"$fresh\" is in $capability already"
      }
      delta.removed.foreach { (name, _) =>
        if has(trimmed(name)) then now = now.filterNot(b => trimmed(b.name) == trimmed(name))
        else warnings :+= s"REMOVED: \"$name\" is not in $capability, taken as removed already"
      }
      delta.modified.foreach { block =>
        now.find(b => trimmed(b.name) == trimmed(block.name)) match
          case None      => errors :+= s"MODIFIED: \"${block.name}\" is not in $capability"
          case Some(was) =>
            val lost = was.scenarios.map(_.name).diff(block.scenarios.map(_.name))
            if lost.nonEmpty then
              errors :+=
                s"MODIFIED: \"${block.name}\" leaves out the scenario " + lost.map("\"" + _ + "\"").mkString(", ")
            else now = now.map(b => if b eq was then block else b)
      }
      delta.added.foreach { block =>
        now.find(b => trimmed(b.name) == trimmed(block.name)) match
          case None                                                          => now :+= block
          case Some(was) if was.lines.map(_.trim) == block.lines.map(_.trim) => ()
          case Some(_) => errors :+= s"ADDED: \"${block.name}\" is in $capability already"
      }
      if errors.nonEmpty then Left(errors) else Right(start.copy(blocks = now) -> warnings)

  private def specs(root: Path): Path = root.resolve("openspec").resolve("specs")
  private def changes(root: Path): Path = root.resolve("openspec").resolve("changes")

  /** The `spec.md` files under a folder, by the path of their folder: the capability. */
  private def capabilities(top: Path): Vector[(String, Path)] =
    if !Files.isDirectory(top) then Vector.empty
    else
      scala.util.Using.resource(Files.walk(top, 8))(_.iterator.asScala.toVector)
        .filter(p => p.getFileName.toString == "spec.md" && Files.isRegularFile(p) && p.getParent != top)
        .map(p => top.relativize(p.getParent).toString.replace('\\', '/') -> p).sortBy(_._1)

  /** The active changes: the folders of `openspec/changes` but its archive. */
  def active(root: Path): Vector[String] =
    SpecFormats.folders(changes(root)).map(_.getFileName.toString).filter(_ != "archive")

  /** The deltas of a change, by capability. */
  def deltas(root: Path, change: String): Vector[(String, Delta)] =
    val folder = changes(root).resolve(change).resolve("specs")
    capabilities(folder).flatMap((capability, file) =>
      SpecFormats.text(file).map(text =>
        capability -> parseDelta(SpecFormats.relative(root, file), text, change)
      )
    )

  def read(root: Path): Vector[Reading] =
    val base = capabilities(specs(root)).flatMap((capability, file) =>
      SpecFormats.text(file).map(text => capability -> parseSpec(SpecFormats.relative(root, file), text))
    ).toMap
    val pending = active(root).flatMap(change => deltas(root, change).map((cap, delta) => (cap, change, delta)))
    (base.keySet ++ pending.map(_._1)).toVector.sorted.map { capability =>
      var spec = base.get(capability)
      var losses = Vector.empty[Loss]
      var renamed = Map.empty[String, String]
      var document = spec.flatMap(_.blocks.headOption.map(_.file)).getOrElse(s"openspec/specs/$capability/spec.md")
      var touched = Map.empty[String, String]
      pending.filter(_._1 == capability).foreach { (_, change, delta) =>
        losses ++= delta.losses
        val names = (delta.added ++ delta.modified).map(_.name.trim) ++ delta.removed.map(_._1.trim) ++
          delta.renamed.map(_._2.trim)
        names.flatMap(name => touched.get(name).map(name -> _)).foreach((name, other) =>
          losses :+= Loss(delta.file, 1, s"\"$name\" is changed by both $other and $change; shown as $change leaves it")
        )
        touched ++= names.map(_ -> change)
        applyDelta(capability, spec, delta, change) match
          case Right((next, _)) =>
            spec = Some(next)
            renamed ++= delta.renamed.map((from, to, _) => from.trim -> to.trim)
            document = delta.file
          case Left(errors) =>
            losses ++= errors.map(error => Loss(delta.file, 1, s"the change $change is not shown: $error"))
      }
      val blocks = spec.fold(Vector.empty[Block])(_.blocks)
      val problems = blocks.flatMap { b =>
        Option.when(!b.body.matches(".*\\b(SHALL|MUST)\\b.*"))(
          SpecFormats.warning(b.file, b.line, s"\"${b.name}\" has no SHALL or MUST")
        ) ++
          b.scenarios.filterNot(s => s.text.matches("(?s).*\\*\\*(WHEN|GIVEN)\\*\\*.*") && s.text.contains("**THEN**"))
            .map(s => SpecFormats.warning(b.file, s.line, s"The scenario \"${s.name}\" needs a WHEN and a THEN step"))
      }
      Reading(
        capability,
        document,
        blocks.map(b =>
          FoundRequirement(
            b.name,
            b.name,
            b.file,
            b.line,
            b.scenarios.map(s => Found(s.name, s.name, s.text, b.file, s.line, b.origin, context = b.body)),
            b.origin
          )
        ),
        losses,
        problems,
        renamed
      )
    }

  // ---- Writing ---------------------------------------------------------------------------------------------------------

  /** A requirement to write: its name, its words (with SHALL or MUST), and its scenarios with their steps. */
  case class Draft(name: String, text: String, scenarios: Vector[(String, Vector[String])]):
    def lines: Vector[String] =
      Vector(s"### Requirement: $name", text.trim) ++ scenarios.flatMap((title, steps) =>
        Vector("", s"#### Scenario: $title") ++
          steps.map(step => if step.trim.startsWith("-") then step.trim else "- " + step.trim)
      )

  case class DeltaDraft(
    capability: String,
    added: Vector[Draft] = Vector.empty,
    modified: Vector[Draft] = Vector.empty,
    removed: Vector[(String, String)] = Vector.empty,
    renamed: Vector[(String, String)] = Vector.empty,
    purpose: String = ""
  ):
    def render: String =
      val parts = Vector.newBuilder[String]
      parts += "# Spec Delta"
      if purpose.nonEmpty then parts += s"## Purpose\n\n${purpose.trim}"
      if added.nonEmpty then parts += ("## ADDED Requirements" +: added.map(_.lines.mkString("\n"))).mkString("\n\n")
      if modified.nonEmpty then
        parts += ("## MODIFIED Requirements" +: modified.map(_.lines.mkString("\n"))).mkString("\n\n")
      if removed.nonEmpty then
        parts +=
          ("## REMOVED Requirements" +: removed.map((name, reason) =>
            s"### Requirement: $name\n**Reason**: ${reason.trim}\n**Migration**: none"
          )).mkString("\n\n")
      if renamed.nonEmpty then
        parts +=
          ("## RENAMED Requirements" +: renamed.map((from, to) =>
            s"- FROM: `### Requirement: $from`\n- TO: `### Requirement: $to`"
          )).mkString("\n\n")
      parts.result().mkString("\n\n") + "\n"

  private def validName(name: String) = name.matches("[a-z0-9][a-z0-9._-]{0,99}") && !name.contains("..")
  private def validCapability(name: String) =
    name.split('/').forall(validName) && name.nonEmpty && !name.startsWith("/")

  /** Writes a change, as the propose step of OpenSpec leaves it: `proposal.md`, `tasks.md` and the deltas. */
  def writeChange(
    root: Path,
    change: String,
    why: String,
    what: String,
    tasks: Vector[String],
    deltas: Vector[DeltaDraft]
  )
    : Either[String, Vector[String]] =
    if !validName(change) || change == "archive" then Left("Not a name for an OpenSpec change: " + change)
    else if deltas.isEmpty then Left("A change needs at least one delta")
    else
      deltas.find(d => !validCapability(d.capability)) match
        case Some(bad) => Left("Not a name for a capability: " + bad.capability)
        case None      =>
          val folder = s"openspec/changes/$change"
          val capabilities = deltas.map(d => s"- `${d.capability}`: ${d.purpose.trim.take(200)}".trim)
          val proposal =
            s"""# Proposal
               |
               |## Why
               |
               |${why.trim}
               |
               |## What Changes
               |
               |${what.trim}
               |
               |## Capabilities
               |
               |${capabilities.mkString("\n")}
               |
               |## Impact
               |
               |The capabilities above.
               |""".stripMargin
          val steps = tasks.zipWithIndex.map((task, i) => s"- [ ] 1.${i + 1} ${task.trim}")
          val files = Vector(
            s"$folder/proposal.md" -> proposal,
            s"$folder/tasks.md" -> ("# Tasks\n\n## 1. Change\n\n" + steps.mkString("\n") + "\n")
          ) ++ deltas.map(d => s"$folder/specs/${d.capability}/spec.md" -> d.render)
          files.foldLeft(Right(()): Either[String, Unit])((done, file) =>
            done.flatMap(_ => SpecFormats.write(root, file._1, file._2))
          ).map(_ => files.map(_._1))

  /** The new steps of a scenario: written into the delta that holds it, or, for one of the main spec, into a MODIFIED
    * requirement of the change `task`, made when it is not there yet.
    */
  def rewrite(root: Path, reading: Reading, found: Found, text: String, task: Option[String]): Either[String, Unit] =
    val steps = text.split("\n").toVector.map(_.trim).filter(_.nonEmpty)
    def replaced(block: Block): Either[String, Block] =
      block.scenarios.find(_.name == found.key) match
        case None           => Left(s"No scenario \"${found.key}\" in \"${block.name}\"")
        case Some(scenario) =>
          val kept = block.lines.slice(scenario.from + 1, scenario.until)
          val blankAfter = kept.reverse.takeWhile(_.isBlank).size
          Right(block.copy(lines =
            block.lines.take(scenario.from + 1) ++ steps ++ kept.takeRight(blankAfter) ++
              block.lines.drop(scenario.until)
          ))
    val requirement = reading.requirements.find(_.criteria.contains(found)).map(_.key).getOrElse("")
    if found.origin.nonEmpty then
      // The scenario is in a delta: that delta is the one document of the task, and it is edited in place.
      for
        now <- SpecFormats.text(root.resolve(found.file)).toRight("Cannot read " + found.file)
        rows = now.split("\n", -1).toVector
        delta = parseDelta(found.file, now, found.origin)
        block <- (delta.added ++ delta.modified).find(
          _.name == requirement
        ).toRight(s"\"$requirement\" is not in ${found.file}")
        fresh <- replaced(block)
        from = block.line - 1
        _ <- SpecFormats.write(
          root,
          found.file,
          (rows.take(from) ++ fresh.lines ++ rows.drop(from + block.lines.size)).mkString("\n")
        )
      yield ()
    else
      for
        change <- task.filter(_.nonEmpty).toRight(
          "A requirement of OpenSpec is changed in a change: name the change (the task) that carries it"
        )
        _ <- if validName(change) && change != "archive" then Right(()) else Left("Not a name for a change: " + change)
        spec <-
          SpecFormats.text(root.resolve(found.file)).map(parseSpec(found.file, _)).toRight("Cannot read " + found.file)
        // A requirement an active change renames stands in the spec under its old name; it is written under the new.
        source = reading.renamed.collectFirst { case (from, to) if to.trim == requirement => from.trim }
          .getOrElse(requirement)
        block <- spec.blocks.find(_.name == source).toRight(s"\"$requirement\" is not in ${found.file}")
        changed <- replaced(block)
        fresh = if source == requirement then changed else changed.renamed(requirement)
        name = s"openspec/changes/$change/specs/${reading.name}/spec.md"
        // A delta that cannot be read is not missing: a new one would write over its other changes.
        now <- SpecFormats.contents(root.resolve(name)).left.map(problem =>
          s"$name cannot be read: ${Problems.text(problem)}"
        )
        _ <- now match
          case None =>
            val proposal = s"openspec/changes/$change/proposal.md"
            val made =
              if Files.exists(root.resolve(proposal)) then Right(())
              else
                SpecFormats.write(
                  root,
                  proposal,
                  s"# Proposal\n\n## Why\n\nThe scenario \"${found.key}\" of \"$requirement\" in ${reading.name} changes, as decided in aivrelon.\n\n## What Changes\n\n- MODIFIED \"$requirement\" in `${reading.name}`\n"
                )
            made.flatMap(_ =>
              SpecFormats.write(
                root,
                name,
                ("# Spec Delta" +: "" +: "## MODIFIED Requirements" +: "" +: fresh.lines).mkString("\n") + "\n"
              )
            )
          case Some(now) =>
            val delta = parseDelta(name, now, change)
            val rows = now.split("\n", -1).toVector
            delta.modified.find(_.name == requirement) match
              case Some(old) =>
                val updated = replaced(old)
                updated.flatMap(b =>
                  SpecFormats.write(
                    root,
                    name,
                    (rows.take(old.line - 1) ++ b.lines ++ rows.drop(old.line - 1 + old.lines.size)).mkString("\n")
                  )
                )
              case None =>
                val at =
                  rows.indexWhere(l => deltaHead.findFirstMatchIn(l).exists(_.group(1).equalsIgnoreCase("MODIFIED")))
                val text =
                  if at < 0 then now.stripTrailing + "\n\n## MODIFIED Requirements\n\n" + fresh.text + "\n"
                  else (rows.take(at + 1) ++ ("" +: fresh.lines :+ "") ++ rows.drop(at + 1)).mkString("\n")
                SpecFormats.write(root, name, text)
      yield ()

  /** Archives a change as OpenSpec does: every delta is applied to its spec, or none when one cannot be, and the folder
    * moves to `openspec/changes/archive/<date>-<change>`. Right: the files written and the warnings.
    */
  def archive(root: Path, change: String, today: LocalDate = LocalDate.now()): Either[String, Vector[String]] =
    val folder = changes(root).resolve(change)
    if !validName(change) || change == "archive" || !Files.isDirectory(folder) then Left("No active change " + change)
    else
      val all = deltas(root, change)
      val skip = SpecFormats.text(
        folder.resolve(".openspec.yaml")
      ).exists(_.linesIterator.exists(_.trim.matches("skip_specs:\\s*true")))
      // A spec or a delta that cannot be read is not missing: archiving without it would write over it or leave it out.
      val unreadable =
        (capabilities(folder.resolve("specs")).map(_._2) ++
          all.map((capability, _) => specs(root).resolve(capability).resolve("spec.md"))).flatMap(file =>
          SpecFormats.contents(file).left.toOption.map(problem =>
            s"${SpecFormats.relative(root, file)} cannot be read: ${Problems.text(problem)}"
          )
        )
      if unreadable.nonEmpty then Left("Not archived:\n" + unreadable.mkString("\n"))
      else if all.isEmpty && !skip then Left(s"The change $change has no delta in specs/")
      else
        val results = all.map { (capability, delta) =>
          val file = specs(root).resolve(capability).resolve("spec.md")
          val now = SpecFormats.text(file).map(parseSpec(SpecFormats.relative(root, file), _))
          capability -> applyDelta(capability, now, delta, change).left.map(_.map(delta.file + ": " + _))
        }
        val errors = results.flatMap(_._2.left.toOption).flatten ++ all.flatMap(_._2.losses.map(_.said))
        val name = if change.matches("\\d{4}-\\d{2}-\\d{2}-.*") then change else s"$today-$change"
        val target = changes(root).resolve("archive").resolve(name)
        if errors.nonEmpty then Left("Not archived:\n" + errors.mkString("\n"))
        else if Files.exists(target) then Left("The archive has " + name + " already")
        else
          // The specs as they were, to put back when a later step fails: a half-applied change could not be applied
          // again (a rename and an add of the old name would find both names there).
          val files = results.collect { case (capability, Right((spec, _))) =>
            s"openspec/specs/$capability/spec.md" -> spec.render
          }
          val before = files.map((file, _) => file -> SpecFormats.text(root.resolve(file)))
          var written = Vector.empty[String]
          Try {
            Files.createDirectories(target.getParent)
            files.foreach { (file, text) =>
              SpecFormats.write(root, file, text).fold(problem => throw IllegalStateException(problem), identity)
              written :+= file
            }
            Files.move(folder, target)
            written ++ results.flatMap(_._2.toOption.toVector.flatMap(_._2)).map("warning: " + _)
          }.toEither.left.map { problem =>
            val undone = before.filter((file, _) => written.contains(file)).flatMap { (file, was) =>
              Try(was match
                case Some(text) =>
                  SpecFormats.write(root, file, text).fold(why => throw IllegalStateException(why), identity)
                case None => Files.deleteIfExists(root.resolve(file))).failed.toOption.map(failed =>
                s"$file could not be put back: ${Problems.text(failed)}"
              )
            }
            (("Not archived: " + Problems.text(problem)) +: undone).mkString("\n")
          }

  /** The name of the change of a task: OpenSpec names changes in lower case. */
  def changeName(task: String): String = SpecFormats.folderName(task).toLowerCase

  def layout(root: Path, branch: String): Layout =
    val task = changeName(branch)
    val folder = s"openspec/changes/$task"
    Layout(
      format,
      folder,
      Vector(s"$folder/proposal.md", s"$folder/tasks.md"),
      s"$folder/specs/<capability>/spec.md",
      s"""The project keeps its requirements in OpenSpec: the truth is openspec/specs/<capability>/spec.md, and this
         |task is the change $folder/. Write $folder/proposal.md ("## Why", "## What Changes", "## Capabilities",
         |"## Impact"), $folder/tasks.md ("## 1. Group" with "- [ ] 1.1 step" lines) and a delta
         |$folder/specs/<capability>/spec.md for each capability it touches, with the sections "## ADDED Requirements",
         |"## MODIFIED Requirements" (the whole requirement as it will be, every scenario kept), "## REMOVED
         |Requirements" ("### Requirement: Name" with "**Reason**:") and "## RENAMED Requirements" ("- FROM: `### Requirement:
         |Old`" then "- TO: `### Requirement: New`"). Each requirement is "### Requirement: Name", words with SHALL or
         |MUST, and at least one "#### Scenario: Name" with "- **WHEN** ..." and "- **THEN** ..." steps. These deltas are
         |the one requirements document of the task: do not write the requirements anywhere else.""".stripMargin,
      (names, texts) =>
        val deltaFiles = names.filter(n => n.startsWith(s"$folder/specs/") && n.endsWith("/spec.md")).distinct
        val proposal = texts(s"$folder/proposal.md").getOrElse("")
        if deltaFiles.isEmpty then Some(s"Write at least one delta $folder/specs/<capability>/spec.md")
        else if !proposal.linesIterator.exists(_.trim.matches("##\\s+Why\\s*")) ||
          !proposal.linesIterator.exists(_.trim.matches("##\\s+What Changes\\s*"))
        then Some(s"$folder/proposal.md needs the sections \"## Why\" and \"## What Changes\"")
        else
          val wrong = deltaFiles.flatMap { file =>
            val capability = file.stripPrefix(s"$folder/specs/").stripSuffix("/spec.md")
            if capability.isEmpty || capability == "spec.md" then
              Vector(s"$file: a delta belongs in specs/<capability>/spec.md")
            else
              val delta = parseDelta(file, texts(file).getOrElse(""), task)
              val spec =
                texts(s"openspec/specs/$capability/spec.md").map(parseSpec(s"openspec/specs/$capability/spec.md", _))
              delta.losses.map(_.said) ++
                applyDelta(capability, spec, delta, task).left.toOption.toVector.flatten
                  .map(file + ": " + _)
          }
          Option.when(wrong.nonEmpty)("The deltas cannot be archived as they are: " + wrong.take(8).mkString("; "))
    )

  override def rules(root: Path): Vector[(String, String)] =
    Vector("openspec/config.yaml", "openspec/project.md").flatMap(name =>
      SpecFormats.text(root.resolve(name)).map(name -> _)
    )

  extension (line: String) private def nonBlank: Boolean = !line.isBlank
