package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.util.Try

/** Steps of work with their order, written in a file of the project such as `workflows/release.workflow`:
  *
  * {{{
  * check: problems
  * arch: architecture
  * test: tests after check, arch
  * ok: approval after test
  * report: report after ok
  * }}}
  *
  * Only the steps listed here exist: a workflow cannot name a command to run, so reading one is safe. An `agent` step
  * gives its task in quotes to the assistant of the window, `fix: agent "make the failing test pass" after test`; what
  * it answers becomes a proposal, which changes nothing until a person accepts it.
  */
object Workflow:
  val kinds: Vector[String] = Vector("spec", "problems", "architecture", "tests", "approval", "agent", "report")

  case class Step(name: String, kind: String, after: Vector[String], retries: Int = 0, task: String = "")

  enum State:
    case Passed, Failed, Waiting, Skipped

  case class Outcome(step: Step, state: State, words: String)

  val example: String =
    "check: problems\narch: architecture\ntest: tests after check, arch\nok: approval after test\nreport: report after ok\n"

  private val line = """([\w-]+)\s*:\s*(\w+)(?:\s+"([^"]*)")?(?:\s+after\s+([\w\-, ]+?))?(?:\s+retry\s+([0-9]))?""".r

  def parse(text: String): Either[String, Vector[Step]] =
    val rows = text.linesIterator.map(_.takeWhile(_ != '#').trim).zipWithIndex.filter(_._1.nonEmpty).toVector
    val read = rows.map {
      case (line(_, "agent", task, _, _), at) if task == null || task.isBlank =>
        Left(s"Line ${at + 1}: an agent needs its task in quotes, as in fix: agent \"make the tests pass\"")
      case (line(name, kind, task, after, retries), _) if kinds.contains(kind) =>
        Right(Step(
          name,
          kind,
          Option(after).toVector.flatMap(_.split(',').map(_.trim).filter(_.nonEmpty)),
          Option(retries).fold(0)(_.toInt),
          Option(task).map(_.trim).getOrElse("")
        ))
      case (_, at) => Left(s"Line ${at + 1} is not \"name: kind after other\"; the kinds are ${kinds.mkString(", ")}")
    }
    read.collectFirst { case Left(problem) => Left(problem) }.getOrElse {
      val steps = read.collect { case Right(step) => step }
      val names = steps.map(_.name)
      if steps.isEmpty then Left("The workflow has no steps")
      else if names.distinct.size != names.size then Left("Two steps have one name")
      else
        steps.flatMap(step => step.after.filterNot(names.contains)).headOption match
          case Some(unknown) => Left("No step " + unknown)
          case None => if levels(steps).map(_.size).sum < steps.size then Left("Steps wait for each other in a circle")
            else Right(steps)
    }

  /** The line of a step, as `parse` reads it. */
  def written(step: Step): String =
    step.name + ": " + step.kind +
      Option.when(step.task.nonEmpty)(" \"" + step.task.replace("\"", "'") + "\"").getOrElse("") +
      Option.when(step.after.nonEmpty)(" after " + step.after.mkString(", ")).getOrElse("") +
      Option.when(step.retries > 0)(" retry " + step.retries).getOrElse("")

  /** Edits of the text that the drawn steps make. Only the lines of the steps concerned change, so comments and the
    * order of the other lines stay as they were written.
    */
  object Edit:
    private def rewrite(text: String, change: Step => Option[Step]): String =
      text.split("\n", -1).toVector.flatMap { row =>
        row.takeWhile(_ != '#').trim match
          case line(name, kind, task, after, retries) =>
            val step = Step(
              name,
              kind,
              Option(after).toVector.flatMap(_.split(',').map(_.trim).filter(_.nonEmpty)),
              Option(retries).fold(0)(_.toInt),
              Option(task).getOrElse("")
            )
            val comment = row.dropWhile(_ != '#')
            change(step).map(changed =>
              if changed == step then row else written(changed) + (if comment.isEmpty then "" else "  " + comment)
            )
          case _ => Some(row)
      }.mkString("\n")

    /** A new step of this kind, with a name that is not taken yet. */
    def add(text: String, kind: String, task: String = ""): String =
      val taken = parse(text).toOption.toVector.flatten.map(_.name).toSet ++
        text.linesIterator.flatMap(row => line.findPrefixMatchOf(row.trim).map(_.group(1))).toSet
      val name = Iterator.from(1).map(n => if n == 1 then kind else s"$kind$n").find(!taken(_)).get
      val step =
        Step(name, kind, Vector.empty, task = if kind == "agent" && task.isBlank then "describe the task" else task)
      text.stripSuffix("\n") + (if text.isBlank then "" else "\n") + written(step) + "\n"

    /** `later` waits for `first`. A link that would make a circle is not made. */
    def link(text: String, first: String, later: String): String =
      if first == later then text
      else
        val made = rewrite(
          text,
          step =>
            Some(if step.name == later && !step.after.contains(first) then step.copy(after = step.after :+ first)
            else step)
        )
        if parse(made).isLeft && parse(text).isRight then text else made

    def unlink(text: String, first: String, later: String): String =
      rewrite(
        text,
        step => Some(if step.name == later then step.copy(after = step.after.filterNot(_ == first)) else step)
      )

    /** The step goes, and so do the links of others to it. */
    def remove(text: String, name: String): String =
      rewrite(text, step => Option.when(step.name != name)(step.copy(after = step.after.filterNot(_ == name))))

  /** Steps in columns: each stands after everything it waits for. */
  def levels(steps: Vector[Step]): Vector[Vector[Step]] =
    var done = Set.empty[String]
    var left = steps
    var found = Vector.empty[Vector[Step]]
    while left.exists(_.after.forall(done)) do
      val (ready, later) = left.partition(_.after.forall(done))
      found :+= ready
      done ++= ready.map(_.name)
      left = later
    found

  /** Runs the steps. Those of one column run together; a step runs only when all it waits for have passed. `perform`
    * does a step and says whether it passed; None means that a person has not said yes yet.
    */
  def run(
    steps: Vector[Step],
    perform: (Step, Vector[Outcome]) => (Option[Boolean], String),
    told: Outcome => Unit = _ => (),
    stopped: () => Boolean = () => false
  ): Vector[Outcome] =
    levels(steps).foldLeft(Vector.empty[Outcome]) { (before, column) =>
      val passed = before.filter(_.state == State.Passed).map(_.step.name).toSet
      def one(step: Step): Outcome =
        val outcome =
          if stopped() then Outcome(step, State.Skipped, "stopped")
          else if !step.after.forall(passed) then Outcome(step, State.Skipped, "a step before it did not pass")
          else
            def attempt(left: Int): Outcome =
              val (result, words) =
                Try(perform(step, before)).fold(problem => Some(false) -> Problems.text(problem), identity)
              result match
                case Some(false) if left > 0 && !stopped() => attempt(left - 1)
                case Some(true)                            => Outcome(step, State.Passed, words)
                case Some(false)                           => Outcome(step, State.Failed, words)
                case None                                  => Outcome(step, State.Waiting, words)
            attempt(step.retries)
        told(outcome)
        outcome
      // A question to a person is asked one at a time, and tests and agents are not run beside each other.
      val (alone, together) = column.partition(step => Set("approval", "tests", "agent")(step.kind))
      val threads = together.map { step =>
        var found = Option.empty[Outcome]
        val thread = Threads.io(() => found = Some(one(step)))
        () => { thread.join(); found.get }
      }
      val results = threads.map(_.apply()) ++ alone.map(one)
      before ++ column.flatMap(step => results.find(_.step == step))
    }

  def report(outcomes: Vector[Outcome]): String =
    outcomes.map(one =>
      s"- ${one.step.name} (${one.step.kind}): ${one.state.toString.toLowerCase} — ${one.words}"
    ).mkString("# Workflow\n\n", "\n", "\n")

  private def found(problems: Vector[Diagnostic]): (Option[Boolean], String) =
    val errors = problems.filterNot(_.warning)
    Some(errors.isEmpty) ->
      (if errors.isEmpty then s"no errors, ${problems.size} warnings"
       else
         errors.take(3).map(one => s"${one.file.getOrElse("")}:${one.line}: ${one.message}").mkString(
           s"${errors.size} errors: ",
           "; ",
           ""
         ))

  /** What each kind of step does in a project. */
  def perform(
    project: () => Project,
    allowTests: Boolean,
    approve: (Step, Vector[Outcome]) => Option[Boolean],
    job: Option[Jobs.Job] = None,
    agent: Option[AiProvider] = None
  )(step: Step, before: Vector[Outcome]): (Option[Boolean], String) =
    step.kind match
      case "agent" =>
        agent.fold(Some(false) -> "no assistant is chosen here; run the workflow in the window") { provider =>
          ask(project(), step, provider, job)
        }
      case "approval" =>
        val said = approve(step, before)
        said -> said.fold("waits for a person")(yes => if yes then "approved" else "refused")
      case "report" =>
        OwnFiles.write(project().root, reportFile, report(before)).fold(
          problem => Some(false) -> problem,
          _ => Some(true) -> ("written to " + reportFile)
        )
      case "tests" =>
        if !allowTests then Some(false) -> "tests run the code of the project and were not allowed"
        else
          val (words, passed) = Battle.tests(project().root, job)
          Some(passed.contains(true)) -> words
      case kind =>
        val open = project()
        // What was not read may hold the errors, so it cannot be said that there are none.
        if open.truncated then
          return Some(false) -> "the project has more files than are read, so this cannot be checked"
        def texts = open.files.map(file => file -> open.peek(file))
        kind match
          case "architecture" =>
            if !Files.isRegularFile(open.root.resolve(Firewall.file)) then
              Some(false) -> ("the project has no " + Firewall.file)
            else found(Firewall.of(open.root, open.files, open.peek, open.truncated))
          case "spec" =>
            val requirements = texts.filter((file, _) => Specs.isRequirements(file.name))
            if requirements.isEmpty then Some(false) -> "no specs/<feature>/requirements.md"
            else found(requirements.flatMap((file, text) => Specs.problems(file.name, text)))
          case _ =>
            found(Analyzer.find(texts.collect {
              case (file, text) if Analyzer.reads(file.language) => Analyzer.Source(file.name, file.language, text)
            }))

  /** An agent step: the task goes to the assistant as in Battle, files it asks for are added twice at most, and its
    * answer becomes a proposal. Nothing of the project changes here.
    */
  private def ask(open: Project, step: Step, provider: AiProvider, job: Option[Jobs.Job]): (Option[Boolean], String) =
    val known = open.files.map(_.name)
    def stopped() = job.exists(_.state == Jobs.State.Cancelled)
    // What the answer is written against: each file as it went into a question, the others as they were at the start.
    val asked = System.currentTimeMillis()
    var shown = Map.empty[String, Option[String]]
    def text(file: String) = Try(Files.readString(open.root.resolve(file), java.nio.charset.StandardCharsets.UTF_8))
      .toOption
    // A file the assistant did not read has no text to tell a hand edit by: one saved meanwhile stops the answer.
    def movedSince(file: String) = !shown.contains(file) &&
      Try(Files.getLastModifiedTime(open.root.resolve(file)).toMillis > asked).getOrElse(false)
    def round(seen: Vector[String], read: Int, repaired: Int, why: Option[String]): (Option[Boolean], String) =
      if stopped() then Some(false) -> "stopped"
      else
        // Each round sends the files as they are then: the answer is written against the texts of its last round.
        seen.foreach(file => shown += file -> text(file))
        val request = provider.ask(
          Battle.prompt(open.root, step.task, seen, known, more = read < Battle.reads, repair = why, grouped = true)
        )
        // Stop and a closed window end the question too, not only the steps after it.
        job.foreach(_.onCancel(() => request.cancel()))
        val result = request.result.get(15, java.util.concurrent.TimeUnit.MINUTES)
        if stopped() then Some(false) -> "stopped"
        else if result.cancelled || result.timedOut || result.exitCode != 0 then
          Some(false) -> (provider.name + " did not answer: " + result.combinedOutput.takeRight(300))
        else
          Battle.reply(result.stdout, known) match
            case Battle.Reply.Read(more) if read < Battle.reads =>
              round((seen ++ more).distinct, read + 1, repaired, None)
            case Battle.Reply.Broken(problem) if repaired < Battle.repairs =>
              round(seen, read, repaired + 1, Some(problem))
            case Battle.Reply.Broken(problem) => Some(false) -> problem
            case Battle.Reply.Read(_)         => Some(false) -> "it asked for files again instead of answering"
            case Battle.Reply.Changes(answer) if answer.changes.exists((file, _) => movedSince(file)) =>
              Some(false) ->
                ("changed while the assistant was answering, so run the step again: " +
                  answer.changes.map(_._1).filter(movedSince).mkString(", "))
            case Battle.Reply.Changes(answer) =>
              // A file edited by hand while the assistant answered keeps the edit: the part that touches it is prepared
              // again at once, against the file as it is now (roadmap F7).
              ChangeGroups.propose(
                open.root,
                s"${answer.title} (workflow step ${step.name}, ${provider.name})",
                answer.changes,
                answer.groups,
                shown.filter((file, _) => answer.changes.exists(_._1 == file))
              ).fold(
                problem => Some(false) -> problem,
                split =>
                  val redone = split.groups.filter(_.conflict.nonEmpty).foldLeft(Right(split): Either[
                    String,
                    ChangeGroups.Split
                  ]) {
                    (done, group) =>
                      done.flatMap(now => ChangeGroups.prepareAgain(open.root, now.id, group.id, provider, job))
                  }
                  val files = split.parts.map(_.file).mkString(", ")
                  Some(true) ->
                    (s"proposed \"${answer.title}\": $files in ${split.groups.size} groups" +
                      (if split.groups.exists(_.conflict.nonEmpty) then
                         redone.fold(
                           problem => "; a part touched your edit and could not be prepared again: " + problem,
                           _ => "; a part touched your edit, so it was prepared again"
                         )
                       else "") + "; accept it in Proposals")
              )
    round(Vector.empty, 0, 0, None)

  val reportFile = ".aivrelon/flight/workflow.md"
  private val running = java.util.concurrent.ConcurrentHashMap.newKeySet[Path]()

  /** A whole workflow file of a project, written down in its journal. One at a time for a project; cancelling `job`
    * stops the tests that run and leaves out the steps not begun.
    */
  def execute(
    root: Path,
    text: String,
    allowTests: Boolean,
    approve: (Step, Vector[Outcome]) => Option[Boolean],
    told: Outcome => Unit = _ => (),
    job: Option[Jobs.Job] = None,
    agent: Option[AiProvider] = None
  ): Either[String, Vector[Outcome]] =
    parse(text).flatMap(steps =>
      if running.add(root) then Right(steps) else Left("A workflow of this project is still running")
    ).map { steps =>
      val stopped = () => job.exists(_.state == Jobs.State.Cancelled)
      try
        val outcomes = run(steps, perform(() => Project.scan(root), allowTests, approve, job, agent), told, stopped)
        FlightRecorder.record(
          root,
          "workflow",
          State.values.toVector.flatMap(state =>
            Some(outcomes.count(_.state == state)).filter(_ > 0).map(count => s"$count ${state.toString.toLowerCase}")
          ).mkString(", ")
        )
        outcomes
      finally
        running.remove(root)
        ()
    }

  def read(root: Path, name: String): Either[String, String] =
    Try {
      val file = root.resolve(name).toRealPath()
      require(file.startsWith(root.toRealPath()) && Files.size(file) <= 100_000)
      Files.readString(file, UTF_8)
    }.toEither.left.map(_ => "No workflow " + name)
