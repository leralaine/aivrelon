package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonElement, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{FileVisitResult, Files, LinkOption, Path, SimpleFileVisitor, StandardCopyOption}
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.{CompletableFuture, ConcurrentLinkedQueue}
import java.util.concurrent.atomic.AtomicBoolean
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Questions of design put to several assistants at once, each with its own stance, and decided by a judge. The
  * contestants answer apart, each from a read-only copy of its own, and never see one another. Every statement about
  * the code is a claim with a file, a line and the text of that line: the arena compares it with the file, the judge
  * rules on the rest, and a point of the verdict that rests on a false premise is not used. Nothing is built until the
  * person approves; a rejection runs the arena again with the reason in the brief.
  */
object Arena:
  /** `name` is also how the verdict says where a point comes from, so it is one short word. */
  case class Stance(name: String, words: String)

  val stances: Vector[Stance] = Vector(
    Stance("strict", "Correctness first: every case and every check, no shortcuts, even when that costs steps."),
    Stance(
      "flow",
      "The person's flow first: the fewest steps and interruptions, the way of working that feels natural."
    ),
    Stance("minimal", "The least that solves it: the smallest change, and no new idea unless nothing else works.")
  )

  /** `rejected` are the reasons the person gave for verdicts they did not approve, oldest first. */
  case class Brief(
    title: String,
    questions: Vector[String],
    files: Vector[String],
    stances: Vector[Stance],
    rejected: Vector[String] = Vector.empty
  ):
    def markdown: String =
      def list(items: Vector[String]) = items.map("- " + _).mkString("\n")
      (Vector(
        s"# $title",
        "## Questions\n" + list(questions.map(flat)),
        "## Files\n" + list(files),
        "## Stances\n" + list(stances.map(stance => s"${stance.name}: ${flat(stance.words)}".stripSuffix(": ")))
      ) ++ Option.when(rejected.nonEmpty)("## Rejected\n" + list(rejected.map(flat)))).mkString("\n\n") + "\n"

  object Brief:
    private val named = "[a-z][a-z0-9-]{0,23}"

    /** A brief as Markdown: a `# title`, and lists under `## Questions`, `## Files`, `## Stances` (`name: words`, or a
      * usual name alone) and `## Rejected`. Without stances the usual three are taken.
      */
    def parse(text: String): Either[String, Brief] =
      var title = ""
      var section = ""
      val items = scala.collection.mutable.LinkedHashMap.empty[String, Vector[String]]
      text.linesIterator.foreach { row =>
        val line = row.trim
        if line.startsWith("## ") then section = line.drop(3).trim.toLowerCase
        else if line.startsWith("# ") && title.isEmpty then title = line.drop(2).trim
        else
          """^(?:[-*]|\d+[.)])\s+(.*)$""".r.findFirstMatchIn(line).map(_.group(1).trim).filter(_.nonEmpty).foreach(
            item => items(section) = items.getOrElse(section, Vector.empty) :+ item
          )
      }
      def of(names: String*) = names.flatMap(items.get).headOption.getOrElse(Vector.empty)
      val questions = of("questions", "question")
      val stances = of("stances", "stance").map { item =>
        val (name, words) = item.indexOf(':') match
          case -1 => item -> ""
          case at => item.take(at) -> item.drop(at + 1)
        val key = name.trim.toLowerCase
        Stance(
          key,
          Option(words.trim).filter(_.nonEmpty).orElse(Arena.stances.find(_.name == key).map(_.words)).getOrElse("")
        )
      }
      val wrong = stances.map(_.name).filterNot(_.matches(named))
      val twice = stances.map(_.name).diff(stances.map(_.name).distinct)
      if questions.isEmpty then Left("The brief has no questions: list them under ## Questions")
      else if wrong.nonEmpty then
        Left("A stance is named with one short word of small letters: " + wrong.mkString(", "))
      else if twice.nonEmpty then Left("Each stance is named once: " + twice.distinct.mkString(", "))
      else
        Right(Brief(
          Option(title).filter(_.nonEmpty).getOrElse(flat(questions.head).take(80)),
          questions,
          of("files", "code").map(_.stripPrefix("`").stripSuffix("`")).distinct,
          if stances.isEmpty then Arena.stances else stances,
          of("rejected")
        ))

  /** Someone who answers: `name` is the stance, `provider` who speaks for it. */
  case class Contestant(stance: Stance, provider: String, ask: String => AiRequest):
    def name: String = stance.name

  /** The stances of the brief, each given to one of the providers in turn. */
  def contestants(brief: Brief, providers: Vector[(String, String => AiRequest)]): Vector[Contestant] =
    if providers.isEmpty then Vector.empty
    else
      brief.stances.zipWithIndex.map((stance, at) =>
        Contestant(stance, providers(at % providers.size)._1, providers(at % providers.size)._2)
      )

  /** A statement about the code: `id` is the contestant and the number, `strict.2`. */
  case class Claim(contestant: String, number: Int, file: String, line: Int, quote: String, says: String):
    def id: String = s"$contestant.$number"
    def where: String = s"$file:$line"

  enum Finding:
    case Holds, False, Unchecked

  case class Checked(claim: Claim, finding: Finding, why: String)

  case class Reply(question: Int, proposal: String, why: String)

  /** `problem` is why there is no answer that can be used; `read` counts the files it asked to see. */
  case class Answer(
    contestant: String,
    provider: String,
    replies: Vector[Reply],
    claims: Vector[Claim],
    problem: String = "",
    read: Int = 0
  ):
    def summary: String =
      if problem.nonEmpty then s"$contestant ($provider): $problem"
      else
        s"$contestant ($provider): ${replies.size} answers, ${claims.size} claims" +
          (if read > 0 then s", read $read more files" else "")

  /** One point of the verdict. `from` names the contestants, or `judge` for what none of them said; `pick` marks the
    * judge's choice where the answers left it open; `premises` are the claims it rests on.
    */
  case class Point(
    id: String,
    question: Int,
    text: String,
    why: String,
    from: Vector[String],
    pick: Boolean,
    premises: Vector[String],
    criteria: Vector[String],
    edited: Boolean = false
  )

  /** Points that can be built apart from the others: each becomes one task when the verdict is approved. */
  case class Part(title: String, points: Vector[String])

  /** `dropped` says which points of the judge were not used, and why. */
  case class Verdict(judge: String, points: Vector[Point], parts: Vector[Part], dropped: Vector[String])

  enum State:
    case Waiting, Approved, Rejected

  /** What the arena keeps: the brief, the answers, the checked claims and the verdict, all without secrets. */
  case class Record(
    id: String,
    time: Long,
    brief: Brief,
    answers: Vector[Answer],
    claims: Vector[Checked],
    verdict: Verdict,
    state: State = State.Waiting,
    reason: String = "",
    tasks: Vector[String] = Vector.empty
  ):
    def falsePremises: Vector[Checked] = claims.filter(_.finding == Finding.False)

  private def flat(text: String): String = text.linesIterator.map(_.trim).filter(_.nonEmpty).mkString(" ")

  // --- What the contestants are asked and what they say.

  private val mostContext = 200_000
  private val mostAsked = 20

  /** Files with the numbers of their lines, so that a claim can name the line it means. */
  private[forge] def shown(copy: Path, files: Vector[String]): Vector[String] =
    var room = mostContext
    files.distinct.flatMap { name =>
      Try(Files.readString(copy.resolve(name), UTF_8)).toOption.map(numbered).filter(_.length <= room).map { text =>
        room -= text.length
        s"--- $name\n$text"
      }
    }

  private def numbered(text: String): String =
    text.linesIterator.zipWithIndex.map((line, at) => s"${at + 1}| $line").mkString("\n")

  private def rejections(brief: Brief): String =
    if brief.rejected.isEmpty then ""
    else
      "\n\nThe person rejected earlier verdicts of this arena. Their reasons, which this answer must take into account:\n" +
        brief.rejected.map("- " + _).mkString("\n")

  private def questions(brief: Brief): String =
    brief.questions.zipWithIndex.map((question, at) => s"${at + 1}. $question").mkString("\n")

  def prompt(
    brief: Brief,
    stance: Stance,
    copy: Path,
    files: Vector[String],
    all: Vector[String],
    more: Boolean = true,
    repair: Option[String] = None
  ): String =
    val asking =
      if more then
        s"""
           |If you must see other files of the project first, answer with only {"read": ["path/from/the/root", ...]}, at most $mostAsked files.""".stripMargin
      else ""
    val again = repair.fold("")(why => s"\n\nYour last answer could not be used: $why\nAnswer again, the whole answer.")
    s"""You are a contestant of an arena: assistants with different stances answer the same questions, each on its own, and a judge decides.
       |Your stance is "${stance.name}": ${stance.words}
       |Answer every question from your stance. Answer with JSON only, without other words:
       |{"answers": [{"question": 1, "proposal": "what you propose", "why": "why it is right"}],
       | "claims": [{"file": "path/from/the/root", "line": 12, "quote": "the exact text of that line", "says": "what you state about the code there"}]}
       |Every statement about the existing code must be a claim with its file, the number of the line and the exact text of that line (without the number shown before it). The judge checks each claim against the code: one that does not hold is a false premise, and what rests on it is not used.$asking
       |
       |Arena: ${brief.title}${rejections(brief)}$again
       |
       |Questions:
       |${questions(brief)}
       |
       |Files of the project:
       |${all.take(500).mkString("\n")}
       |
       |${shown(copy, files).mkString("\n")}""".stripMargin

  enum Said:
    case Answered(replies: Vector[Reply], claims: Vector[Claim])
    case Read(files: Vector[String])
    case Broken(problem: String)

  private def json(said: String): Option[JsonObject] =
    val from = said.indexOf('{')
    val until = said.lastIndexOf('}')
    Option.when(from >= 0 && until > from)(Try(JsonParser.parseString(said.substring(from, until + 1))).toOption)
      .flatten.filter(_.isJsonObject).map(_.getAsJsonObject)

  private def text(one: JsonObject, name: String): String =
    Option(one.get(name)).filter(_.isJsonPrimitive).map(_.getAsString.trim).getOrElse("")
  private def number(one: JsonObject, name: String): Int =
    Option(one.get(name)).filter(_.isJsonPrimitive).flatMap(value => Try(value.getAsInt).toOption).getOrElse(0)
  private def objects(one: JsonObject, name: String): Vector[JsonObject] =
    Option(one.get(name)).filter(_.isJsonArray).map(_.getAsJsonArray.asScala.toVector).getOrElse(Vector.empty)
      .filter(_.isJsonObject).map(_.getAsJsonObject)
  private def texts(one: JsonObject, name: String): Vector[String] =
    Option(one.get(name)).filter(_.isJsonArray).map(_.getAsJsonArray.asScala.toVector).getOrElse(Vector.empty)
      .filter(_.isJsonPrimitive).map(_.getAsString.trim).filter(_.nonEmpty)

  /** What a contestant said: answers with claims, files it must see first, or something that cannot be used. */
  def said(answer: String, contestant: String, known: Vector[String], count: Int): Said =
    json(answer) match
      case None => Said.Broken("The answer is not the JSON that was asked for")
      case Some(found) if found.has("read") && !found.has("answers") =>
        val names = texts(found, "read")
        val wanted = names.filter(known.contains).distinct.take(mostAsked)
        if wanted.isEmpty then
          Said.Broken("None of the files it asked for is in the project: " + names.take(5).mkString(", "))
        else Said.Read(wanted)
      case Some(found) =>
        val replies =
          objects(found, "answers").map(one => Reply(number(one, "question"), text(one, "proposal"), text(one, "why")))
            .filter(reply => reply.question >= 1 && reply.question <= count && reply.proposal.nonEmpty)
        val claims = objects(found, "claims").zipWithIndex.map((one, at) =>
          Claim(
            contestant,
            at + 1,
            text(one, "file").stripPrefix("./"),
            number(one, "line"),
            text(one, "quote"),
            text(one, "says")
          )
        )
        if replies.isEmpty then Said.Broken("It answered none of the questions, numbered from 1")
        else Said.Answered(replies, claims)

  // --- The judge.

  private def spaced(text: String): String = text.trim.replaceAll("\\s+", " ")

  /** Compares a claim with the file it names. The quote may stand a few lines away, since lines are easily miscounted;
    * a claim that names no text of the line is left to the judge.
    */
  def check(copy: Path, claim: Claim, known: Set[String]): Checked =
    def wrong(why: String) = Checked(claim, Finding.False, why)
    if inside(copy, claim.file, known).isEmpty then wrong(s"${claim.file} is not a file of the project")
    else
      inside(copy, claim.file, known).flatMap(path =>
        Try(Files.readString(path, UTF_8).linesIterator.toVector).toOption
      ) match
        case None                                                     => wrong(s"${claim.file} cannot be read")
        case Some(lines) if claim.line < 1 || claim.line > lines.size =>
          wrong(s"${claim.file} has ${lines.size} lines, so there is no line ${claim.line}")
        case Some(_) if spaced(claim.quote).isEmpty => Checked(claim, Finding.Unchecked, "It names no text of the line")
        case Some(lines)                            =>
          val quote = spaced(claim.quote)
          val near = (claim.line - 3 to claim.line + 1).filter(at => at >= 0 && at < lines.size)
          near.find(at => spaced(lines(at)).contains(quote)) match
            case Some(at) =>
              Checked(claim, Finding.Holds, if at + 1 == claim.line then "" else s"The text is at line ${at + 1}")
            case None =>
              val elsewhere = lines.indexWhere(spaced(_).contains(quote))
              wrong(
                if elsewhere >= 0 then s"Line ${claim.line} does not say that; the text is at line ${elsewhere + 1}"
                else s"Line ${claim.line} says: ${spaced(lines(claim.line - 1)).take(200)}"
              )

  /** A file of the copy, only by a name of the project: an absolute name or one with `..` reads nothing. */
  private def inside(copy: Path, name: String, known: Set[String]): Option[Path] =
    Option.when(known(name))(copy.resolve(name).normalize).filter(path =>
      path.startsWith(copy.normalize) && !Files.isSymbolicLink(path)
    )

  /** The lines around the one a claim names, read only from a file of the project, never from a name it made up. */
  private def around(copy: Path, claim: Claim, known: Set[String]): String =
    inside(copy, claim.file, known).filter(_ => claim.line > 0)
      .flatMap(path => Try(Files.readString(path, UTF_8).linesIterator.toVector).toOption)
      .fold("") { lines =>
        (claim.line - 3 until claim.line + 2).filter(at => at >= 0 && at < lines.size)
          .map(at => s"    ${at + 1}| ${lines(at)}").mkString("\n")
      }

  def judgePrompt(
    brief: Brief,
    answers: Vector[Answer],
    checked: Vector[Checked],
    copy: Path,
    known: Set[String],
    repair: Option[String] = None
  ): String =
    val told = answers.filter(_.problem.isEmpty).map { answer =>
      s"### ${answer.contestant}\n" +
        answer.replies.map(reply => s"Question ${reply.question}: ${reply.proposal}\nWhy: ${reply.why}").mkString("\n")
    }
    val claims = checked.map { one =>
      val result = one.finding match
        case Finding.Holds     => "the quote is in the file"
        case Finding.False     => "FALSE: " + one.why
        case Finding.Unchecked => "not compared: " + one.why
      s"- ${one.claim.id} at ${one.claim.where}: ${one.claim.says} (quote: \"${one.claim.quote}\"; $result)\n${around(copy, one.claim, known)}"
    }
    val again = repair.fold("")(why => s"\n\nYour last verdict could not be used: $why\nWrite the whole verdict again.")
    s"""You are the judge of an arena: contestants with different stances answered the questions below, each on its own.
       |1. Check every factual claim against the code shown with it. A claim marked FALSE stays false. Rule on every other claim: does it hold?
       |2. For each question write what is proposed and why, taking the best of the answers. Name the contestants each point comes from ("from"), and the claims it rests on ("premises"). Rest a point only on claims that hold: a point on a false, unchecked or unknown claim is not used.
       |3. Where the answers leave a choice open, choose yourself and mark that point "pick": true.
       |4. Give each point the criteria that would show it done.
       |5. Group the points into parts that can be built independently of one another.
       |Answer with JSON only, without other words:
       |{"claims": [{"id": "strict.1", "holds": false, "why": "what the code says instead"}],
       | "points": [{"question": 1, "text": "what is proposed", "why": "why", "from": ["strict"], "premises": ["strict.1"], "pick": false, "criteria": ["what shows it done"]}],
       | "parts": [{"title": "a short title", "points": [1, 2]}]}
       |Points are numbered from 1 in the order you give them.$again
       |
       |Arena: ${brief.title}${rejections(brief)}
       |
       |Questions:
       |${questions(brief)}
       |
       |## Answers
       |${told.mkString("\n\n")}
       |
       |## Claims
       |${if claims.isEmpty then "(none)" else claims.mkString("\n")}""".stripMargin

  /** What the judge said: its rulings on claims, its points and parts (by the numbers of the points). */
  case class Judged(
    rulings: Map[String, (Boolean, String)],
    points: Vector[Point],
    parts: Vector[(String, Vector[Int])]
  )

  def judged(answer: String, count: Int): Either[String, Judged] =
    json(answer).toRight("The verdict is not the JSON that was asked for").flatMap { found =>
      val rulings = objects(found, "claims").flatMap(one =>
        Option(one.get("holds")).filter(_.isJsonPrimitive).flatMap(value => Try(value.getAsBoolean).toOption)
          .map(holds => text(one, "id") -> (holds, text(one, "why")))
      ).toMap
      val points = objects(found, "points").zipWithIndex.map((one, at) =>
        Point(
          s"P${at + 1}",
          number(one, "question"),
          text(one, "text"),
          text(one, "why"),
          texts(one, "from").map(_.toLowerCase),
          Option(one.get("pick")).exists(value => Try(value.getAsBoolean).getOrElse(false)),
          texts(one, "premises"),
          texts(one, "criteria")
        )
      )
      val parts = objects(found, "parts").map(one =>
        text(one, "title") -> Option(one.get("points")).filter(_.isJsonArray).map(_.getAsJsonArray.asScala.toVector)
          .getOrElse(Vector.empty).flatMap(value => Try(value.getAsInt).toOption)
      )
      if points.exists(point => point.question < 1 || point.question > count) then
        Left(s"A point names a question that is not there; they are numbered from 1 to $count")
      else if points.exists(_.text.isEmpty) then Left("A point says nothing")
      else if points.isEmpty then Left("The verdict has no points")
      else Right(Judged(rulings, points, parts))
    }

  /** The claims with the judge's rulings: it may find false what the file seemed to confirm, never the other way. */
  def rule(checked: Vector[Checked], rulings: Map[String, (Boolean, String)]): Vector[Checked] =
    checked.map { one =>
      rulings.get(one.claim.id) match
        case _ if one.finding == Finding.False => one
        case Some((false, why))                => one.copy(
            finding = Finding.False,
            why = Option(why).filter(_.nonEmpty).getOrElse("The judge found it does not hold")
          )
        case Some((true, _)) if one.finding == Finding.Unchecked =>
          one.copy(finding = Finding.Holds, why = "The judge found it holds")
        case _ => one
    }

  /** The verdict made of what the judge said. A point that rests on a false premise is not used; sources that are no
    * contestant are left out, and a point with none left is the judge's own; parts keep only points that are used, and
    * a point in no part makes a part with the others of its question.
    */
  def decide(brief: Brief, judge: String, answers: Vector[Answer], claims: Vector[Checked], said: Judged): Verdict =
    val named = answers.filter(_.problem.isEmpty).map(_.contestant).toSet
    val found = claims.map(one => one.claim.id -> one).toMap
    // A premise must be a claim that holds: a false one, one nobody could check, or a name of no claim is no ground.
    def flaw(premise: String): Option[String] = found.get(premise) match
      case None                                          => Some(s"$premise, which is no claim of the answers")
      case Some(one) if one.finding == Finding.False     => Some(s"the false premise $premise at ${one.claim.where}")
      case Some(one) if one.finding == Finding.Unchecked =>
        Some(s"$premise at ${one.claim.where}, which nobody could check")
      case Some(_) => None
    val (used, dropped) = said.points.map { point =>
      val from = point.from.filter(named).distinct
      point.copy(from = if from.isEmpty then Vector("judge") else from, premises = point.premises.distinct)
    }.partition(_.premises.forall(flaw(_).isEmpty))
    val why = dropped.map(point =>
      s"${point.id} (${flat(point.text).take(120)}) rests on " + point.premises.flatMap(flaw).mkString(", ")
    )
    val ids = used.map(_.id).toSet
    val byNumber = said.points.map(_.id)
    val parts = said.parts.map((title, numbers) =>
      Part(title, numbers.flatMap(number => byNumber.lift(number - 1)).filter(ids).distinct)
    ).filter(_.points.nonEmpty)
    val grouped = parts.flatMap(_.points).toSet
    val left =
      used.filterNot(point => grouped(point.id)).groupBy(_.question).toVector.sortBy(_._1).map((question, points) =>
        Part(s"Question $question: " + flat(brief.questions(question - 1)).take(80), points.map(_.id))
      )
    // A point given to two parts is built in the first.
    val once = (parts ++ left).foldLeft(Vector.empty[Part]) { (kept, part) =>
      val taken = kept.flatMap(_.points).toSet
      val own = part.points.filterNot(taken)
      if own.isEmpty then kept
      else
        kept :+
          part.copy(title = Option(part.title).filter(_.nonEmpty).getOrElse("Part " + (kept.size + 1)), points = own)
    }
    Verdict(judge, used, once, why)

  // --- The person's decision.

  /** The point with new words and criteria, marked as edited by the person. Empty words take it out. */
  def edit(
    record: Record,
    point: String,
    words: String,
    criteria: Option[Vector[String]] = None
  ): Either[String, Record] =
    if record.state != State.Waiting then Left("This verdict was already decided")
    else if !record.verdict.points.exists(_.id == point) then Left("The verdict has no point " + point)
    else if words.trim.isEmpty then
      val verdict = record.verdict.copy(
        points = record.verdict.points.filterNot(_.id == point),
        parts = record.verdict.parts.map(part => part.copy(points = part.points.filterNot(_ == point))).filter(
          _.points.nonEmpty
        )
      )
      Right(record.copy(verdict = verdict))
    else
      // What the person writes is kept under the same rule as the answers: no secrets.
      Right(cleaned(record.copy(verdict =
        record.verdict.copy(points =
          record.verdict.points.map(one =>
            if one.id != point then one
            else
              one.copy(
                text = words.trim,
                criteria = criteria.map(_.map(_.trim).filter(_.nonEmpty)).getOrElse(one.criteria),
                edited = true
              )
          )
        )
      )))

  /** The brief for the next round: the reason goes into it, so that the contestants and the judge read it. */
  def rejected(brief: Brief, reason: String): Either[String, Brief] =
    if reason.trim.isEmpty then Left("Say why the verdict is rejected: the arena runs again with the reason")
    else Right(brief.copy(rejected = brief.rejected :+ flat(reason)))

  private def slug(title: String): String =
    val made = title.toLowerCase.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "").take(48).stripSuffix("-")
    if made.isEmpty then "arena-task" else made

  /** The requirements of one part: every point a requirement, its criteria below it. */
  def requirements(record: Record, part: Part, when: String): String =
    val points = part.points.flatMap(id => record.verdict.points.find(_.id == id))
    val body = points.zipWithIndex.map { (point, at) =>
      val n = at + 1
      val notes = Vector(
        Option(point.why).filter(_.nonEmpty).map(flat(_).stripSuffix(".") + "."),
        Some("From: " + point.from.mkString(", ") + "."),
        Option.when(point.pick)("The judge's pick."),
        Option.when(point.edited)("Edited by the person.")
      ).flatten.mkString(" ")
      val criteria = if point.criteria.nonEmpty then point.criteria else Vector("A test shows: " + flat(point.text))
      s"## R-$n. ${flat(point.text)}\n\n$notes\n\n" +
        criteria.zipWithIndex.map((criterion, k) => s"- AC-$n.${k + 1}. ${flat(criterion)}").mkString("\n")
    }
    s"""# ${part.title}
       |
       |From the arena "${record.brief.title}" (${record.id}), approved on $when. The brief, the answers and the verdict
       |are in `arena.md` beside this file.
       |
       |${body.mkString("\n\n")}
       |""".stripMargin

  /** An approved verdict becomes tasks: a folder `specs/<name>` with `requirements.md` and the record for each part,
    * made as one change that can be taken back. Returns the names of the folders.
    */
  def specTasks(root: Path, record: Record, now: Long): Either[String, Vector[String]] =
    val when =
      java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), java.time.ZoneId.systemDefault()).toString
    val parts = record.verdict.parts.filter(_.points.exists(id => record.verdict.points.exists(_.id == id)))
    if parts.isEmpty then Left("The verdict has no points left to build")
    else
      val names = parts.foldLeft(Vector.empty[String]) { (taken, part) =>
        val base = slug(part.title)
        val free = Iterator.from(1).map(n => if n == 1 then base else s"$base-$n")
          .find(name =>
            !taken.contains(name) && !Files.exists(root.resolve("specs").resolve(name), LinkOption.NOFOLLOW_LINKS)
          ).get
        taken :+ free
      }
      val kept = markdown(record)
      val changes = parts.zip(names).flatMap((part, name) =>
        Vector(
          s"specs/$name/requirements.md" -> Some(requirements(record, part, when)),
          s"specs/$name/arena.md" -> Some(kept)
        )
      )
      ChangeSets.propose(root, s"Arena: ${record.brief.title}", changes).flatMap(proposal =>
        ChangeSets.apply(root, proposal.id, reviewed = Some(proposal)).map(_ => names)
      )

  /** The verdict waits for the person here and in its record: another window or `--cli` may have decided it since. */
  def undecided(root: Path, record: Record): Boolean =
    record.state == State.Waiting && load(root, record.id).forall(_.state == State.Waiting)

  /** Builds nothing unless the verdict waits for the person; `tasks` makes them (the specifications until local tasks
    * come).
    */
  def approve(
    root: Path,
    record: Record,
    now: Long = System.currentTimeMillis(),
    tasks: (Path, Record, Long) => Either[String, Vector[String]] = specTasks
  ): Either[String, Record] =
    if !undecided(root, record) then Left("This verdict was already decided")
    else
      // The tasks are made from the record as it is kept, so that no secret reaches a file that may be committed.
      tasks(root, cleaned(record), now).flatMap { made =>
        val done = record.copy(state = State.Approved, tasks = made)
        save(root, done).map { _ =>
          FlightRecorder.record(root, "arena", s"approved ${record.id}: ${made.size} tasks")
          done
        }
      }

  // --- The record.

  private def folder(root: Path): Path = root.resolve(".aivrelon").resolve("arena")
  private val ids = "[a-z0-9-]{1,64}"

  /** The record with what looks like a password or a key taken out, as the Flight Recorder does. */
  def cleaned(record: Record): Record =
    val c = FlightRecorder.clean
    def brief(one: Brief) = one.copy(
      title = c(one.title),
      files = one.files.map(c),
      questions = one.questions.map(c),
      stances = one.stances.map(stance => stance.copy(words = c(stance.words))),
      rejected = one.rejected.map(c)
    )
    record.copy(
      brief = brief(record.brief),
      answers = record.answers.map(answer =>
        answer.copy(
          replies = answer.replies.map(reply => reply.copy(proposal = c(reply.proposal), why = c(reply.why))),
          claims =
            answer.claims.map(claim => claim.copy(file = c(claim.file), quote = c(claim.quote), says = c(claim.says))),
          problem = c(answer.problem)
        )
      ),
      claims = record.claims.map(one =>
        one.copy(
          claim = one.claim.copy(file = c(one.claim.file), quote = c(one.claim.quote), says = c(one.claim.says)),
          why = c(one.why)
        )
      ),
      verdict = record.verdict.copy(
        points = record.verdict.points.map(point =>
          point.copy(text = c(point.text), why = c(point.why), criteria = point.criteria.map(c))
        ),
        parts = record.verdict.parts.map(part => part.copy(title = c(part.title))),
        dropped = record.verdict.dropped.map(c)
      ),
      reason = c(record.reason)
    )

  def save(root: Path, record: Record): Either[String, Path] = Try {
    require(record.id.matches(ids), "Not an arena: " + record.id)
    val own = root.resolve(".aivrelon")
    val target = folder(root)
    require(Vector(own, target).forall(!Files.isSymbolicLink(_)), "A link stands where aivrelon keeps its files")
    Files.createDirectories(target)
    val ignore = own.resolve(".gitignore")
    if !Files.exists(ignore, LinkOption.NOFOLLOW_LINKS) then Files.writeString(ignore, "*\n")
    val file = target.resolve(record.id + ".json")
    require(!Files.isSymbolicLink(file), "A link stands where aivrelon keeps its files")
    val temp = Files.createTempFile(target, record.id, ".tmp")
    Files.writeString(
      temp,
      GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(toJson(cleaned(record))),
      UTF_8
    )
    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
  }.toEither.left.map(problem => Problems.text(problem).stripPrefix("requirement failed: "))

  def load(root: Path, id: String): Either[String, Record] =
    if !id.matches(ids) then Left("Not an arena: " + id)
    else
      val file = folder(root).resolve(id + ".json")
      if !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) then Left("No arena " + id)
      else
        Try(fromJson(JsonParser.parseString(Files.readString(file, UTF_8)).getAsJsonObject)).toEither.left.map(_ =>
          "The record of arena " + id + " cannot be read"
        )

  /** The arenas of the project, newest first. */
  def list(root: Path): Vector[String] =
    Try(scala.util.Using.resource(Files.list(folder(root)))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
      .map(_.getFileName.toString).filter(_.endsWith(".json")).map(_.stripSuffix(".json")).filter(_.matches(
        ids
      )).sorted.reverse

  private def array(items: Vector[JsonElement]): JsonArray =
    val made = JsonArray()
    items.foreach(made.add)
    made
  private def strings(items: Vector[String]): JsonArray = array(items.map(com.google.gson.JsonPrimitive(_)))
  private def obj(fields: (String, Any)*): JsonObject =
    val made = JsonObject()
    fields.foreach {
      case (name, value: String)      => made.addProperty(name, value)
      case (name, value: Int)         => made.addProperty(name, Integer.valueOf(value))
      case (name, value: Long)        => made.addProperty(name, java.lang.Long.valueOf(value))
      case (name, value: Boolean)     => made.addProperty(name, java.lang.Boolean.valueOf(value))
      case (name, value: JsonElement) => made.add(name, value)
      case (name, value)              => made.addProperty(name, value.toString)
    }
    made

  private def claimJson(claim: Claim) =
    obj(
      "contestant" -> claim.contestant,
      "number" -> claim.number,
      "file" -> claim.file,
      "line" -> claim.line,
      "quote" -> claim.quote,
      "says" -> claim.says
    )
  private def claimOf(one: JsonObject) =
    Claim(
      text(one, "contestant"),
      number(one, "number"),
      text(one, "file"),
      number(one, "line"),
      text(one, "quote"),
      text(one, "says")
    )

  private def toJson(record: Record): JsonObject =
    val brief = record.brief
    obj(
      "id" -> record.id,
      "time" -> record.time,
      "state" -> record.state.toString,
      "reason" -> record.reason,
      "tasks" -> strings(record.tasks),
      "brief" -> obj(
        "title" -> brief.title,
        "questions" -> strings(brief.questions),
        "files" -> strings(brief.files),
        "stances" -> array(brief.stances.map(stance => obj("name" -> stance.name, "words" -> stance.words))),
        "rejected" -> strings(brief.rejected)
      ),
      "answers" -> array(record.answers.map(answer =>
        obj(
          "contestant" -> answer.contestant,
          "provider" -> answer.provider,
          "problem" -> answer.problem,
          "read" -> answer.read,
          "replies" -> array(answer.replies.map(reply =>
            obj("question" -> reply.question, "proposal" -> reply.proposal, "why" -> reply.why)
          )),
          "claims" -> array(answer.claims.map(claimJson))
        )
      )),
      "claims" -> array(record.claims.map(one =>
        obj("claim" -> claimJson(one.claim), "finding" -> one.finding.toString, "why" -> one.why)
      )),
      "verdict" -> obj(
        "judge" -> record.verdict.judge,
        "points" -> array(record.verdict.points.map(point =>
          obj(
            "id" -> point.id,
            "question" -> point.question,
            "text" -> point.text,
            "why" -> point.why,
            "from" -> strings(point.from),
            "pick" -> point.pick,
            "premises" -> strings(point.premises),
            "criteria" -> strings(point.criteria),
            "edited" -> point.edited
          )
        )),
        "parts" ->
          array(record.verdict.parts.map(part => obj("title" -> part.title, "points" -> strings(part.points)))),
        "dropped" -> strings(record.verdict.dropped)
      )
    )

  private def flag(one: JsonObject, name: String) =
    Option(one.get(name)).exists(value => Try(value.getAsBoolean).getOrElse(false))

  private def fromJson(one: JsonObject): Record =
    val brief = one.getAsJsonObject("brief")
    val verdict = one.getAsJsonObject("verdict")
    Record(
      text(one, "id"),
      one.get("time").getAsLong,
      Brief(
        text(brief, "title"),
        texts(brief, "questions"),
        texts(brief, "files"),
        objects(brief, "stances").map(stance => Stance(text(stance, "name"), text(stance, "words"))),
        texts(brief, "rejected")
      ),
      objects(one, "answers").map(answer =>
        Answer(
          text(answer, "contestant"),
          text(answer, "provider"),
          objects(answer, "replies").map(reply =>
            Reply(number(reply, "question"), text(reply, "proposal"), text(reply, "why"))
          ),
          objects(answer, "claims").map(claimOf),
          text(answer, "problem"),
          number(answer, "read")
        )
      ),
      objects(one, "claims").map(checked =>
        Checked(
          claimOf(checked.getAsJsonObject("claim")),
          Finding.valueOf(text(checked, "finding")),
          text(checked, "why")
        )
      ),
      Verdict(
        text(verdict, "judge"),
        objects(verdict, "points").map(point =>
          Point(
            text(point, "id"),
            number(point, "question"),
            text(point, "text"),
            text(point, "why"),
            texts(point, "from"),
            flag(point, "pick"),
            texts(point, "premises"),
            texts(point, "criteria"),
            flag(point, "edited")
          )
        ),
        objects(verdict, "parts").map(part => Part(text(part, "title"), texts(part, "points"))),
        texts(verdict, "dropped")
      ),
      State.valueOf(text(one, "state")),
      text(one, "reason"),
      texts(one, "tasks")
    )

  /** The verdict as the person reads it: per question what is proposed, why and from whom; then the false premises with
    * file and line, what was not used, and the parts that become tasks.
    */
  def verdictText(record: Record): String =
    val verdict = record.verdict
    val who = record.answers.map(answer => s"${answer.contestant} (${answer.provider})").mkString(", ")
    val questions = record.brief.questions.zipWithIndex.map { (question, at) =>
      val points = verdict.points.filter(_.question == at + 1)
      s"## ${at + 1}. ${flat(question)}\n" +
        (if points.isEmpty then "No point of the verdict answers it."
         else
           points.map { point =>
             val marks = (if point.pick then " [the judge's pick]" else "") +
               (if point.edited then " [edited by you]" else "")
             s"- ${point.id}.$marks ${point.text}\n  Why: ${point.why}\n  From: ${point.from.mkString(", ")}" +
               (if point.criteria.isEmpty then "" else "\n  Done when: " + point.criteria.mkString("; "))
           }.mkString("\n"))
    }
    val wrong =
      record.falsePremises.map(one => s"- ${one.claim.id} at ${one.claim.where}: ${one.claim.says} — ${one.why}")
    val unchecked = record.claims.filter(_.finding == Finding.Unchecked).map(one =>
      s"- ${one.claim.id} at ${one.claim.where}: ${one.claim.says}"
    )
    val failed = record.answers.filter(_.problem.nonEmpty).map(answer => "- " + answer.summary)
    val decided = record.state match
      case State.Waiting  => "Waits for your decision: approve, reject with a reason, or edit points."
      case State.Approved => "Approved. Tasks: " + record.tasks.mkString(", ")
      case State.Rejected => "Rejected: " + record.reason
    (Vector(s"# Arena: ${record.brief.title}", s"Judge: ${verdict.judge}. Contestants: $who.") ++ questions ++
      Option.when(wrong.nonEmpty)("## False premises\n" + wrong.mkString("\n")) ++
      Option.when(unchecked.nonEmpty)("## Claims nobody could check\n" + unchecked.mkString("\n")) ++
      Option.when(verdict.dropped.nonEmpty)("## Not used\n" + verdict.dropped.map("- " + _).mkString("\n")) ++
      Option.when(failed.nonEmpty)("## Contestants without an answer\n" + failed.mkString("\n")) ++
      Vector(
        "## Parts (each becomes a task when approved)\n" +
          verdict.parts.map(part => s"- ${part.title}: ${part.points.mkString(", ")}").mkString("\n"),
        decided
      )).mkString("\n\n")

  /** The whole record as Markdown: the brief, every answer with its claims, and the verdict. */
  def markdown(record: Record): String =
    val findings = record.claims.map(one => one.claim.id -> one).toMap
    val answers = record.answers.map { answer =>
      s"### ${answer.contestant} (${answer.provider})\n" +
        (if answer.problem.nonEmpty then answer.problem
         else
           answer.replies.map(reply => s"Question ${reply.question}: ${reply.proposal}\nWhy: ${reply.why}").mkString(
             "\n\n"
           ) +
             answer.claims.map { claim =>
               val finding = findings.get(claim.id).fold("")(one =>
                 s" — ${one.finding.toString.toLowerCase}" + (if one.why.isEmpty then "" else ": " + one.why)
               )
               s"\n- ${claim.id} at ${claim.where}: ${claim.says}$finding"
             }.mkString)
    }
    (Vector(
      s"# Arena ${record.id}",
      "## Brief\n\n" + record.brief.markdown.trim.replaceAll("(?m)^#", "##"),
      "## Answers\n\n" + answers.mkString("\n\n")
    ) :+
      ("## Verdict\n\n" + verdictText(record).replaceAll("(?m)^#", "##"))).mkString("\n\n") + "\n"

  // --- Running.

  /** One arena that runs: `cancel` stops what is being asked. */
  final class Run:
    private val live = ConcurrentLinkedQueue[AiRequest]()
    private val stop = AtomicBoolean(false)
    val result: CompletableFuture[Either[String, Record]] = CompletableFuture()
    def stopped: Boolean = stop.get()
    def cancel(): Unit =
      stop.set(true)
      live.asScala.foreach(one => Try(one.cancel()))
    private[Arena] def ask(ask: String => AiRequest, prompt: String): Either[String, String] =
      if stopped then Left("Stopped")
      else
        Try(ask(prompt)).toEither.left.map(Problems.text).flatMap { request =>
          live.add(request)
          if stopped then request.cancel()
          try
            Try(request.result.get()).toEither.left.map(Problems.text).flatMap(result =>
              if result.cancelled || stopped then Left("Stopped")
              else if result.timedOut then Left("No answer in time")
              else if result.exitCode != 0 then Left(result.combinedOutput.takeRight(500))
              else Right(result.stdout)
            )
          finally live.remove(request)
        }

  private def hidden(root: Path, name: String): Boolean = name.split('/').exists(_.startsWith(".")) ||
    Ignore.leftOut(root, name)

  /** The copy made read-only, so that nothing asked from it can change what another reads. */
  private def freeze(copy: Path, writable: Boolean): Unit =
    Problems.ignore("A copy that stays writable is still apart from the project and from the others")(
      Files.walkFileTree(
        copy,
        new SimpleFileVisitor[Path]:
          override def visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult =
            if attributes.isRegularFile then file.toFile.setWritable(writable)
            FileVisitResult.CONTINUE
      )
    )
    ()

  private def release(copy: Path, into: Path): Unit =
    freeze(copy, writable = true)
    Problems.ignore("Copies left behind are removed a day later")(Copies.delete(copy, into))

  /** Starts an arena; `told` hears how each contestant (and the judge) is getting on. */
  def start(
    root: Path,
    brief: Brief,
    contestants: Vector[Contestant],
    judge: (String, String => AiRequest),
    into: Path = Copies.usual,
    told: (String, String) => Unit = (_, _) => (),
    now: () => Long = () => System.currentTimeMillis()
  ): Run =
    val run = Run()
    Threads.io(
      "arena",
      () =>
        run.result.complete(
          Try(arena(run, root, brief, contestants, judge, into, told, now)).fold(
            problem => Left(Problems.text(problem)),
            identity
          )
        )
    )
    run

  private def arena(
    run: Run,
    root: Path,
    brief: Brief,
    contestants: Vector[Contestant],
    judge: (String, String => AiRequest),
    into: Path,
    told: (String, String) => Unit,
    now: () => Long
  ): Either[String, Record] =
    val project = Project.scan(root)
    val known = project.files.map(_.name).filterNot(hidden(root, _))
    val unknown = brief.files.filterNot(known.contains)
    if contestants.isEmpty then Left("No assistant is set up to answer. Tools → AI Setup.")
    else if contestants.map(_.name).distinct.size != contestants.size then
      Left("Each stance is answered by one contestant")
    else if unknown.nonEmpty then Left("Not files of the project: " + unknown.mkString(", "))
    else
      val copies = scala.collection.mutable.ArrayBuffer.empty[Path]
      try
        contestants.foreach(one => told(one.name, "copying the project…"))
        Copies.make(root, "battle-arena-base", into, stopped = () => run.stopped).flatMap { base =>
          copies += base
          val own = contestants.map(one =>
            Copies.make(base, "battle-arena-" + one.name, into, stopped = () => run.stopped).map { copy =>
              copies += copy
              freeze(copy, writable = false)
              one -> copy
            }
          )
          freeze(base, writable = false)
          own.collectFirst { case Left(problem) => problem }.toLeft(own.collect { case Right(made) => made })
            .flatMap { made =>
              val answers = made.map { (one, copy) =>
                val done = CompletableFuture[Answer]()
                Threads.io(
                  "arena-" + one.name,
                  () =>
                    done.complete(Try(converse(run, brief, one, copy, known, told)).fold(
                      problem => Answer(one.name, one.provider, Vector.empty, Vector.empty, Problems.text(problem)),
                      identity
                    ))
                )
                done
              }.map(_.join())
              if run.stopped then Left("Stopped")
              else if answers.forall(_.problem.nonEmpty) then
                Left("No contestant gave an answer that could be used:\n" + answers.map(_.summary).mkString("\n"))
              else
                val checked = answers.flatMap(_.claims).map(check(base, _, known.toSet))
                told("judge", "judging…")
                judgement(run, brief, answers, checked, base, known.toSet, judge).map { (claims, said) =>
                  val time = now()
                  val id = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                    .format(java.time.LocalDateTime.ofInstant(
                      java.time.Instant.ofEpochMilli(time),
                      java.time.ZoneId.systemDefault()
                    )) +
                    "-" + java.lang.Long.toString(scala.util.Random.nextLong(36L * 36 * 36), 36)
                  Record(id, time, brief, answers, claims, decide(brief, judge._1, answers, claims, said))
                }.flatMap { record =>
                  told("judge", "the verdict is ready")
                  save(root, record).map { _ =>
                    FlightRecorder.record(
                      root,
                      "arena",
                      s"verdict ${record.id}: ${record.verdict.points.size} points, ${record.falsePremises.size} false premises"
                    )
                    cleaned(record)
                  }
                }
            }
        }
      finally copies.foreach(release(_, into))

  private def converse(
    run: Run,
    brief: Brief,
    one: Contestant,
    copy: Path,
    known: Vector[String],
    told: (String, String) => Unit
  ): Answer =
    def failed(problem: String, read: Int) = Answer(one.name, one.provider, Vector.empty, Vector.empty, problem, read)
    def round(seen: Vector[String], read: Int, repaired: Int, why: Option[String]): Answer =
      told(one.name, if read + repaired == 0 then "asking…" else "asking again…")
      run.ask(one.ask, prompt(brief, one.stance, copy, seen, known, more = read < Battle.reads, repair = why)) match
        case Left(problem) => failed(problem, seen.size - brief.files.size)
        case Right(answer) =>
          said(answer, one.name, known, brief.questions.size) match
            case Said.Answered(replies, claims) =>
              told(one.name, "answered")
              Answer(one.name, one.provider, replies, claims, "", (seen.size - brief.files.size).max(0))
            case Said.Read(more) if read < Battle.reads =>
              told(one.name, s"reading ${more.size} more files…")
              round((seen ++ more).distinct, read + 1, repaired, None)
            case Said.Broken(problem) if repaired < Battle.repairs => round(seen, read, repaired + 1, Some(problem))
            case Said.Read(_)         => failed("It asked for more files once too often", seen.size - brief.files.size)
            case Said.Broken(problem) => failed(problem, seen.size - brief.files.size)
    round(brief.files, 0, 0, None)

  private def judgement(
    run: Run,
    brief: Brief,
    answers: Vector[Answer],
    checked: Vector[Checked],
    copy: Path,
    known: Set[String],
    judge: (String, String => AiRequest)
  ): Either[String, (Vector[Checked], Judged)] =
    def round(repair: Option[String], repaired: Int): Either[String, (Vector[Checked], Judged)] =
      run.ask(
        judge._2,
        judgePrompt(brief, answers, checked, copy, known, repair)
      ).left.map("The judge did not answer: " +
        _).flatMap { answer =>
        judged(answer, brief.questions.size) match
          case Right(said)                                => Right(rule(checked, said.rulings) -> said)
          case Left(problem) if repaired < Battle.repairs => round(Some(problem), repaired + 1)
          case Left(problem) => Left("The judge gave no verdict that could be used: " + problem)
      }
    round(None, 0)
