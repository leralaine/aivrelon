package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.{CompletableFuture, ConcurrentLinkedQueue, TimeUnit}
import scala.jdk.CollectionConverters.*

/** F9 of specs/aivrelon-175/roadmap.md with stand-in contestants and a stand-in judge. "flow" states a wrong fact about
  * a file, and the judge tries to use it.
  */
class ArenaTest extends munit.FunSuite:
  private final class Said(text: String) extends AiRequest:
    val result: CompletableFuture[CliResult] = CompletableFuture.completedFuture(CliResult(0, text, "", false, false))
    def cancel(): Unit = ()

  private def project(): Path =
    val root = Files.createTempDirectory("aivrelon-arena").toRealPath()
    Files.createDirectories(root.resolve("src"))
    Files.writeString(
      root.resolve("src/Store.scala"),
      "object Store:\n  def save(text: String): Unit = write(text)\n  def load(): String = read()\n"
    )
    root

  private val brief = Arena.Brief(
    "Saving",
    Vector("When should the store save?", "Where should load read from?"),
    Vector("src/Store.scala"),
    Arena.stances
  )

  private def contestant(stance: String): String = stance match
    case "strict" =>
      """{"answers": [{"question": 1, "proposal": "Save at once", "why": "Nothing is lost"},
        |  {"question": 2, "proposal": "Read the file", "why": "One truth"}],
        | "claims": [{"file": "src/Store.scala", "line": 2, "quote": "def save(text: String): Unit = write(text)", "says": "save writes at once"}]}""".stripMargin
    case "flow" =>
      """{"answers": [{"question": 1, "proposal": "Save when idle, the cache already holds it", "why": "No waiting"}],
        | "claims": [{"file": "src/Store.scala", "line": 3, "quote": "def load(): String = cache()", "says": "load reads from a cache"}]}""".stripMargin
    case _ =>
      """Sure: {"answers": [{"question": 2, "proposal": "Keep load as it is", "why": "Smallest change, token=abc123secretvalue"}],
        | "claims": [{"file": "src/Missing.scala", "line": 1, "quote": "x", "says": "there is a second store"}]}""".stripMargin

  private val verdict =
    """{"claims": [{"id": "strict.1", "holds": true, "why": ""}],
      | "points": [
      |  {"question": 1, "text": "Save at once", "why": "Nothing is lost", "from": ["strict"], "premises": ["strict.1"], "criteria": ["A test saves and reads back at once"]},
      |  {"question": 1, "text": "Use the cache when idle", "why": "It is there", "from": ["flow"], "premises": ["flow.1"]},
      |  {"question": 2, "text": "Read the file", "why": "One truth", "from": ["nobody"], "pick": true}],
      | "parts": [{"title": "Saving at once", "points": [1, 2]}, {"title": "Loading", "points": [3]}]}""".stripMargin

  /** Who answers what, and every question each one was asked. */
  private final class Played(judge: => String = verdict):
    val asked = ConcurrentLinkedQueue[(String, String)]()
    def stance(question: String): String =
      """Your stance is "([a-z-]+)"""".r.findFirstMatchIn(question).map(_.group(1)).getOrElse("judge")
    def ask(question: String): AiRequest =
      val who = stance(question)
      asked.add(who -> question)
      Said(if who == "judge" then judge else contestant(who))
    def of(who: String): Vector[String] = asked.asScala.toVector.collect { case (`who`, question) => question }

  private def arena(root: Path, played: Played, into: Path, wanted: Arena.Brief = brief): Either[String, Arena.Record] =
    Arena.start(
      root,
      wanted,
      Arena.contestants(wanted, Vector("Stand-in" -> played.ask)),
      "Judge" -> played.ask,
      into
    ).result.get(30, TimeUnit.SECONDS)

  test("AC-1.1 aivrelon-181 each contestant answers apart, from a read-only copy of its own") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-arena-copies")
    val writable = ConcurrentLinkedQueue[Boolean]()
    val played = Played()
    val watched = (question: String) =>
      if played.stance(question) != "judge" then
        Copies.list(into).foreach(copy => writable.add(Files.isWritable(copy.resolve("src/Store.scala"))))
      played.ask(question)
    val record = Arena.start(
      root,
      brief,
      Arena.contestants(brief, Vector("Stand-in" -> watched)),
      "Judge" -> played.ask,
      into
    ).result.get(30, TimeUnit.SECONDS).toOption.get
    assertEquals(record.answers.map(_.contestant), Vector("strict", "flow", "minimal"))
    assert(writable.size >= 3 && !writable.contains(true), writable.toString)
    assertEquals(Copies.list(into), Vector.empty, "the copies go with the run")
    Vector("strict", "flow", "minimal").foreach { stance =>
      val question = played.of(stance).head
      assert(question.contains(s"""Your stance is "$stance""""), question.take(300))
      assert(question.contains("2|   def save(text: String): Unit = write(text)"), question)
      // Nobody sees what another said.
      assert(!question.contains("Save at once") && !question.contains("cache already"), question)
    }
  }

  test("AC-2.1 aivrelon-181 a wrong fact is marked with file and line, and the verdict does not use it") {
    val root = project()
    val played = Played()
    val record = arena(root, played, Files.createTempDirectory("aivrelon-arena-copies")).toOption.get
    val wrong = record.falsePremises.map(one => one.claim.id -> one.claim.where).toMap
    assertEquals(wrong, Map("flow.1" -> "src/Store.scala:3", "minimal.1" -> "src/Missing.scala:1"))
    assert(record.falsePremises.find(_.claim.id == "flow.1").get.why.contains("def load(): String = read()"))
    assertEquals(record.claims.find(_.claim.id == "strict.1").map(_.finding), Some(Arena.Finding.Holds))
    assert(played.of("judge").head.contains("flow.1 at src/Store.scala:3"), played.of("judge").head)
    assert(played.of("judge").head.contains("FALSE"))
    assertEquals(record.verdict.points.map(_.id), Vector("P1", "P3"))
    assert(record.verdict.dropped.head.contains("P2") &&
      record.verdict.dropped.head.contains("flow.1 at src/Store.scala:3"))
    val text = Arena.verdictText(record)
    assert(!text.contains("Use the cache when idle\n"), text)
    assert(text.contains("## False premises") && text.contains("flow.1 at src/Store.scala:3"), text)
  }

  test("AC-2.2 aivrelon-181 the verdict says per question what, why and from whom, and marks the judge's picks") {
    val record = arena(project(), Played(), Files.createTempDirectory("aivrelon-arena-copies")).toOption.get
    val text = Arena.verdictText(record)
    assert(
      text.contains("## 1. When should the store save?\n- P1. Save at once\n  Why: Nothing is lost\n  From: strict"),
      text
    )
    assert(text.contains("## 2. Where should load read from?\n- P3. [the judge's pick] Read the file"), text)
    // A source that is no contestant is not named: the point is the judge's own.
    assertEquals(record.verdict.points.find(_.id == "P3").map(_.from), Some(Vector("judge")))
    assertEquals(record.verdict.parts.map(_.points), Vector(Vector("P1"), Vector("P3")))
  }

  test("AC-3.1 aivrelon-181 a rejection runs the arena again with the reason in the brief") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-arena-copies")
    arena(root, Played(), into).toOption.get
    val again = Arena.rejected(brief, "Keep the cache out of it").toOption.get
    val played = Played()
    val second = arena(root, played, into, again).toOption.get
    assertEquals(second.brief.rejected, Vector("Keep the cache out of it"))
    (played.of("strict") ++ played.of("judge")).foreach(question =>
      assert(question.contains("- Keep the cache out of it"), question.take(800))
    )
    assert(Arena.rejected(brief, "  ").isLeft, "a rejection needs its reason")
  }

  test("AC-3.1 aivrelon-181 nothing is built before the approval, and approval makes one task per part") {
    val root = project()
    val record = arena(root, Played(), Files.createTempDirectory("aivrelon-arena-copies")).toOption.get
    assert(!Files.exists(root.resolve("specs")), "nothing before the approval")
    val done = Arena.approve(root, record).toOption.get
    assertEquals(done.tasks, Vector("saving-at-once", "loading"))
    val saving = Files.readString(root.resolve("specs/saving-at-once/requirements.md"))
    val (requirements, problems) = Specs.parse("specs/saving-at-once/requirements.md", saving)
    assertEquals(problems, Vector.empty)
    assertEquals(requirements.map(_.title), Vector("Save at once"))
    assertEquals(requirements.head.criteria.map(_.text), Vector("A test saves and reads back at once"))
    assert(!saving.contains("cache"), saving)
    val loading = Files.readString(root.resolve("specs/loading/requirements.md"))
    assert(loading.contains("The judge's pick.") && loading.contains("- AC-1.1. A test shows: Read the file"), loading)
    assert(Files.readString(root.resolve("specs/loading/arena.md")).contains("## Answers"))
    assertEquals(Arena.load(root, record.id).map(_.state), Right(Arena.State.Approved))
    assert(
      Arena.approve(root, record).isLeft,
      "the kept record is decided: a window that still shows it cannot approve"
    )

    assertEquals(
      Arena.approve(root, record.copy(id = "another")).toOption.map(_.tasks),
      Some(Vector("saving-at-once-2", "loading-2"))
    )
  }

  test("AC-3.1 aivrelon-181 the person edits and removes points before approving") {
    val root = project()
    val record = arena(root, Played(), Files.createTempDirectory("aivrelon-arena-copies")).toOption.get
    val edited = Arena.edit(record, "P1", "Save at once and flush", Some(Vector("A test flushes"))).toOption.get
    val point = edited.verdict.points.head
    assert(point.edited && point.text == "Save at once and flush" && point.criteria == Vector("A test flushes"))
    val secret = Arena.edit(record, "P1", "Save with token=abc123secretvalue").toOption.get
    assert(!secret.verdict.points.head.text.contains("abc123secretvalue"), secret.verdict.points.head.text)
    val unsafe = record.copy(verdict =
      record.verdict.copy(points = record.verdict.points.map(one => one.copy(why = "password: hunter2hunter2")))
    )
    val other = project()
    Arena.approve(other, unsafe).toOption.get
    assert(!Files.readString(other.resolve("specs/saving-at-once/requirements.md")).contains("hunter2hunter2"))
    assert(!Files.readString(other.resolve("specs/saving-at-once/arena.md")).contains("hunter2hunter2"))
    val removed = Arena.edit(edited, "P3", "").toOption.get
    assertEquals(removed.verdict.parts.map(_.points), Vector(Vector("P1")))
    assert(Arena.edit(record, "P9", "x").isLeft)
    val done = Arena.approve(root, removed).toOption.get
    assertEquals(done.tasks, Vector("saving-at-once"))
    val text = Files.readString(root.resolve("specs/saving-at-once/requirements.md"))
    assert(text.contains("## R-1. Save at once and flush") && text.contains("Edited by the person."), text)
  }

  test("AC-4.1 aivrelon-181 the brief, the answers and the verdict are kept without secrets") {
    val root = project()
    val record = arena(root, Played(), Files.createTempDirectory("aivrelon-arena-copies")).toOption.get
    val kept = Files.readString(root.resolve(s".aivrelon/arena/${record.id}.json"))
    assert(kept.contains("Keep load as it is") && !kept.contains("abc123secretvalue"), kept)
    assert(!record.answers.exists(_.replies.exists(_.why.contains("abc123secretvalue"))))
    val home = sys.props("user.home")
    val named = record.copy(
      answers = record.answers.map(one => one.copy(claims = one.claims.map(_.copy(file = home + "/notes.txt")))),
      claims = record.claims.map(one => one.copy(claim = one.claim.copy(file = home + "/notes.txt")))
    )
    assert(!Arena.markdown(Arena.cleaned(named)).contains(home), "no name of the person in a path")
    val keyed = record.copy(brief = record.brief.copy(files = Vector("a/token=abc123secretvalue/c.json")))
    assert(!Arena.markdown(Arena.cleaned(keyed)).contains("abc123secretvalue"), "no key in a file of the brief")
    assertEquals(Arena.load(root, record.id), Right(record))
    assertEquals(Arena.list(root), Vector(record.id))
    val journal = FlightRecorder.events(root).map(_.text)
    assert(journal.exists(_.startsWith(s"verdict ${record.id}")), journal.toString)
    assert(!journal.exists(_.contains("Save at once")), "the journal holds no answer")
  }

  test("aivrelon-181 a judge that gives no usable verdict is asked once more, then the arena says so") {
    val played = Played("no verdict here")
    val result = arena(project(), played, Files.createTempDirectory("aivrelon-arena-copies"))
    assert(result.left.exists(_.startsWith("The judge gave no verdict that could be used")), result.toString)
    assertEquals(played.of("judge").size, 2)
    assert(played.of("judge")(1).contains("Your last verdict could not be used"))
  }

  test("aivrelon-181 a claim is compared with the file it names") {
    val root = project()
    val known = Set("src/Store.scala")
    def claim(line: Int, quote: String) = Arena.Claim("a", 1, "src/Store.scala", line, quote, "")
    assertEquals(Arena.check(root, claim(2, "write(text)"), known).finding, Arena.Finding.Holds)
    val off = Arena.check(root, claim(3, "write(text)"), known)
    assertEquals(off.finding -> off.why, Arena.Finding.Holds -> "The text is at line 2")
    assertEquals(Arena.check(root, claim(9, "x"), known).why, "src/Store.scala has 3 lines, so there is no line 9")
    assertEquals(Arena.check(root, claim(1, ""), known).finding, Arena.Finding.Unchecked)
    assertEquals(
      Arena.rule(Vector(Arena.check(root, claim(1, ""), known)), Map("a.1" -> (false, "No"))).head.finding,
      Arena.Finding.False
    )
    assertEquals(
      Arena.rule(Vector(Arena.check(root, claim(9, "x"), known)), Map("a.1" -> (true, ""))).head.finding,
      Arena.Finding.False,
      "the judge cannot make a wrong line right"
    )
  }

  test("AC-2.1 aivrelon-181 a point stands only on claims that hold, and no claim reads outside the project") {
    val root = project()
    val outside = Files.createTempFile("aivrelon-arena-outside", ".txt")
    Files.writeString(outside, "one\nTOP-SECRET-LINE\nthree\n")
    val known = Set("src/Store.scala")
    val claims = Vector(
      Arena.Claim("strict", 1, "src/Store.scala", 2, "write(text)", "save writes"),
      Arena.Claim("strict", 2, "src/Store.scala", 1, "", "a store is an object"),
      Arena.Claim("strict", 3, outside.toString, 2, "TOP-SECRET-LINE", "a file outside"),
      Arena.Claim("strict", 4, "src/../../" + outside.getFileName, 2, "TOP-SECRET-LINE", "a way out")
    )
    val checked = claims.map(Arena.check(root, _, known))
    assertEquals(checked.map(_.finding.toString), Vector("Holds", "Unchecked", "False", "False"))
    val answers = Vector(Arena.Answer("strict", "Stand-in", Vector(Arena.Reply(1, "Save", "Why")), claims))
    val asked = Arena.judgePrompt(brief, answers, checked, root, known)
    assert(!asked.contains("TOP-SECRET-LINE\n") && !asked.contains("| TOP-SECRET-LINE"), asked)
    def point(n: Int, premises: String*) =
      Arena.Point(s"P$n", 1, s"Point $n", "", Vector("strict"), false, premises.toVector, Vector.empty)
    val said = Arena.Judged(
      Map.empty,
      Vector(point(1, "strict.1"), point(2, "strict.9"), point(3, "strict.2"), point(4)),
      Vector.empty
    )
    val verdict = Arena.decide(brief, "Judge", answers, checked, said)
    assertEquals(verdict.points.map(_.id), Vector("P1", "P4"))
    assert(verdict.dropped.exists(_.contains("strict.9, which is no claim of the answers")), verdict.dropped.toString)
    assert(
      verdict.dropped.exists(_.contains("strict.2 at src/Store.scala:1, which nobody could check")),
      verdict.dropped.toString
    )
  }

  test("aivrelon-181 a brief is read from Markdown") {
    val read = Arena.Brief.parse(
      """# Pipeline
        |## Questions
        |1. Who merges?
        |- Who writes the spec?
        |## Files
        |- `src/forge/Pipeline.scala`
        |## Stances
        |- strict
        |- bold: Try the new way
        |""".stripMargin
    )
    assertEquals(
      read.map(one => (one.title, one.questions, one.files, one.stances.map(_.name))),
      Right((
        "Pipeline",
        Vector("Who merges?", "Who writes the spec?"),
        Vector("src/forge/Pipeline.scala"),
        Vector("strict", "bold")
      ))
    )
    assertEquals(read.toOption.get.stances.head.words, Arena.stances.head.words)
    assertEquals(Arena.Brief.parse("## Questions\n- Why?").map(_.stances), Right(Arena.stances))
    assert(Arena.Brief.parse("# Nothing").isLeft)
    assert(Arena.Brief.parse("## Questions\n- Why?\n## Stances\n- Two Words").isLeft)
    assertEquals(
      Arena.Brief.parse(brief.copy(rejected = Vector("No")).markdown),
      Right(brief.copy(rejected = Vector("No")))
    )
  }

  test("aivrelon-181 --cli arena runs a brief, shows the verdict and approves it") {
    val root = project()
    Files.writeString(root.resolve("brief.md"), brief.markdown)
    val played = Played()
    val provider = new AiProvider:
      def name = "Stand-in"
      def capabilities = AiProvider.Capabilities(files = false, models = Vector.empty)
      def ask(text: String) = played.ask(text)
    def cli(args: String*): (Int, String, String) =
      val out = java.io.ByteArrayOutputStream()
      val errors = java.io.ByteArrayOutputStream()
      val code = Cli.main(
        root.toString +: args.toVector,
        java.io.PrintStream(out, true, "UTF-8"),
        java.io.PrintStream(errors, true, "UTF-8"),
        providers = () => Vector(provider)
      )
      (code, out.toString("UTF-8"), errors.toString("UTF-8"))
    val (code, out, errors) = cli("arena", root.resolve("brief.md").toString)
    assertEquals(code, 0, errors)
    assert(out.contains("## False premises") && out.contains("flow.1 at src/Store.scala:3"), out)
    val id = Arena.list(root).head
    assert(out.contains(s"Arena $id waits: arena approve $id"), out)
    assertEquals(cli("arena", "edit", id, "P1", "Save", "at", "once", "always")._1, 0)
    assert(cli("arena", "show", id)._2.contains("P1. [edited by you] Save at once always"))
    assertEquals(cli("arena", "list")._2.trim, s"$id  waiting  Saving")
    val (_, approved, _) = cli("arena", "approve", id)
    assertEquals(
      approved.trim.linesIterator.toVector,
      Vector("specs/saving-at-once/requirements.md", "specs/loading/requirements.md")
    )
    assertEquals(cli("arena", "approve", id)._1, 1)
    assertEquals(cli("arena", root.resolve("brief.md").toString, "--judge", "Nobody")._1, 1)
  }

  test("aivrelon-181 --cli arena reject runs again with the reason and marks the old verdict") {
    val root = project()
    Files.writeString(root.resolve("brief.md"), brief.markdown)
    val played = Played()
    val provider = new AiProvider:
      def name = "Stand-in"
      def capabilities = AiProvider.Capabilities(files = false, models = Vector.empty)
      def ask(text: String) = played.ask(text)
    val quiet = java.io.PrintStream(java.io.ByteArrayOutputStream())
    assertEquals(
      Cli.main(
        Vector(root.toString, "arena", root.resolve("brief.md").toString),
        quiet,
        quiet,
        providers = () => Vector(provider)
      ),
      0
    )
    val first = Arena.list(root).head
    assertEquals(
      Cli.main(
        Vector(root.toString, "arena", "reject", first, "Simpler please"),
        quiet,
        quiet,
        providers = () => Vector(provider)
      ),
      0
    )
    assertEquals(
      Arena.load(root, first).map(one => one.state -> one.reason),
      Right(Arena.State.Rejected -> "Simpler please")
    )
    val second = Arena.list(root).find(_ != first).get
    assertEquals(Arena.load(root, second).map(_.brief.rejected), Right(Vector("Simpler please")))
    assert(played.of("judge").last.contains("- Simpler please"))
  }
