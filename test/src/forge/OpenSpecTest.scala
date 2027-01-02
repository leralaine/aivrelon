package forge

import java.nio.file.{Files, Path}
import java.time.LocalDate

/** The OpenSpec adapter on a copy of a small OpenSpec project (F5, AC-5.2.1), without the `openspec` program. */
class OpenSpecTest extends munit.FunSuite:
  private val auth =
    """# auth Specification
      |
      |## Purpose
      |
      |Signing in to the shop with a password, and keeping people out who should not be in.
      |
      |## Requirements
      |
      |### Requirement: Sign in
      |The system SHALL let a person sign in with a password.
      |
      |#### Scenario: Right password
      |- **WHEN** the password is right
      |- **THEN** the person is signed in
      |
      |#### Scenario: Wrong password
      |- **WHEN** the password is wrong
      |- **THEN** an error is shown
      |
      |### Requirement: Sign out
      |The system SHALL end the session on sign out.
      |
      |#### Scenario: Sign out
      |- **WHEN** the person signs out
      |- **THEN** the session ends
      |
      |## Notes
      |
      |Kept after the requirements.
      |""".stripMargin

  private def project(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-openspec").toRealPath()
    (("openspec/specs/auth/spec.md" -> auth) +: files).foreach { (name, text) =>
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    root

  private def feature(root: Path, name: String) = SpecFormats.read(root).find(_.name == name).get

  test("AC-5.2.1: openspec/specs is read, a requirement per block and a criterion per scenario") {
    val root = project()
    val found = feature(root, "auth")
    assertEquals(found.format, SpecFormats.Format.OpenSpec)
    assertEquals(found.document, "openspec/specs/auth/spec.md")
    assertEquals(found.requirements.map(r => r.id -> r.title), Vector("R-1" -> "Sign in", "R-2" -> "Sign out"))
    assertEquals(
      found.criteria.map(c => c.id -> c.title),
      Vector(
        "AC-1.1" -> "Right password",
        "AC-1.2" -> "Wrong password",
        "AC-2.1" -> "Sign out"
      )
    )
    assertEquals(found.criteria(1).text, "- **WHEN** the password is wrong\n- **THEN** an error is shown")
    assertEquals(found.criteria(1).line, 16)
    assertEquals(found.problems, Vector.empty)
  }

  test("AC-5.2.1: the deltas of an active change are shown as the change leaves the capability") {
    val delta =
      """# Spec Delta
        |
        |## ADDED Requirements
        |
        |### Requirement: Two factors
        |The system SHALL ask for a code after the password.
        |
        |#### Scenario: Code asked
        |- **WHEN** the password is right
        |- **THEN** a code is asked
        |
        |## MODIFIED Requirements
        |
        |### Requirement: Sign in
        |The system SHALL let a person sign in with a password and a code.
        |
        |#### Scenario: Right password
        |- **WHEN** the password and the code are right
        |- **THEN** the person is signed in
        |
        |#### Scenario: Wrong password
        |- **WHEN** the password is wrong
        |- **THEN** an error is shown
        |
        |## REMOVED Requirements
        |
        |### Requirement: Sign out
        |**Reason**: sessions end by themselves
        |**Migration**: none
        |""".stripMargin
    val root = project()
    val before = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    Files.createDirectories(root.resolve("openspec/changes/add-2fa/specs/auth"))
    Files.writeString(root.resolve("openspec/changes/add-2fa/specs/auth/spec.md"), delta)
    val found = feature(root, "auth")
    assertEquals(found.document, "openspec/changes/add-2fa/specs/auth/spec.md")
    assertEquals(found.requirements.map(_.title), Vector("Sign in", "Two factors"))
    // Identities stay: the modified scenario keeps its number, the new one gets the next.
    assertEquals(found.criteria.find(_.title == "Right password").map(_.id), before.get("Right password"))
    assertEquals(found.criteria.find(_.title == "Code asked").map(_.id), Some("AC-3.1"))
    assertEquals(found.criteria.find(_.title == "Right password").map(_.origin), Some("add-2fa"))
    assertEquals(
      found.criteria.find(_.title == "Right password").map(_.file),
      Some("openspec/changes/add-2fa/specs/auth/spec.md")
    )
    assertEquals(
      found.edits.map(e => e.kind -> e.id).sorted,
      Vector(
        "added" -> "AC-3.1",
        "changed" -> before("Right password"),
        // The delta changes the requirement's SHALL text, which the other scenario checks too.
        "changed" -> before("Wrong password"),
        "removed" -> before("Sign out")
      ).sorted
    )
  }

  test("AC-5.2.1: a change is written and archived as OpenSpec does, identities kept") {
    val root = project()
    val ids = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    import OpenSpec.{Draft, DeltaDraft}
    val written = OpenSpec.writeChange(
      root,
      "add-2fa",
      "People should not get in with a stolen password alone, so a second factor is asked after it.",
      "- ADDED Two factors\n- RENAMED Sign out to Log out",
      Vector("Ask for the code", "Rename sign out"),
      Vector(
        DeltaDraft(
          "auth",
          added = Vector(Draft(
            "Two factors",
            "The system SHALL ask for a code after the password.",
            Vector("Code asked" -> Vector("**WHEN** the password is right", "**THEN** a code is asked"))
          )),
          renamed = Vector("Sign out" -> "Log out")
        ),
        DeltaDraft(
          "billing/invoices",
          added = Vector(Draft(
            "Invoice",
            "The system MUST send an invoice.",
            Vector("Paid" -> Vector("**WHEN** an order is paid", "**THEN** an invoice is sent"))
          )),
          purpose = "Invoices of the shop, sent by mail after each paid order, kept for ten years."
        )
      )
    )
    assertEquals(written.map(_.size), Right(4))
    assert(Files.readString(root.resolve("openspec/changes/add-2fa/proposal.md")).contains("## What Changes"))
    assert(Files.readString(root.resolve("openspec/changes/add-2fa/tasks.md")).contains("- [ ] 1.2 Rename sign out"))
    val proposed = feature(root, "auth")
    assertEquals(proposed.criteria.find(_.title == "Sign out").map(_.id), ids.get("Sign out"))
    assertEquals(proposed.requirements.map(_.title), Vector("Sign in", "Log out", "Two factors"))
    assertEquals(feature(root, "billing/invoices").criteria.map(_.id), Vector("AC-1.1"))
    val newId = proposed.criteria.find(_.title == "Code asked").get.id

    val archived = OpenSpec.archive(root, "add-2fa", LocalDate.of(2027, 1, 2))
    assert(archived.isRight, archived.toString)
    assert(!Files.exists(root.resolve("openspec/changes/add-2fa")))
    assert(Files.isDirectory(root.resolve("openspec/changes/archive/2027-01-02-add-2fa")))
    val spec = Files.readString(root.resolve("openspec/specs/auth/spec.md"))
    assert(spec.contains("### Requirement: Log out") && !spec.contains("Requirement: Sign out"), spec)
    assert(spec.indexOf("Requirement: Two factors") > spec.indexOf("Requirement: Log out"), spec)
    assert(spec.trim.endsWith("Kept after the requirements."), spec)
    val created = Files.readString(root.resolve("openspec/specs/billing/invoices/spec.md"))
    assert(created.startsWith("# billing/invoices Specification\n\n## Purpose\n\nInvoices of the shop"), created)
    val after = feature(root, "auth")
    assertEquals(after.document, "openspec/specs/auth/spec.md")
    assertEquals(after.criteria.find(_.title == "Sign out").map(_.id), ids.get("Sign out"))
    assertEquals(after.criteria.find(_.title == "Code asked").map(_.id), Some(newId))
    assertEquals(after.criteria.find(_.title == "Wrong password").map(_.id), ids.get("Wrong password"))
  }

  test("a delta that cannot be archived is refused whole, and its errors are named") {
    val bad =
      """## MODIFIED Requirements
        |
        |### Requirement: Sign in
        |The system SHALL let a person sign in.
        |
        |#### Scenario: Right password
        |- **WHEN** the password is right
        |- **THEN** the person is signed in
        |
        |### Requirement: Nowhere
        |The system SHALL do nothing.
        |
        |#### Scenario: None
        |- **WHEN** nothing
        |- **THEN** nothing
        |""".stripMargin
    val root = project("openspec/changes/bad/specs/auth/spec.md" -> bad)
    val refused = OpenSpec.archive(root, "bad", LocalDate.of(2027, 1, 2))
    assert(refused.left.exists(_.contains("leaves out the scenario \"Wrong password\"")), refused.toString)
    assert(refused.left.exists(_.contains("\"Nowhere\" is not in auth")), refused.toString)
    assert(Files.isDirectory(root.resolve("openspec/changes/bad")))
    assertEquals(Files.readString(root.resolve("openspec/specs/auth/spec.md")), auth)
    // In the Passport the change is not shown, and why is named.
    val losses = feature(root, "auth").losses.map(_.what)
    assert(losses.exists(_.contains("the change bad is not shown")), losses.toString)
  }

  test("the rules of OpenSpec: order, matching, renamed and removed, new specs") {
    val spec = OpenSpec.parseSpec("s.md", auth)
    def delta(text: String) = OpenSpec.parseDelta("d.md", text, "c")
    val renamedThenModified = delta(
      """## RENAMED Requirements
        |- FROM: `### Requirement: Sign out`
        |- TO: `### Requirement: Log out`
        |
        |## MODIFIED Requirements
        |
        |### Requirement: Log out
        |The system SHALL end the session.
        |
        |#### Scenario: Sign out
        |- **WHEN** the person logs out
        |- **THEN** the session ends
        |""".stripMargin
    )
    val applied = OpenSpec.applyDelta("auth", Some(spec), renamedThenModified, "c")
    assertEquals(applied.map(_._1.blocks.map(_.name)), Right(Vector("Sign in", "Log out")))
    val oldName = delta(
      "## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Log out`\n\n## MODIFIED Requirements\n\n### Requirement: Sign out\nSHALL x\n\n#### Scenario: Sign out\n- **WHEN** a\n- **THEN** b\n"
    )
    assert(OpenSpec.applyDelta("auth", Some(spec), oldName, "c").left.exists(_.exists(_.contains("new name"))))
    // Only ADDED makes a new spec.
    assert(OpenSpec.applyDelta("new", None, renamedThenModified, "c").left.exists(_.exists(_.contains("only ADDED"))))
    // Removing what is not there is a warning; adding what is there differently is an error.
    val removed = delta("## REMOVED Requirements\n- `### Requirement: Gone`\n")
    assertEquals(OpenSpec.applyDelta("auth", Some(spec), removed, "c").map(_._2.size), Right(1))
    val added = delta(
      "## ADDED Requirements\n\n### Requirement: Sign in\nSHALL other\n\n#### Scenario: x\n- **WHEN** a\n- **THEN** b\n"
    )
    assert(OpenSpec.applyDelta("auth", Some(spec), added, "c").left.exists(_.exists(_.contains("already"))))
    // A requirement without a scenario is not taken.
    val bare = delta("## ADDED Requirements\n\n### Requirement: Bare\nThe system SHALL be.\n")
    assert(OpenSpec.applyDelta(
      "auth",
      Some(spec),
      bare,
      "c"
    ).left.exists(_.exists(_.contains("no \"#### Scenario:\""))))
    // Matching is by the trimmed name, exactly.
    val cased = delta("## REMOVED Requirements\n- `### Requirement: sign in`\n")
    assertEquals(OpenSpec.applyDelta("auth", Some(spec), cased, "c").map(_._1.blocks.size), Right(2))
    // Headings inside code are not read.
    val fenced = OpenSpec.parseSpec("f.md", "## Requirements\n\n```\n### Requirement: Fake\n```\n")
    assertEquals(fenced.blocks, Vector.empty)
    // What a delta has outside its sections is named.
    assertEquals(delta("Some words.\n\n## ADDED Requirements\n").losses.map(_.line), Vector(1))
    assertEquals(
      delta("## RENAMED Requirements\n- FROM: `### Requirement: A`\n").losses.map(_.what),
      Vector(
        "FROM \"A\" has no TO"
      )
    )
  }

  test("two changes of one requirement are named, and the Passport shows the later") {
    def modified(words: String) =
      s"## MODIFIED Requirements\n\n### Requirement: Sign out\nThe system SHALL $words.\n\n#### Scenario: Sign out\n- **WHEN** the person signs out\n- **THEN** $words\n"
    val root = project(
      "openspec/changes/a-first/specs/auth/spec.md" -> modified("end the session"),
      "openspec/changes/b-second/specs/auth/spec.md" -> modified("forget the person")
    )
    val found = feature(root, "auth")
    assert(found.losses.exists(_.what.contains("changed by both a-first and b-second")), found.losses.toString)
    assert(found.criteria.exists(_.text.contains("forget the person")))
  }

  test("R-5.1: the propose layout checks the deltas the AI wrote") {
    val root = project()
    val layout = OpenSpec.layout(root, "task-1")
    assertEquals(layout.folder, "openspec/changes/task-1")
    val proposal = "openspec/changes/task-1/proposal.md" -> "## Why\n\nBecause.\n\n## What Changes\n\n- x\n"
    val good = "openspec/changes/task-1/specs/auth/spec.md" ->
      "## ADDED Requirements\n\n### Requirement: Lock\nThe system SHALL lock after five tries.\n\n#### Scenario: Five tries\n- **WHEN** five passwords are wrong\n- **THEN** the account is locked\n"
    def check(files: (String, String)*) =
      val all = files.toMap
      layout.check(all.keys.toVector, name => all.get(name).orElse(SpecFormats.text(root.resolve(name))))
    assertEquals(check(proposal, good), None)
    assert(check(proposal).exists(_.contains("at least one delta")))
    assert(check(good).exists(_.contains("## Why")))
    val bad = good._1 -> good._2.replace("## ADDED", "## MODIFIED")
    assert(check(proposal, bad).exists(_.contains("\"Lock\" is not in auth")), check(proposal, bad).toString)
  }

  test("a scenario of the main spec changed in aivrelon goes into a MODIFIED requirement of the task's change") {
    val root = project()
    val wrong = feature(root, "auth").criteria.find(_.title == "Wrong password").get
    assert(SpecFormats.change(root, "auth", wrong.id, "- **WHEN** it is wrong\n- **THEN** say so").left.exists(
      _.contains("name the change")
    ))
    val done = SpecFormats.change(root, "auth", wrong.id, "- **WHEN** it is wrong\n- **THEN** say so", Some("clearer"))
    assert(done.isRight, done.toString)
    assertEquals(Files.readString(root.resolve("openspec/specs/auth/spec.md")), auth)
    val delta = Files.readString(root.resolve("openspec/changes/clearer/specs/auth/spec.md"))
    assert(delta.contains("## MODIFIED Requirements") && delta.contains("#### Scenario: Right password"), delta)
    assert(Files.readString(root.resolve("openspec/changes/clearer/proposal.md")).contains("## Why"))
    // The change archives cleanly.
    assert(OpenSpec.archive(root, "clearer", LocalDate.of(2027, 1, 2)).isRight)
    assert(Files.readString(root.resolve("openspec/specs/auth/spec.md")).contains("- **THEN** say so"))
    assertEquals(feature(root, "auth").criteria.find(_.title == "Wrong password").map(_.id), Some(wrong.id))
  }

  test("a change that only removes and renames is archived, and the Workbench can pick it") {
    val delta =
      "## REMOVED Requirements\n\n### Requirement: Sign in\n**Reason**: gone\n\n## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Log out`\n"
    val root = project("openspec/changes/trim/specs/auth/spec.md" -> delta)
    assertEquals(OpenSpec.active(root), Vector("trim"))
    assert(OpenSpec.archive(root, "trim", LocalDate.of(2027, 1, 2)).isRight)
    val spec = Files.readString(root.resolve("openspec/specs/auth/spec.md"))
    assert(!spec.contains("Requirement: Sign in") && spec.contains("Requirement: Log out"), spec)
    assertEquals(OpenSpec.active(root), Vector.empty)
  }

  test("a rename taken once is not taken again: a new requirement under the old name keeps its own identity") {
    val root = project()
    val ids = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    val delta =
      "## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Log out`\n\n## ADDED Requirements\n\n### Requirement: Sign out\nThe system SHALL ask before signing out.\n\n#### Scenario: Asked\n- **WHEN** the person signs out\n- **THEN** a question is asked\n"
    Files.createDirectories(root.resolve("openspec/changes/ask/specs/auth"))
    Files.writeString(root.resolve("openspec/changes/ask/specs/auth/spec.md"), delta)
    def now = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    val first = now
    assertEquals(first.get("Sign out"), ids.get("Sign out"))
    assertEquals(now, first)
    assertEquals(now, first)
  }

  test("a branch with a slash is one change folder, in lower case") {
    assertEquals(OpenSpec.layout(project(), "Feature/Login").folder, "openspec/changes/feature-login")
  }

  test("a scenario of a requirement the change renames is changed under its new name") {
    val rename = "## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Log out`\n"
    val root = project("openspec/changes/rename/specs/auth/spec.md" -> rename)
    val out = feature(root, "auth").criteria.find(_.title == "Sign out").get
    val done = SpecFormats.change(
      root,
      "auth",
      out.id,
      "- **WHEN** the person logs out\n- **THEN** the session ends",
      Some("rename")
    )
    assert(done.isRight, done.toString)
    val delta = Files.readString(root.resolve("openspec/changes/rename/specs/auth/spec.md"))
    assert(delta.contains("### Requirement: Log out") && delta.contains("the person logs out"), delta)
    assertEquals(
      feature(root, "auth").criteria.find(_.title == "Sign out").map(c => c.id -> c.text),
      Some(
        out.id -> "- **WHEN** the person logs out\n- **THEN** the session ends"
      )
    )
    assert(OpenSpec.archive(root, "rename", LocalDate.of(2027, 1, 2)).isRight)
  }

  test("a change of the SHALL text of a requirement is an edit of its scenarios, and their proof goes out of date") {
    val root = project()
    val ids = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    val spec = root.resolve("openspec/specs/auth/spec.md")
    Files.writeString(spec, auth.replace("sign in with a password.", "sign in with a password of twelve letters."))
    val edits = feature(root, "auth").edits
    assertEquals(edits.map(_.id).sorted, Vector(ids("Right password"), ids("Wrong password")).sorted)
    assert(edits.head.diff.contains("twelve letters"), edits.head.diff)
  }

  test("a scenario left after its twin is deleted keeps its identity over repeated reads") {
    val twins = auth.replace(
      "#### Scenario: Wrong password\n- **WHEN** the password is wrong\n- **THEN** an error is shown\n",
      "#### Scenario: Wrong password\n- **WHEN** the password is right\n- **THEN** the person is signed in\n"
    )
    val root = project()
    val spec = root.resolve("openspec/specs/auth/spec.md")
    Files.writeString(spec, twins)
    val ids = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    Files.writeString(
      spec,
      twins.replace(
        "#### Scenario: Right password\n- **WHEN** the password is right\n- **THEN** the person is signed in\n\n",
        ""
      )
    )
    val once = feature(root, "auth").criteria.find(_.title == "Wrong password").map(_.id)
    assertEquals(once, ids.get("Wrong password"))
    assertEquals(feature(root, "auth").criteria.find(_.title == "Wrong password").map(_.id), once)
    assertEquals(feature(root, "auth").criteria.find(_.title == "Wrong password").map(_.id), once)
  }

  test("a scenario heading in a fenced example is no scenario") {
    val example = auth.replace(
      "The system SHALL end the session on sign out.\n",
      "The system SHALL end the session on sign out.\n\n```markdown\n#### Scenario: Not one\n- **WHEN** shown\n```\n"
    )
    val block = OpenSpec.parseSpec("spec.md", example).blocks.find(_.name == "Sign out").get
    assertEquals(block.scenarios.map(_.name), Vector("Sign out"))
    assert(block.body.contains("#### Scenario: Not one"), block.body)
  }

  test("a rename to a name with a dollar or a backslash keeps it as written") {
    val rename =
      "## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Charge $5 at C:\\temp`\n"
    val root = project("openspec/changes/rename/specs/auth/spec.md" -> rename)
    assert(feature(root, "auth").criteria.exists(_.title == "Sign out"))
    assert(OpenSpec.archive(root, "rename", LocalDate.of(2027, 1, 2)).isRight)
    val spec = Files.readString(root.resolve("openspec/specs/auth/spec.md"))
    assert(spec.contains("### Requirement: Charge $5 at C:\\temp\n"), spec)
  }

  test("requirements whose names differ only in case keep their identities when they swap places") {
    def req(name: String, what: String) =
      s"### Requirement: $name\nThe system SHALL $what.\n\n#### Scenario: $name works\n- **WHEN** $what\n- **THEN** done\n"
    val (upper, lower) = (req("Admin", "let admins in"), req("admin", "log admin actions"))
    def spec(reqs: String*) = "# auth Specification\n\n## Purpose\n\nAdmins.\n\n## Requirements\n\n" +
      reqs.mkString("\n")
    val root = project("openspec/specs/auth/spec.md" -> spec(upper, lower))
    val ids = feature(root, "auth").criteria.map(c => c.title -> c.id).toMap
    Files.writeString(root.resolve("openspec/specs/auth/spec.md"), spec(lower, upper))
    val now = feature(root, "auth")
    assertEquals(now.criteria.map(c => c.title -> c.id).toMap, ids)
    assertEquals(now.edits, Vector.empty)
  }

  test("an archive that fails after writing the specs puts them back, and the change stays active") {
    val rename =
      "## RENAMED Requirements\n- FROM: `### Requirement: Sign out`\n- TO: `### Requirement: Log out`\n\n" +
        "## ADDED Requirements\n\n### Requirement: Sign out\nThe system SHALL sign out everywhere.\n\n" +
        "#### Scenario: Everywhere\n- **WHEN** the person signs out\n- **THEN** every session ends\n"
    val added = "## ADDED Requirements\n\n### Requirement: Cart\nThe system SHALL keep a cart.\n\n" +
      "#### Scenario: Kept\n- **WHEN** an item is added\n- **THEN** it is in the cart\n"
    val root = project(
      "openspec/changes/move/specs/auth/spec.md" -> rename,
      "openspec/changes/move/specs/cart/spec.md" -> added
    )
    // A file where the archive folder should be: nothing can be moved there.
    Files.writeString(root.resolve("openspec/changes/archive"), "not a folder")
    val failed = OpenSpec.archive(root, "move", LocalDate.of(2027, 1, 2))
    assert(failed.left.exists(_.startsWith("Not archived")), failed.toString)
    assertEquals(Files.readString(root.resolve("openspec/specs/auth/spec.md")), auth)
    assert(!Files.exists(root.resolve("openspec/specs/cart/spec.md")))
    assert(Files.isDirectory(root.resolve("openspec/changes/move")))
    // The archive folder locked: the specs are written, then the move fails, and they are put back.
    Files.delete(root.resolve("openspec/changes/archive"))
    val archive = Files.createDirectories(root.resolve("openspec/changes/archive"))
    assume(archive.toFile.setWritable(false), "the folder can be made read-only")
    try
      val locked = OpenSpec.archive(root, "move", LocalDate.of(2027, 1, 2))
      assert(locked.left.exists(_.startsWith("Not archived")), locked.toString)
      assertEquals(Files.readString(root.resolve("openspec/specs/auth/spec.md")), auth)
      assert(!Files.exists(root.resolve("openspec/specs/cart/spec.md")))
    finally archive.toFile.setWritable(true)
    assert(OpenSpec.archive(root, "move", LocalDate.of(2027, 1, 2)).isRight)
    assert(Files.readString(root.resolve("openspec/specs/auth/spec.md")).contains("### Requirement: Log out"))
  }

  test("a spec or a delta that cannot be read is not taken as missing: nothing is archived") {
    val added = "## ADDED Requirements\n\n### Requirement: Cart\nThe system SHALL keep a cart.\n\n" +
      "#### Scenario: Kept\n- **WHEN** an item is added\n- **THEN** it is in the cart\n"
    val root = project("openspec/changes/cart/specs/auth/spec.md" -> added)
    val spec = root.resolve("openspec/specs/auth/spec.md")
    val broken = Array[Byte](0xc3.toByte, 0x28, 0x0a)
    Files.write(spec, broken)
    val refused = OpenSpec.archive(root, "cart", LocalDate.of(2027, 1, 2))
    assert(refused.left.exists(_.contains("openspec/specs/auth/spec.md cannot be read")), refused.toString)
    assertEquals(Files.readAllBytes(spec).toVector, broken.toVector)
    assert(Files.isDirectory(root.resolve("openspec/changes/cart")))
    Files.writeString(spec, auth)
    val delta = root.resolve("openspec/changes/cart/specs/other/spec.md")
    Files.createDirectories(delta.getParent)
    Files.write(delta, broken)
    val again = OpenSpec.archive(root, "cart", LocalDate.of(2027, 1, 2))
    assert(again.left.exists(_.contains("changes/cart/specs/other/spec.md cannot be read")), again.toString)
    assertEquals(Files.readString(spec), auth)
  }

  test("a change through aivrelon refuses a delta of the task that cannot be read, and leaves it as it is") {
    val root = project()
    val id = feature(root, "auth").criteria.find(_.title == "Sign out").get.id
    val delta = root.resolve("openspec/changes/later/specs/auth/spec.md")
    Files.createDirectories(delta.getParent)
    val broken = Array[Byte](0xc3.toByte, 0x28, 0x0a)
    Files.write(delta, broken)
    val done = SpecFormats.change(root, "auth", id, "- **WHEN** the person logs out\n- **THEN** it ends", Some("later"))
    assert(done.left.exists(_.contains("cannot be read")), done.toString)
    assertEquals(Files.readAllBytes(delta).toVector, broken.toVector)
  }
