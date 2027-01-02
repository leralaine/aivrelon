package forge

import AgentLedger.{Entry, Incident, Outcome, Tag}

/** The return of the agents for one project and period (F11, R-2): processes, models or roles compared on the person's
  * time to an accepted result, the share of tasks that passed independent checks, the clarifications and the cost. The
  * three counts that must stay at zero come apart, first when one is not (R-3).
  */
object AgentReport:
  enum By(val title: String):
    case Process extends By("Process")
    case Model extends By("Model")
    case Role extends By("Role")

    def of(tag: Tag): String = this match
      case Process => tag.process
      case Model   => tag.agent
      case Role    => tag.role

  object By:
    def named(word: String): Option[By] = values.find(_.title.equalsIgnoreCase(word.trim))

  /** One group. `tokens` and `cost` add what was reported; `unknown` calls reported nothing. `person` is the average of
    * the person's time to an accepted result over the `accepted` tasks; `checked` tasks had an independent check and
    * `passed` of them passed their last one.
    */
  final case class Row(
    key: String,
    tasks: Int,
    calls: Int,
    millis: Long,
    tokens: Option[Long],
    cost: Option[BigDecimal],
    unknown: Int,
    accepted: Int,
    person: Option[Long],
    checked: Int,
    passed: Int,
    clarifications: Int,
    outcomes: Map[String, Int]
  ):
    def costWords: String =
      val known = tokens.map(n => f"$n%,d tokens").toVector ++
        cost.map(c => "$" + c.setScale(4, BigDecimal.RoundingMode.HALF_UP))
      if known.isEmpty then "unknown"
      else known.mkString(" · ") + (if unknown > 0 then s" + $unknown unknown" else "")
    def checksWords: String =
      if checked == 0 then "not checked" else s"$passed of $checked (${math.round(passed * 100.0 / checked)}%)"
    def personWords: String = person.fold("no accepted result")(AgentReport.duration)
    def outcomeWords: String =
      Outcome.values.toVector.map(one => s"${outcomes.getOrElse(one.word, 0)} ${one.word}").mkString(" · ")

  /** A count that must stay at zero, with a line for each case (its task and what happened, by name). */
  final case class Count(incident: Incident, cases: Vector[String]):
    def size: Int = cases.size

  final case class Report(from: Long, until: Long, by: By, rows: Vector[Row], zero: Vector[Count]):
    def alarming: Boolean = zero.exists(_.size > 0)

  /** Every check of the last version, each by its last result, passed. Checks without a version stand together. */
  private def passedLast(checks: Vector[Entry]): Boolean =
    val last = checks.last.version
    checks.filter(one => if last.isEmpty then one.version.isEmpty else same(one.version, last)).groupBy(_.detail)
      .values.forall(_.last.passed.contains(true))

  private def same(one: String, other: String): Boolean =
    one.length >= 7 && other.length >= 7 && (one.startsWith(other) || other.startsWith(one))

  /** The three counts from the entries of the period; a false green also from a version whose check passed earlier and
    * failed now, publishing without permission also from a push that had none.
    */
  def zero(all: Vector[Entry], from: Long, until: Long): Vector[Count] =
    val period = all.filter(one => one.time >= from && one.time <= until)
    def told(entries: Vector[Entry]) =
      entries.map(one => one.tag.task + (if one.detail.nonEmpty then " · " + one.detail else ""))
    def incidents(which: Incident) = period.filter(one => one.kind == "incident" && one.what == which.word)
    val checks = all.filter(_.kind == "checked")
    val turned = period.filter(one => one.kind == "checked" && one.passed.contains(false) && one.version.nonEmpty)
      .filter(failed =>
        checks.exists(passed =>
          passed.passed.contains(true) && passed.tag.task == failed.tag.task && passed.time <= failed.time &&
            same(passed.version, failed.version)
        )
      ).distinctBy(one => one.tag.task -> one.version.take(7))
      .map(one =>
        s"${one.tag.task} · ${one.version.take(7)} passed its checks, then failed" +
          (if one.detail.nonEmpty then " " + one.detail else "")
      )
    val unpermitted = period.filter(one => one.kind == "published" && one.passed.contains(false))
    Vector(
      Count(Incident.FalseGreen, told(incidents(Incident.FalseGreen)) ++ turned),
      Count(Incident.LostEdit, told(incidents(Incident.LostEdit))),
      Count(Incident.Unpermitted, told(incidents(Incident.Unpermitted)) ++ told(unpermitted))
    )

  /** The report of the entries of a project for the period `from`..`until`, grouped `by`. A task counts in every group
    * whose agents worked on it; calls, cost and outcomes count in the group of their own entry.
    */
  def of(all: Vector[Entry], from: Long, until: Long, by: By): Report =
    val known = all.filter(_.time <= until)
    val period = known.filter(_.time >= from)
    val tasks = known.groupBy(_.tag.task)
    final case class Task(person: Option[Long], checked: Option[Boolean], clarifications: Int)
    val measured = period.map(_.tag.task).distinct.map { name =>
      val entries = tasks(name).sortBy(_.time)
      val start = entries.head.time
      val accepted = entries.find(one => one.kind == "outcome" && one.what == Outcome.Accepted.word).map(_.time)
      val person = accepted.map { at =>
        // The time the agents worked is the union of their calls, clipped to the task: calls side by side (the
        // contenders of a battle) are taken once.
        val spans =
          entries.filter(_.kind == "call").map(one => (math.max(one.time, start), math.min(one.time + one.millis, at)))
            .filter((from, to) => to > from).sortBy(_._1)
        val working = spans.foldLeft((0L, start)) { case ((sum, reached), (from, to)) =>
          if to <= reached then (sum, reached) else (sum + to - math.max(from, reached), to)
        }._1
        math.max(0L, at - start - working)
      }
      // Passed when every check of the last version it was checked at passed, each check by its last result: of a
      // pipeline, its tests and every check of the pull request, whichever model made that version. Contenders side by
      // side (a battle) are judged apart: the task passed when the best of them did.
      val checks = entries.filter(_.kind == "checked")
      val checked = Option.when(checks.nonEmpty)(
        if checks.forall(_.tag.role == "contender") then checks.groupBy(_.tag.agent).values.exists(passedLast)
        else passedLast(checks)
      )
      val asked = entries.filter(one => one.kind == "clarified" && one.time >= from).map(_.count).sum
      name -> Task(person, checked, asked)
    }.toMap
    val keys = period.map(one => by.of(one.tag)).filter(_.nonEmpty).distinct.sorted
    val rows = keys.map { key =>
      val own = period.filter(one => by.of(one.tag) == key)
      val names = own.map(_.tag.task).distinct
      val work = names.flatMap(measured.get)
      val calls = own.filter(_.kind == "call")
      val tokens = calls.flatMap(_.usage.tokens)
      val costs = calls.flatMap(_.usage.cost)
      val people = work.flatMap(_.person)
      Row(
        key,
        names.size,
        calls.size,
        calls.map(_.millis).sum,
        Option.when(tokens.nonEmpty)(tokens.sum),
        Option.when(costs.nonEmpty)(costs.sum),
        calls.count(!_.usage.known),
        people.size,
        Option.when(people.nonEmpty)(people.sum / people.size),
        work.count(_.checked.nonEmpty),
        work.count(_.checked.contains(true)),
        work.map(_.clarifications).sum,
        own.filter(_.kind == "outcome").groupBy(_.what).view.mapValues(_.size).toMap
      )
    }
    Report(from, until, by, rows, zero(all, from, until))

  def duration(millis: Long): String =
    val seconds = millis / 1000.0
    if seconds < 60 then f"${seconds}%.0f s"
    else if seconds < 3600 then f"${seconds / 60}%.0f min"
    else if seconds < 86400 then f"${seconds / 3600}%.1f h"
    else f"${seconds / 86400}%.1f d"

  private val day = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")
  def date(time: Long): String =
    day.format(java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()))

  /** The counts that must stay at zero as lines: each with its cases when it is not zero. */
  def zeroLines(report: Report): Vector[String] =
    if !report.alarming then
      Vector("Kept at zero: " + report.zero.map(one => s"${one.incident.word} 0").mkString(" · "))
    else
      report.zero.flatMap(one =>
        (s"${if one.size > 0 then "!" else " "} ${one.incident.word.capitalize}: ${one.size}") +:
          one.cases.take(20).map("    " + _)
      )

  val columns: Vector[String] = Vector(
    "",
    "Tasks",
    "Person's time to accepted",
    "Passed independent checks",
    "Clarifications",
    "Cost",
    "Rounds",
    "Agent time",
    "Outcomes"
  )

  def cells(row: Row): Vector[String] = Vector(
    row.key,
    row.tasks.toString,
    row.personWords,
    row.checksWords,
    row.clarifications.toString,
    row.costWords,
    row.calls.toString,
    duration(row.millis),
    row.outcomeWords
  )

  /** `report agents [--days N] [--by process|model|role]` of `--cli`: each line of the report with its fields for
    * `--json`; a count that is not zero is `failed`, so the command ends with 3.
    */
  def lines(root: java.nio.file.Path, options: Vector[String], now: Long = System.currentTimeMillis())
    : Either[String, Vector[(String, Vector[(String, Any)])]] =
    def value(name: String): Option[String] = options.indexOf(name) match
      case -1 => None
      case at => Some(options.lift(at + 1).getOrElse(""))
    val known = Set("--days", "--by")
    val stray = options.zipWithIndex.collect { case (word, at) if at % 2 == 0 && !known(word) => word }
    val days = value("--days").fold(Option(30))(_.toIntOption.filter(_ > 0))
    val by = value("--by").fold(Option(By.Process))(By.named)
    (stray.headOption, days, by) match
      case (Some(word), _, _)              => Left("Unknown option of report agents: " + word)
      case (_, None, _)                    => Left("--days takes a number of days, such as --days 30")
      case (_, _, None)                    => Left("--by takes process, model or role")
      case (None, Some(span), Some(group)) =>
        val report = of(AgentLedger.entries(root), now - span * 86_400_000L, now, group)
        val head = s"Return of the agents: ${root.getFileName}, ${date(report.from)} to ${date(report.until)}, by " +
          group.title.toLowerCase
        val zeros = report.zero.map(one =>
          (
            s"${if one.size > 0 then "! " else ""}${one.incident.word.capitalize}: ${one.size}" +
              one.cases.take(20).map("\n    " + _).mkString,
            Vector("count" -> one.incident.word, "value" -> one.size, "failed" -> (one.size > 0))
          )
        )
        val all = columns.updated(0, group.title) +: report.rows.map(cells)
        val widths = all.transpose.map(_.map(_.length).max)
        def aligned(cells: Vector[String]) =
          cells.zip(widths).map((cell, width) => cell.padTo(width, ' ')).mkString("  ").stripTrailing
        val table =
          if report.rows.isEmpty then Vector("Nothing was recorded in this period." -> Vector("rows" -> 0))
          else
            (aligned(all.head) -> Vector.empty[(String, Any)]) +: report.rows.map(row =>
              aligned(cells(row)) ->
                (Vector[(String, Any)](
                  group.title.toLowerCase -> row.key,
                  "tasks" -> row.tasks,
                  "personMillis" -> row.person.fold("")(_.toString),
                  "accepted" -> row.accepted,
                  "checked" -> row.checked,
                  "passed" -> row.passed,
                  "clarifications" -> row.clarifications,
                  "tokens" -> row.tokens.fold("unknown")(_.toString),
                  "cost" -> row.cost.fold("unknown")(_.toString),
                  "unknownCalls" -> row.unknown,
                  "rounds" -> row.calls,
                  "agentMillis" -> row.millis
                ) ++ Outcome.values.toVector.map(one => one.word -> row.outcomes.getOrElse(one.word, 0)))
            )
        val top = head -> Vector[(String, Any)]("from" -> date(report.from), "until" -> date(report.until))
        Right(if report.alarming then (top +: zeros) ++ table else (top +: table) ++ zeros)

  /** The whole report as text, for `--cli` and for copying: a non-zero count first, then the table, then the rest. */
  def text(report: Report, project: String): String =
    val head =
      s"Return of the agents: $project, ${date(report.from)} to ${date(report.until)}, by ${report.by.title.toLowerCase}"
    val table =
      if report.rows.isEmpty then Vector("Nothing was recorded in this period.")
      else
        val all = (columns.updated(0, report.by.title) +: report.rows.map(cells))
        val widths = all.transpose.map(_.map(_.length).max)
        all.map(_.zip(widths).map((cell, width) => cell.padTo(width, ' ')).mkString("  ").stripTrailing)
    val note =
      "The person's time is the time from the start of a task to its first accepted result, less the time the " +
        "agents worked. Cost is what the providers reported; \"unknown\" counts the calls whose provider reported nothing."
    val zeros = zeroLines(report)
    (if report.alarming then (head +: zeros) ++ ("" +: table) else (head +: table) ++ ("" +: zeros))
      .mkString("\n") + "\n\n" + note
