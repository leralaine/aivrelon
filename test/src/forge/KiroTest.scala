package forge

import java.nio.file.{Files, Path}

/** The Kiro adapter (F5, R-5.4), without Kiro. */
class KiroTest extends munit.FunSuite:
  private def project(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-kiro").toRealPath()
    files.foreach { (name, text) =>
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    root

  test("R-5.4: requirements in EARS are read; a criterion that is not EARS is told") {
    val root = project(".kiro/specs/cli/requirements.md" ->
      """# Requirements Document
        |
        |## Requirements
        |
        |### Requirement 1
        |
        |**User Story:** As a user, I want a command line, so that I can script it.
        |
        |#### Acceptance Criteria
        |
        |1. WHEN the command runs, THE Tool SHALL print the version
        |2. The tool prints help
        |
        |### Requirement 2: Exit codes
        |
        |#### Acceptance Criteria
        |
        |1. IF a file is missing, THEN THE Tool SHALL end with 2
        |""".stripMargin)
    val found = SpecFormats.read(root).head
    assertEquals(
      found.requirements.map(_.title),
      Vector(
        "As a user, I want a command line, so that I can script it.",
        "Exit codes"
      )
    )
    assertEquals(
      found.criteria.map(c => c.id -> c.key),
      Vector("AC-1.1" -> "1.1", "AC-1.2" -> "1.2", "AC-2.1" -> "2.1")
    )
    assertEquals(found.problems.map(p => p.line -> p.message), Vector(12 -> "1.2 is not in EARS: it has no SHALL"))
  }

  test("R-5.4: a bugfix spec: the expected and unchanged behaviour are criteria, the defect is named") {
    val root = project(".kiro/specs/crash/bugfix.md" ->
      """# Bugfix Requirements Document
        |
        |## Bug Analysis
        |
        |### Current Behavior (Defect)
        |
        |1.1 WHEN the list is empty THEN the system crashes
        |
        |### Expected Behavior (Correct)
        |
        |2.1 WHEN the list is empty THEN the system SHALL show nothing
        |
        |### Unchanged Behavior (Regression Prevention)
        |
        |3.1 WHEN the list has items THEN the system SHALL CONTINUE TO show them
        |""".stripMargin)
    val found = SpecFormats.read(root).head
    assertEquals(found.document, ".kiro/specs/crash/bugfix.md")
    assertEquals(found.criteria.map(_.key), Vector("2.1", "3.1"))
    assertEquals(found.losses.map(_.what), Vector("1.1 describes the defect, not a check"))
  }

  test("R-5.1: the propose layout writes the three files of a Kiro spec and checks the criteria") {
    val layout = Kiro.layout(project(".kiro/specs/.keep" -> ""), "issue-7")
    assertEquals(
      layout.files,
      Vector(
        ".kiro/specs/issue-7/requirements.md",
        ".kiro/specs/issue-7/design.md",
        ".kiro/specs/issue-7/tasks.md"
      )
    )
    val good = "### Requirement 1: A\n\n#### Acceptance Criteria\n\n1. WHEN x, THE Tool SHALL y\n"
    assertEquals(layout.check(Vector.empty, _ => Some(good)), None)
    assert(layout.check(Vector.empty, _ => Some("### Requirement 1: A\n")).exists(_.contains("Acceptance Criteria")))
    assert(layout.check(Vector.empty, _ => Some(good.replace("SHALL", "does"))).exists(_.contains("EARS")))
  }

  test("a criterion that goes on in indented lines is read whole, and an edit there is found") {
    val text =
      "### Requirement 1: A\n\n#### Acceptance Criteria\n\n1. WHEN the file is saved,\n   THE Editor SHALL keep the cursor\n2. THE Editor SHALL beep\n"
    val root = project(".kiro/specs/save/requirements.md" -> text)
    val first = SpecFormats.read(root).head
    assertEquals(
      first.criteria.map(_.text),
      Vector("WHEN the file is saved, THE Editor SHALL keep the cursor", "THE Editor SHALL beep")
    )
    assertEquals(first.problems, Vector.empty)
    Files.writeString(
      root.resolve(".kiro/specs/save/requirements.md"),
      text.replace("keep the cursor", "keep the selection")
    )
    assertEquals(SpecFormats.read(root).head.edits.map(e => e.kind -> e.id), Vector("changed" -> "AC-1.1"))
    assert(SpecFormats.change(root, "save", "AC-1.1", "WHEN saved, THE Editor SHALL keep the cursor").isRight)
    assertEquals(
      Files.readString(root.resolve(".kiro/specs/save/requirements.md")),
      "### Requirement 1: A\n\n#### Acceptance Criteria\n\n1. WHEN saved, THE Editor SHALL keep the cursor\n2. THE Editor SHALL beep\n"
    )
  }

  test("R-5.4: a bugfix criterion that goes on in an indented line is read whole, and an edit there is found") {
    val bugfix =
      "# Bugfix Requirements Document\n\n### Expected Behavior (Correct)\n\n2.1 WHEN the file is saved\n" +
        "    THEN the system SHALL keep its permissions\n"
    val root = project(".kiro/specs/save/bugfix.md" -> bugfix)
    val before = SpecFormats.read(root).head.criteria.head
    assertEquals(before.text, "WHEN the file is saved THEN the system SHALL keep its permissions")
    Files.writeString(root.resolve(".kiro/specs/save/bugfix.md"), bugfix.replace("keep its", "drop its"))
    val after = SpecFormats.read(root).head
    assertEquals(after.edits.map(e => e.kind -> e.id), Vector("changed" -> before.id))
  }
