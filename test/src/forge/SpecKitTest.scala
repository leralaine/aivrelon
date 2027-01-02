package forge

import java.nio.file.{Files, Path}

/** The GitHub Spec Kit adapter (F5, R-5.4), without the `specify` program. */
class SpecKitTest extends munit.FunSuite:
  private val spec =
    """# Feature Specification: Pay
      |
      |**Feature Branch**: `001-pay`
      |
      |## User Scenarios & Testing *(mandatory)*
      |
      |### User Story 1 - Pay an order (Priority: P1)
      |
      |**Why this priority**: it is the shop.
      |
      |**Acceptance Scenarios**:
      |
      |1. **Given** an order, **When** it is paid, **Then** money is taken once
      |2. **Given** an order, **When** the bank refuses, **Then** a refusal is said
      |
      |---
      |
      |### User Story 2 - Get a receipt (Priority: P2)
      |
      |**Acceptance Scenarios**:
      |
      |1. **Given** a paid order, **When** it is done, **Then** a receipt is sent
      |
      |## Requirements *(mandatory)*
      |
      |### Functional Requirements
      |
      |- **FR-001**: System MUST take money once
      |- **FR-002**: System MUST send receipts
      |- **FR-002**: System MUST keep receipts
      |
      |## Success Criteria *(mandatory)*
      |
      |### Measurable Outcomes
      |
      |- **SC-001**: Nine of ten buyers pay in one minute
      |""".stripMargin

  private def project(): Path =
    val root = Files.createTempDirectory("aivrelon-speckit").toRealPath()
    Files.createDirectories(root.resolve(".specify/memory"))
    Files.createDirectories(root.resolve("specs/001-pay"))
    Files.writeString(root.resolve("specs/001-pay/spec.md"), spec)
    root

  test("R-5.4: stories, functional requirements and outcomes are read as requirements with criteria") {
    val found = SpecFormats.read(project()).head
    assertEquals(found.name, "001-pay")
    assertEquals(
      found.requirements.map(_.title),
      Vector(
        "Pay an order",
        "Get a receipt",
        "Functional requirements",
        "Measurable outcomes"
      )
    )
    assertEquals(found.requirements.map(_.criteria.size), Vector(2, 1, 3, 1))
    assertEquals(found.requirements(2).criteria.map(_.key), Vector("FR-001", "FR-002", "FR-002"))
    assertEquals(found.problems.map(_.message), Vector("FR-002 is used twice"))
  }

  test("R-5.1: a task gets the next numbered folder, and keeps it") {
    val root = project()
    assertEquals(SpecKit.folder(root, "issue-7"), "specs/002-issue-7")
    Files.createDirectories(root.resolve("specs/002-issue-7"))
    assertEquals(SpecKit.folder(root, "issue-7"), "specs/002-issue-7")
    assertEquals(SpecKit.folder(root, "014-named"), "specs/014-named")
    val layout = SpecKit.layout(root, "issue-8")
    assertEquals(
      layout.files,
      Vector("specs/003-issue-8/spec.md", "specs/003-issue-8/plan.md", "specs/003-issue-8/tasks.md")
    )
    val texts = Map("specs/003-issue-8/spec.md" -> spec.replace("- **FR-002**: System MUST keep receipts\n", ""))
    assertEquals(layout.check(texts.keys.toVector, texts.get), None)
    assert(layout.check(
      Vector.empty,
      _ => Some("# Feature Specification: Empty\n")
    ).exists(_.contains("nothing could")))
    assert(layout.check(texts.keys.toVector, _ => Some(spec)).exists(_.contains("used twice")))
  }

  test("a branch with a slash is one feature folder, the same at every stage") {
    val root = project()
    assertEquals(SpecKit.folder(root, "feature/login"), "specs/002-feature-login")
    Files.createDirectories(root.resolve("specs/002-feature-login"))
    assertEquals(SpecKit.folder(root, "feature/login"), "specs/002-feature-login")
    assertEquals(Kiro.layout(root, "feature/login").folder, ".kiro/specs/feature-login")
    assertEquals(SpecFormats.SpecsAdapter.layout(root, "feature/login").folder, "specs/feature-login")
  }
