package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The same scenario for every format of requirements (F5, R-5.2, R-5.4): criteria keep their identity through a change
  * made in aivrelon and an edit made outside, only the checks of the changed criterion go out of date, and the text of
  * a criterion stands in one document only.
  */
class SpecAdaptersTest extends munit.FunSuite:
  import SpecFormats.Format

  /** A project in one format: its feature, the files to write, the criterion changed (by its text) and the one left. */
  private case class Sample(
    format: Format,
    feature: String,
    files: Map[String, String],
    changed: String,
    kept: String,
    /** The document's line of the changed criterion after an outside edit: the old text and the new. */
    outside: (String, String),
    /** A criterion put outside aivrelon before the line that starts with the first text. */
    insert: (String, String),
    task: Option[String] = None
  )

  private val samples = Vector(
    Sample(
      Format.Specs,
      "pay",
      Map("specs/pay/requirements.md" -> "## R-1 Pay\n- AC-1.1 Money is taken once\n- AC-1.2 A refusal is said\n"),
      "Money is taken once",
      "A refusal is said",
      "Money is taken once and only once" -> "Money is taken once, never twice",
      "- AC-1.2 A refusal is said" -> "- AC-1.3 A receipt is sent"
    ),
    Sample(
      Format.OpenSpec,
      "pay",
      Map(
        "openspec/config.yaml" -> "schema: spec-driven\n",
        "openspec/specs/pay/spec.md" ->
          """# pay Specification
            |
            |## Purpose
            |
            |Taking money for an order, once, and saying when it is refused.
            |
            |## Requirements
            |
            |### Requirement: Payment
            |The system SHALL take the money of an order once.
            |
            |#### Scenario: Paid once
            |- **WHEN** the order is paid
            |- **THEN** money is taken once
            |
            |#### Scenario: Refused
            |- **WHEN** the bank refuses
            |- **THEN** a refusal is said
            |""".stripMargin
      ),
      "- **WHEN** the order is paid\n- **THEN** money is taken once",
      "- **WHEN** the bank refuses\n- **THEN** a refusal is said",
      "- **THEN** money is taken once and only once" -> "- **THEN** money is taken once, never twice",
      "#### Scenario: Refused" ->
        "#### Scenario: Receipt\n- **WHEN** the order is paid\n- **THEN** a receipt is sent\n",
      task = Some("pay-once")
    ),
    Sample(
      Format.SpecKit,
      "001-pay",
      Map(
        ".specify/memory/constitution.md" -> "# Constitution\n\n1. Tests first.\n",
        "specs/001-pay/spec.md" ->
          """# Feature Specification: Pay
            |
            |## User Scenarios & Testing *(mandatory)*
            |
            |### User Story 1 - Pay an order (Priority: P1)
            |
            |**Acceptance Scenarios**:
            |
            |1. **Given** an order, **When** it is paid, **Then** money is taken once
            |2. **Given** an order, **When** the bank refuses, **Then** a refusal is said
            |
            |### Edge Cases
            |
            |- What if the bank does not answer?
            |
            |## Requirements *(mandatory)*
            |
            |### Functional Requirements
            |
            |- **FR-001**: System MUST keep the receipt [NEEDS CLARIFICATION: for how long?]
            |""".stripMargin
      ),
      "**Given** an order, **When** it is paid, **Then** money is taken once",
      "**Given** an order, **When** the bank refuses, **Then** a refusal is said",
      "**Then** money is taken once and only once" -> "**Then** money is taken once, never twice",
      "1. **Given** an order, **When** it is paid" ->
        "1. **Given** a cart, **When** it is paid, **Then** a receipt is sent"
    ),
    Sample(
      Format.Kiro,
      "pay",
      Map(
        ".kiro/steering/tech.md" -> "Scala 3.\n",
        ".kiro/specs/pay/requirements.md" ->
          """# Requirements Document
            |
            |## Introduction
            |
            |Paying an order.
            |
            |## Requirements
            |
            |### Requirement 1: Payment
            |
            |**User Story:** As a buyer, I want to pay once, so that I am not charged twice.
            |
            |#### Acceptance Criteria
            |
            |1. WHEN the order is paid, THE Shop SHALL take the money once
            |2. IF the bank refuses, THEN THE Shop SHALL say the refusal
            |""".stripMargin
      ),
      "WHEN the order is paid, THE Shop SHALL take the money once",
      "IF the bank refuses, THEN THE Shop SHALL say the refusal",
      "THE Shop SHALL take the money once and only once" -> "THE Shop SHALL take the money once, never twice",
      "1. WHEN the order is paid" -> "1. WHEN a cart is paid, THE Shop SHALL send a receipt"
    )
  )

  private def project(sample: Sample): Path =
    val root = Files.createTempDirectory("aivrelon-formats").toRealPath()
    sample.files.foreach { (name, text) =>
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    root

  private def edit(root: Path, file: String, from: String, to: String): Unit =
    val path = root.resolve(file)
    val now = Files.readString(path)
    assert(now.contains(from), s"$file has no \"$from\":\n$now")
    Files.writeString(path, now.replace(from, to))

  private def feature(root: Path, name: String) =
    SpecFormats.read(root).find(_.name == name).getOrElse(fail(s"No feature $name in ${SpecFormats.read(root)}"))

  private def idOf(root: Path, name: String, text: String) =
    feature(root, name).criteria.find(_.text == text).map(_.id).getOrElse(fail(s"No criterion \"$text\""))

  /** Every file of the project but aivrelon's own records that holds the text. */
  private def holders(root: Path, text: String): Vector[String] =
    scala.util.Using.resource(Files.walk(root))(_.iterator.asScala.toVector)
      .filter(Files.isRegularFile(_)).map(p => root.relativize(p).toString)
      .filterNot(_.startsWith(".aivrelon/")).filter(name => Files.readString(root.resolve(name)).contains(text))

  samples.foreach { sample =>
    test(s"F5 AC-5.2.2 ${sample.format.title}: identity through a change in aivrelon and an edit outside") {
      val root = project(sample)
      assertEquals(SpecFormats.detected(root), Vector(sample.format))
      assertEquals(SpecFormats.active(root), Right(sample.format))
      val changedId = idOf(root, sample.feature, sample.changed)
      val keptId = idOf(root, sample.feature, sample.kept)
      assertNotEquals(changedId, keptId)
      // Two tests, one for each criterion, both passed.
      val test = root.resolve("src/test/scala/PayTest.scala")
      Files.createDirectories(test.getParent)
      Files.writeString(
        test,
        s"class PayTest {\n  // spec: ${sample.feature}/$changedId\n  def once() = 1\n\n  // spec: ${sample.feature}/$keptId\n  def refused() = 2\n}\n"
      )
      def result(name: String) =
        TestResult(Some(test), "PayTest > " + name, TestState.Passed, 1, "", None)
      def states() =
        Passport.read(Project.scan(root)).find(_.name == sample.feature).get.items.map(i =>
          i.criterion.id -> i.state
        ).toMap
      val verified = Passport.verify(
        Project.scan(root),
        sample.feature,
        tests = _ => Right(Vector(result("once"), result("refused")))
      )
      assert(verified.isRight, verified.toString)
      assertEquals(states().get(changedId), Some(Passport.State.Verified))
      assertEquals(states().get(keptId), Some(Passport.State.Verified))

      // Changed through aivrelon: written into the one document, not shown as an outside edit.
      val through = sample.format match
        case Format.OpenSpec => "- **WHEN** the order is paid\n- **THEN** money is taken once and only once"
        case Format.SpecKit  => "**Given** an order, **When** it is paid, **Then** money is taken once and only once"
        case Format.Kiro     => "WHEN the order is paid, THE Shop SHALL take the money once and only once"
        case Format.Specs    => "Money is taken once and only once"
      val changed = SpecFormats.change(root, sample.feature, changedId, through, sample.task)
      assert(changed.isRight, changed.toString)
      assertEquals(idOf(root, sample.feature, through), changedId)
      assertEquals(feature(root, sample.feature).edits, Vector.empty)
      assertEquals(states().get(changedId), Some(Passport.State.Stale))
      assertEquals(states().get(keptId), Some(Passport.State.Verified))

      // Edited outside: found, shown as a diff, the identity stays, and still only its checks are out of date.
      val document = feature(root, sample.feature).criteria.find(_.id == changedId).get.file
      edit(root, document, sample.outside._1, sample.outside._2)
      val after = feature(root, sample.feature)
      val outsideText = after.criteria.find(_.id == changedId).map(_.text).getOrElse(fail("identity lost"))
      assert(outsideText.contains("never twice"), outsideText)
      assertEquals(after.edits.map(e => e.kind -> e.id), Vector("changed" -> changedId))
      val diff = after.edits.head.diff
      assert(diff.contains("-") && diff.contains("+") && diff.contains("never twice"), diff)
      assertEquals(states().get(changedId), Some(Passport.State.Stale))
      assertEquals(states().get(keptId), Some(Passport.State.Verified))
      // One editable version: the text stands in the one document and nowhere else.
      val marker = sample.outside._2.linesIterator.toVector.last
      assertEquals(holders(root, marker), Vector(document))

      // A criterion put before it outside gets a new identity; the others keep theirs and their proof.
      edit(root, document, sample.insert._1, sample.insert._2 + "\n" + sample.insert._1)
      val third = feature(root, sample.feature)
      assertEquals(third.criteria.find(_.text == outsideText).map(_.id), Some(changedId))
      assertEquals(third.criteria.find(_.text == sample.kept).map(_.id), Some(keptId))
      val added = third.edits.filter(_.kind == "added").map(_.id)
      assertEquals(added.size, 1)
      assert(!Set(changedId, keptId).contains(added.head))
      assertEquals(states().get(keptId), Some(Passport.State.Verified))

      // Taking the edits as seen ends showing them; the checks stay out of date until they run again.
      SpecFormats.acknowledge(root, sample.format, sample.feature)
      assertEquals(feature(root, sample.feature).edits, Vector.empty)
      assertEquals(states().get(changedId), Some(Passport.State.Stale))
      // The record is kept in Git.
      val ignore = Files.readString(root.resolve(".aivrelon/.gitignore"))
      assert(ignore.contains("!specs/**"), ignore)
    }
  }

  test("F5 R-5.3: a project is offered the format it uses; with several the person chooses") {
    val root = Files.createTempDirectory("aivrelon-formats").toRealPath()
    assertEquals(SpecFormats.active(root), Right(Format.Specs))
    assertEquals(SpecFormats.offer(root), None)
    Files.createDirectories(root.resolve("openspec/specs"))
    assertEquals(SpecFormats.active(root), Right(Format.OpenSpec))
    assert(SpecFormats.offer(root).exists(_.contains("OpenSpec")))
    Files.createDirectories(root.resolve(".kiro/specs"))
    assertEquals(SpecFormats.active(root), Left(Vector(Format.OpenSpec, Format.Kiro)))
    assert(SpecFormats.offer(root).exists(_.contains("choose")))
    assert(SpecFormats.layout(root, "task-1").left.exists(_.contains("choose")))
    assertEquals(SpecFormats.choose(root, Format.Kiro), Right(()))
    assertEquals(SpecFormats.active(root), Right(Format.Kiro))
    assertEquals(SpecFormats.offer(root), None)
    assertEquals(SpecFormats.layout(root, "task-1").map(_.folder), Right(".kiro/specs/task-1"))
  }

  test("F5 AC-5.2.3: what an adapter cannot carry over is named") {
    val kit = project(samples(2))
    val losses = feature(kit, "001-pay").losses.map(_.what)
    assert(losses.exists(_.contains("open question")), losses.toString)
    assert(losses.exists(_.contains("edge case")), losses.toString)
    val root = Files.createTempDirectory("aivrelon-formats").toRealPath()
    Files.createDirectories(root.resolve("specs/empty"))
    Files.writeString(root.resolve("specs/empty/requirements.md"), "## R-1 Nothing yet\n\n## R-2 Some\n- AC-2.1 One\n")
    assertEquals(
      feature(root, "empty").losses.map(_.what),
      Vector("Nothing yet: no criterion under it, so nothing of it is checked")
    )
  }

  test("F5: a criterion removed outside is shown as removed, and its number is never given again") {
    val root = project(samples(3))
    val before = feature(root, "pay").criteria.map(_.id)
    edit(root, ".kiro/specs/pay/requirements.md", "2. IF the bank refuses, THEN THE Shop SHALL say the refusal\n", "")
    val gone = feature(root, "pay")
    assertEquals(gone.edits.map(e => e.kind -> e.id), Vector("removed" -> before(1)))
    edit(
      root,
      ".kiro/specs/pay/requirements.md",
      "take the money once\n",
      "take the money once\n2. WHEN asked, THE Shop SHALL print a bill\n"
    )
    val fresh = feature(root, "pay").criteria.map(_.id)
    assertEquals(fresh.size, 2)
    assert(!before.drop(1).contains(fresh(1)), fresh.toString)
  }

  test("F5: the likeness of two texts") {
    assert(SpecFormats.likeness("money is taken once", "money is taken once, never twice") > 0.5)
    assert(SpecFormats.likeness("money is taken once", "a receipt is sent") < 0.2)
  }

  test("F5: the rules a format keeps go to the AI") {
    assertEquals(SpecFormats.rules(project(samples(2))).map(_._1), Vector(".specify/memory/constitution.md"))
    assertEquals(SpecFormats.rules(project(samples(3))).map(_._1), Vector(".kiro/steering/tech.md"))
  }

  test("F5: the requirements of Kiro may be changed as proposals; its steering may not") {
    assert(!ChangeSets.hidden(".kiro/specs/pay/requirements.md"))
    assert(ChangeSets.hidden(".kiro/steering/tech.md"))
    assert(ChangeSets.hidden(".kiro/specs/.hidden/requirements.md"))
    assert(ChangeSets.hidden(".github/workflows/ci.yml"))
    assert(!ChangeSets.hidden("src/Main.scala"))
    val root = project(samples(3))
    val made = ChangeSets.propose(root, "criteria", Vector(".kiro/specs/pay/design.md" -> Some("# Design\n")))
      .flatMap(p => ChangeSets.apply(root, p.id))
    assertEquals(made, Right(()))
    assert(ChangeSets.propose(root, "rules", Vector(".kiro/steering/tech.md" -> Some("x\n"))).isLeft)
  }

  test("F5 R-5.3 AC-5.2.2: the Spec Workbench offers the format and shows outside edits with their diff") {
    val root = project(samples(1))
    val (line, choices) = PassportWindow.formatLine(root)
    assert(line.contains("keeps its requirements in OpenSpec"), line)
    assertEquals(choices, Vector(Format.OpenSpec))
    SpecFormats.choose(root, Format.OpenSpec)
    assertEquals(PassportWindow.formatLine(root), ("Requirements: OpenSpec, chosen for this project", Vector.empty))
    // Seen once, as the Workbench reads it when it opens; then edited outside.
    assertEquals(PassportWindow.outside(feature(root, "pay")), "")
    edit(root, "openspec/specs/pay/spec.md", "- **THEN** a refusal is said", "- **THEN** the refusal is said aloud")
    val shown = PassportWindow.outside(feature(root, "pay"))
    assert(shown.contains("changed AC-1.2 Refused"), shown)
    assert(
      shown.contains("-- **THEN** a refusal is said") && shown.contains("+- **THEN** the refusal is said aloud"),
      shown
    )
  }

  test("F5: a run of the Passport keeps the record of its own feature only; reading keeps none for Specs") {
    val root = project(samples(0))
    Files.createDirectories(root.resolve("specs/other"))
    Files.writeString(root.resolve("specs/other/requirements.md"), "## R-1 Other\n- AC-1.1 Else\n")
    SpecFormats.read(root)
    assert(!Files.exists(root.resolve(".aivrelon")), "reading leaves nothing behind")
    val test = root.resolve("src/test/scala/PayTest.scala")
    Files.createDirectories(test.getParent)
    Files.writeString(test, "class PayTest {\n  // spec: pay/AC-1.1\n  def once() = 1\n}\n")
    val passed = TestResult(Some(test), "PayTest > once", TestState.Passed, 1, "", None)
    assert(Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(passed))).isRight)
    assert(Files.exists(root.resolve(".aivrelon/specs/specs/pay/identity.json")))
    assert(!Files.exists(root.resolve(".aivrelon/specs/specs/other")))
  }

  test("F5: a requirement put before another outside does not take its identity, even when that one changed a little") {
    val root = project(samples(3))
    val before = feature(root, "pay").criteria.map(c => c.text -> c.id).toMap
    edit(
      root,
      ".kiro/specs/pay/requirements.md",
      "### Requirement 1: Payment",
      "### Requirement 1: Receipts\n\n#### Acceptance Criteria\n\n1. WHEN an order is paid, THE Shop SHALL mail a receipt\n\n### Requirement 2: Payment"
    )
    edit(root, ".kiro/specs/pay/requirements.md", "SHALL take the money once", "SHALL take the money only once")
    val after = feature(root, "pay")
    assertEquals(
      after.criteria.find(_.text.contains("take the money only once")).map(_.id),
      before.get("WHEN the order is paid, THE Shop SHALL take the money once")
    )
    assertEquals(after.criteria.find(_.text.contains("mail a receipt")).map(_.id), Some("AC-2.1"))
  }

  test("F5 R-5.3: with no format chosen, a run checks the feature of the format it was asked for") {
    val root = project(samples(0))
    samples(1).files.foreach((name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    )
    assert(SpecFormats.active(root).isLeft)
    val test = root.resolve("src/test/scala/PayTest.scala")
    Files.createDirectories(test.getParent)
    Files.writeString(test, "class PayTest {\n  // spec: pay/AC-1.1\n  def once() = 1\n}\n")
    val passed = TestResult(Some(test), "PayTest > once", TestState.Passed, 1, "", None)
    val done = Passport.verify(
      Project.scan(root),
      "pay",
      tests = _ => Right(Vector(passed)),
      format = Some(Format.OpenSpec)
    )
    assertEquals(done.map(_.source.format), Right(Format.OpenSpec))
    val features = Passport.read(Project.scan(root)).filter(_.name == "pay")
    val ran = features.map(f => f.source.format -> f.items.exists(_.run.nonEmpty)).toMap
    assertEquals(ran, Map(Format.OpenSpec -> true, Format.Specs -> false))
  }

  test("F5: a record of identities that cannot be read is kept, named, and neither a run nor a change is made") {
    val kiro = samples.find(_.format == Format.Kiro).get
    val root = project(kiro)
    val id = idOf(root, kiro.feature, kiro.changed)
    val record = Files.list(root.resolve(".aivrelon/specs")).toList.asScala.head
      .resolve(kiro.feature).resolve("identity.json")
    val conflict = "<<<<<<< HEAD\n" + Files.readString(record) + "=======\n{}\n>>>>>>> other\n"
    Files.writeString(record, conflict)
    val broken = feature(root, kiro.feature)
    assert(broken.broken.exists(_.contains("cannot be read")), broken.broken.toString)
    assert(PassportWindow.outside(broken).contains("cannot be read"))
    assert(SpecFormats.change(root, kiro.feature, id, "WHEN paid THEN the system SHALL do it").isLeft)
    assertEquals(Files.readString(record), conflict)
    val test = root.resolve("src/test/scala/PayTest.scala")
    Files.createDirectories(test.getParent)
    Files.writeString(test, s"class PayTest {\n  // spec: ${kiro.feature}/$id\n  def once() = 1\n}\n")
    val passed = TestResult(Some(test), "PayTest > once", TestState.Passed, 1, "", None)
    val run = Passport.verify(Project.scan(root), kiro.feature, tests = _ => Right(Vector(passed)))
    assert(run.left.exists(_.contains("cannot be read")), run.toString)
    assertEquals(Files.readString(record), conflict)
  }

  test("F5 AC-5.2.2: a feature whose last criterion was removed outside keeps a row, with the removal to see") {
    val root = project(samples(1))
    feature(root, "pay")
    Files.writeString(
      root.resolve("openspec/specs/pay/spec.md"),
      "# pay Specification\n\n## Purpose\n\nTaking money.\n\n## Requirements\n"
    )
    val pay = Passport.read(Project.scan(root)).find(_.name == "pay").get
    assertEquals(pay.items, Vector.empty)
    assertEquals(PassportWindow.rows(pay).map(_.item), Vector(None))
    assert(PassportWindow.outside(pay.source).contains("removed AC-1.1"), PassportWindow.outside(pay.source))
  }
