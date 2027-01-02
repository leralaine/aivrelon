package forge

import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** One task given to several assistants. Each answer is tried in a separate copy of the project, so that the answers
  * can be compared; the project itself changes only if the person accepts the proposal made of the chosen one.
  */
object Battle:
  /** `groups` are the groups by meaning the assistant named, if it was asked for them (`ChangeGroups`). */
  case class Answer(
    title: String,
    changes: Vector[(String, Option[String])],
    groups: Vector[ChangeGroups.Named] = Vector.empty
  )

  /** `added` and `removed` count lines; `tests` says what the run in the copy showed, "not run" when it was not
    * allowed.
    */
  case class Result(
    name: String,
    answer: Option[Answer],
    copy: Option[Path],
    added: Int,
    removed: Int,
    tests: String,
    passed: Option[Boolean],
    seconds: Long,
    problem: String,
    base: Map[String, Option[String]] = Map.empty,
    read: Int = 0,
    repaired: Int = 0
  ):
    /** What is written into the journal: what an assistant's program printed may hold the question and the answer. */
    def journal: String = if answer.isEmpty || problem.nonEmpty then s"$name: no answer that could be used" else summary
    def summary: String =
      if answer.isEmpty || problem.nonEmpty then s"$name: $problem"
      else
        val asked = (if read > 0 then Vector(s"read $read more files") else Vector.empty) ++
          (if repaired > 0 then Vector("repaired its answer") else Vector.empty)
        s"$name: ${answer.get.changes.size} files, +$added −$removed, tests: $tests, ${seconds}s" +
          (if asked.isEmpty then "" else ", " + asked.mkString(", "))

  private val mostContext = 200_000

  /** Times an assistant may ask for more files, and times a broken answer goes back to it with the reason. */
  val reads = 2
  val repairs = 1
  private val mostAsked = 20

  /** The task with the files the person chose and those the assistant asked for. The assistant gets no tools, so it can
    * only answer: with the changes, or with the names of files it needs to see first. `repair` says what was wrong with
    * its last answer.
    */
  def prompt(
    root: Path,
    task: String,
    files: Vector[String],
    all: Vector[String],
    more: Boolean = true,
    repair: Option[String] = None,
    grouped: Boolean = false
  ): String =
    var room = mostContext
    val shown = files.distinct.flatMap { name =>
      Try(Files.readString(root.resolve(name), UTF_8)).toOption.filter(_.length <= room).map { text =>
        room -= text.length
        s"--- $name\n$text"
      }
    }
    val asking =
      if more then
        s"""
           |If you must see other files of the project first, answer with only {"read": ["path/from/the/root", ...]}, at most $mostAsked files.""".stripMargin
      else ""
    val again = repair.fold("")(why => s"\n\nYour last answer could not be used: $why\nAnswer again, the whole answer.")
    s"""Do the task below in this project. Answer with JSON only, without other words:
       |{"title": "what was done", "changes": [{"file": "path/from/the/root", "content": "the whole new text of the file, or null to delete it"}]}$asking${
        if grouped then "\n" + ChangeGroups.instructions else ""
      }
       |
       |Task: $task$again
       |
       |Files of the project:
       |${all.take(500).mkString("\n")}
       |
       |${shown.mkString("\n")}""".stripMargin

  /** What an assistant said: the changes, files it wants to read first, or something that cannot be used. */
  enum Reply:
    case Changes(answer: Answer)
    case Read(files: Vector[String])
    case Broken(problem: String)

  /** Only files that the project has can be asked for: a name outside it is not read. */
  def reply(said: String, known: Vector[String]): Reply =
    val from = said.indexOf('{')
    val until = said.lastIndexOf('}')
    val read = Try {
      val json = JsonParser.parseString(said.substring(from, until + 1)).getAsJsonObject
      require(json.has("read") && !json.has("changes"))
      json.getAsJsonArray("read").asScala.toVector.map(_.getAsString)
    }.toOption
    read match
      case Some(names) =>
        val wanted = names.filter(known.contains).distinct.take(mostAsked)
        if wanted.isEmpty then
          Reply.Broken("None of the files it asked for is in the project: " + names.take(5).mkString(", "))
        else Reply.Read(wanted)
      case None => parse(said).fold(Reply.Broken(_), Reply.Changes(_))

  /** The JSON of an answer, also when words or a code fence stand around it. */
  def parse(said: String): Either[String, Answer] =
    val from = said.indexOf('{')
    val until = said.lastIndexOf('}')
    Try {
      require(from >= 0 && until > from)
      val json = JsonParser.parseString(said.substring(from, until + 1)).getAsJsonObject
      val changes = json.getAsJsonArray("changes").asScala.toVector.map(_.getAsJsonObject).map { one =>
        require(one.has("content"))
        one.get("file").getAsString -> Option(one.get("content")).filterNot(_.isJsonNull).map(_.getAsString)
      }
      require(changes.nonEmpty)
      Answer(
        Option(json.get("title")).map(_.getAsString).getOrElse("Proposed changes"),
        changes,
        ChangeGroups.named(json)
      )
    }.toEither.left.map(_ => "The answer is not the changes that were asked for")

  private def lines(text: String) = if text.isEmpty then Vector.empty else text.linesIterator.toVector

  /** Lines that came and went, counted between the common start and end of each file. */
  def size(before: String, after: String): (Int, Int) =
    val (old, fresh) = (lines(before), lines(after))
    val head = old.zip(fresh).takeWhile(_ == _).size
    val tail = old.drop(head).reverse.zip(fresh.drop(head).reverse).takeWhile(_ == _).size
    (fresh.size - head - tail, old.size - head - tail)

  /** Runs the tests of a copy. Passed means that tests ran and none failed. */
  def tests(
    copy: Path,
    job: Option[Jobs.Job] = None,
    scope: Option[(RunScope.Scope, RunScope.Sandbox)] = None
  ): (String, Option[Boolean]) =
    AffectedTests.run(copy, None, job, scope).fold(
      problem => problem -> None,
      runs =>
        if job.exists(_.state == Jobs.State.Cancelled) then "tests stopped" -> None
        else verdict(runs.flatMap(_._1), runs.exists(_._2.exit != 0))
    )

  /** A skipped test proved nothing: it is counted apart, and a run of only skipped tests has not passed. */
  def verdict(found: Vector[TestResult], broke: Boolean): (String, Option[Boolean]) =
    val failed = found.count(_.state == TestState.Failed)
    val passed = found.count(_.state == TestState.Passed)
    val skipped = found.count(_.state == TestState.Skipped)
    if found.isEmpty || broke && failed == 0 then "the run broke" -> Some(false)
    else
      (s"$passed of ${found.size} passed" + (if skipped > 0 then s", $skipped skipped" else "")) ->
        Some(failed == 0 && passed > 0)

  /** Makes the answer in a copy of its own and, when allowed, runs the tests there. */
  def attempt(
    root: Path,
    name: String,
    said: Either[String, String],
    runTests: Boolean,
    seconds: Long,
    into: Path = Copies.usual,
    job: Option[Jobs.Job] = None
  ): Result =
    def failed(problem: String, answer: Option[Answer] = None) =
      Result(name, answer, None, 0, 0, "not run", None, seconds, problem)
    said.flatMap(parse).fold(
      failed(_),
      answer =>
        Copies.make(root, "battle-" + name, into).fold(
          failed(_, Some(answer)),
          copy =>
            ChangeSets.propose(copy, answer.title, answer.changes).flatMap { proposal =>
              val counted = proposal.changes.map(change =>
                size(Try(Files.readString(copy.resolve(change.file))).getOrElse(""), change.after.getOrElse(""))
              )
              ChangeSets.apply(copy, proposal.id).map(_ =>
                counted -> proposal.changes.map(change => change.file -> change.before).toMap
              )
            }.fold(
              problem => { Copies.delete(copy, into); failed(problem, Some(answer)) },
              (counted, base) =>
                val (words, passed) = if runTests then tests(copy, job) else "not run" -> None
                Result(
                  name,
                  Some(answer),
                  Some(copy),
                  counted.map(_._1).sum,
                  counted.map(_._2).sum,
                  words,
                  passed,
                  seconds,
                  "",
                  base
                )
            )
        )
    )

  /** The chosen answer as a proposal of the project: it waits to be read and accepted like any other. */
  def choose(root: Path, result: Result): Either[String, ChangeSets.Proposal] =
    result.answer.filter(_ => result.problem.isEmpty).toRight("This answer has no changes").flatMap { answer =>
      ChangeSets.propose(root, s"${answer.title} (${result.name})", answer.changes).flatMap { proposal =>
        // The files were changed since the answer was made: it would silently undo that work.
        val moved =
          proposal.changes.filter(change => result.base.get(change.file).exists(_ != change.before)).map(_.file)
        if moved.nonEmpty then
          ChangeSets.reject(root, proposal.id)
          Left("Changed since the assistants answered, so run the task again: " + moved.mkString(", "))
        else
          FlightRecorder.record(root, "battle", "chosen " + result.summary)
          Right(proposal)
      }
    }
