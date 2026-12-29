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
  * Only the steps listed here exist: a workflow cannot name a command to run, so reading one is safe.
  */
object Workflow:
  val kinds: Vector[String] = Vector("spec", "problems", "architecture", "tests", "approval", "report")

  case class Step(name: String, kind: String, after: Vector[String], retries: Int = 0)

  enum State:
    case Passed, Failed, Waiting, Skipped

  case class Outcome(step: Step, state: State, words: String)

  val example: String =
    "check: problems\narch: architecture\ntest: tests after check, arch\nok: approval after test\nreport: report after ok\n"

  private val line = """([\w-]+)\s*:\s*(\w+)(?:\s+after\s+([\w\-, ]+?))?(?:\s+retry\s+([0-9]))?""".r

  def parse(text: String): Either[String, Vector[Step]] =
    val rows = text.linesIterator.map(_.takeWhile(_ != '#').trim).zipWithIndex.filter(_._1.nonEmpty).toVector
    val read = rows.map {
      case (line(name, kind, after, retries), _) if kinds.contains(kind) =>
        Right(Step(
          name,
          kind,
          Option(after).toVector.flatMap(_.split(',').map(_.trim).filter(_.nonEmpty)),
          Option(retries).fold(0)(_.toInt)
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
      // A question to a person is asked one at a time, and tests are not run beside each other.
      val (alone, together) = column.partition(step => step.kind == "approval" || step.kind == "tests")
      val threads = together.map { step =>
        var found = Option.empty[Outcome]
        val thread = Thread.ofVirtual().start(() => found = Some(one(step)))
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
    job: Option[Jobs.Job] = None
  )(step: Step, before: Vector[Outcome]): (Option[Boolean], String) =
    step.kind match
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
            val wanted = Set(Language.Java, Language.Kotlin, Language.Python, Language.JavaScript, Language.TypeScript)
            found(Analyzer.find(texts.collect {
              case (file, text) if wanted(file.language) => Analyzer.Source(file.name, file.language, text)
            }))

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
    job: Option[Jobs.Job] = None
  ): Either[String, Vector[Outcome]] =
    parse(text).flatMap(steps =>
      if running.add(root) then Right(steps) else Left("A workflow of this project is still running")
    ).map { steps =>
      val stopped = () => job.exists(_.state == Jobs.State.Cancelled)
      try
        val outcomes = run(steps, perform(() => Project.scan(root), allowTests, approve, job), told, stopped)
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
