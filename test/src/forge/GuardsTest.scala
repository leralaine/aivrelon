package forge

import java.nio.file.{Files, Path}
import Guards.{Failure, Limits, Spent, Trial, Weaker}

/** The guards of automatic fixing on files of a folder: the lock, weaker checks, kinds of failure, limits, findings. */
class GuardsTest extends munit.FunSuite:
  private val requirements =
    "# Pay\n\n## R-1 Paying\n\n- AC-1.1 Two doubled is four\n- AC-1.2 Nothing is refused\n"
  private val test =
    """class PayTest extends munit.FunSuite:
      |  // spec: pay/AC-1.1
      |  test("doubles") {
      |    val got = Pay.double(2)
      |    assertEquals(got, 4)
      |    assert(got > 0)
      |  }
      |
      |  test("other") {
      |    assertEquals(1, 1)
      |  }
      |""".stripMargin

  private def folder(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-guards").toRealPath()
    files.foreach((name, text) => write(root, name, text))
    root

  private def write(root: Path, name: String, text: String): Unit =
    Files.createDirectories(root.resolve(name).getParent)
    Files.writeString(root.resolve(name), text)

  private val names = Vector("specs/pay/requirements.md", "test/PayTest.scala", "src/Pay.scala")

  private def project: Path =
    folder(names(0) -> requirements, names(1) -> test, names(2) -> "object Pay:\n  def double(n: Int) = n * 2\n")

  private def result(root: Path, name: String, state: TestState, line: Int) =
    TestResult(Some(root.resolve("test/PayTest.scala")), name, state, 1, "", Some(line))

  // spec: aivrelon-180/AC-1.1
  test("the lock keeps each criterion's tests and their result on the base version") {
    val root = project
    val base =
      Vector(result(root, "PayTest > doubles", TestState.Passed, 3), result(root, "other", TestState.Passed, 9))
    val lock = Guards.lock(root, names, Some(base), "abc1234", 5)
    assertEquals(lock.criteria, Vector("pay/AC-1.1", "pay/AC-1.2"))
    val doubles = lock.checks.find(_.criterion == "pay/AC-1.1").get
    assertEquals(doubles.file, "test/PayTest.scala")
    assertEquals(doubles.text, "Two doubled is four")
    // Only the test the mark names is the criterion's, with the result it had on the base version.
    assertEquals(doubles.tests, Vector(Guards.Test("PayTest > doubles", "passed")))
    assert(doubles.body.contains("assertEquals(got, 4)") && !doubles.body.contains("other"), doubles.body)
    // A criterion no test names yet is locked without one.
    assertEquals(lock.checks.find(_.criterion == "pay/AC-1.2").map(_.file), Some(""))
    // Without a run the names come from the declarations.
    assertEquals(
      Guards.lock(root, names, None, "abc", 5).checks.head.tests,
      Vector(Guards.Test("doubles", "not run"))
    )
    // A test that comes later is locked as new: failing on the base version is expected of it.
    write(
      root,
      "test/RefuseTest.scala",
      "class RefuseTest:\n  // spec: pay/AC-1.2\n  test(\"refuses nothing\") {\n    assert(true)\n  }\n"
    )
    val more = Guards.extend(lock, root, names :+ "test/RefuseTest.scala")
    val refuse = more.checks.filter(_.criterion == "pay/AC-1.2")
    assertEquals(
      refuse.map(one => one.file -> one.tests),
      Vector("test/RefuseTest.scala" -> Vector(Guards.Test("refuses nothing", "new")))
    )
  }

  // spec: aivrelon-180/AC-2.1
  test("a removed test, a skip, a removed assertion or a changed expected value is a weaker check; a fix is not") {
    val root = project
    val lock = Guards.lock(root, names, None, "abc", 5)
    def after(text: String) =
      write(root, "test/PayTest.scala", text)
      Guards.weaker(lock, root, names)
    // The code changes and a new assertion is added: nothing is weaker.
    write(root, "src/Pay.scala", "object Pay:\n  def double(n: Int) = n + n\n")
    assertEquals(
      after(test.replace("    assert(got > 0)\n", "    assert(got > 0)\n    assert(got < 10)\n")),
      Vector.empty
    )
    assertEquals(after(test).map(_.kind), Vector.empty)

    val removed = after(test.replace("    assertEquals(got, 4)\n", ""))
    assertEquals(removed.map(_.kind), Vector(Weaker.Assertion))
    assertEquals(removed.head.detail, "assertEquals(got, 4)")
    assert(removed.head.diff.contains("-    assertEquals(got, 4)"), removed.head.diff)
    assertEquals(removed.head.text, "Two doubled is four")

    val changed = after(test.replace("assertEquals(got, 4)", "assertEquals(got, 5)"))
    assertEquals(changed.map(_.kind), Vector(Weaker.Expected))
    assertEquals(changed.head.detail, "assertEquals(got, 4) → assertEquals(got, 5)")

    // A value the assertion uses, changed on its own line, needs the person too.
    val input = after(test.replace("val got = Pay.double(2)", "val got = Pay.double(3)"))
    assertEquals(input.map(one => one.kind -> one.detail), Vector(Weaker.Changed -> "val got = Pay.double(2)"))
    assertEquals(
      after(test.replace("test(\"doubles\")", "test(\"doubles\".ignore)")).map(_.kind),
      Vector(Weaker.Skipped)
    )
    assertEquals(
      after(test.replace("    val got", "    assume(false)\n    val got")).map(_.kind),
      Vector(Weaker.Skipped)
    )
    // The mark is gone with its test: every check of the criterion in the file is gone.
    val gone = after(test.replace("  // spec: pay/AC-1.1\n", ""))
    assertEquals(
      gone.map(one => one.kind -> one.detail),
      Vector(Weaker.Removed -> "no part of the file names the criterion any more")
    )
    // A runner's name found by its line only, which never stood in the text, is not taken as removed.
    val byLine = lock.copy(checks =
      lock.checks.map(one => one.copy(tests = one.tests :+ Guards.Test("forge.PayTest.x", "passed")))
    )
    assertEquals(
      after(test.replace("    assert(got > 0)\n", "    assert(got > 0)\n    assert(got == 4)\n")),
      Vector.empty
    )
    assertEquals(Guards.weaker(byLine, root, names).map(_.kind), Vector.empty)
    Files.delete(root.resolve("test/PayTest.scala"))
    assertEquals(Guards.weaker(lock, root, names).map(_.detail), Vector("the test file is gone"))
    assert(Guards.decision(removed).startsWith("Needs your decision"), Guards.decision(removed))
    assert(Guards.shown(removed).startsWith("pay/AC-1.1: Two doubled is four\n  test/PayTest.scala: assertion removed"))
  }

  // spec: aivrelon-180/AC-2.1
  test("an assertion over several lines is compared whole; a test body in braces is not one assertion") {
    val multi = "// spec: pay/AC-1.1\ntest(\"should double\") {\n  assertEquals(\n    Pay.double(2),\n    4\n  )\n}\n"
    val root = folder(names(0) -> requirements, "test/PayTest.scala" -> multi)
    val files = Vector(names(0), "test/PayTest.scala")
    val lock = Guards.lock(root, files, None, "abc", 5)
    assertEquals(Guards.assertions(multi).last, "assertEquals( Pay.double(2), 4 )")
    assertEquals(Guards.assertions("expect(got)\n  .toBe(4)\nother()\n"), Vector("expect(got) .toBe(4)"))
    write(root, "test/PayTest.scala", multi.replace("    4\n", "    5\n"))
    assertEquals(Guards.weaker(lock, root, files).map(_.kind), Vector(Weaker.Expected))
    write(root, "test/PayTest.scala", multi.replace("  )\n", "  )\n  assert(Pay.double(0) == 0)\n"))
    assertEquals(
      Guards.weaker(lock, root, files),
      Vector.empty,
      "an added assertion in a test named should… is no loss"
    )
  }

  // spec: aivrelon-180/AC-2.1
  test("a locked test that ran skipped is a weaker check, one skipped on the base version is not") {
    val root = project
    val base = Vector(result(root, "PayTest > doubles", TestState.Passed, 3))
    val lock = Guards.lock(root, names, Some(base), "abc", 5)
    val skipped = Vector(result(root, "PayTest > doubles", TestState.Skipped, 3))
    assertEquals(Guards.skippedNow(lock, root, names, skipped).map(_.kind), Vector(Weaker.Skipped))
    val before = Guards.lock(root, names, Some(skipped), "abc", 5)
    assertEquals(Guards.skippedNow(before, root, names, skipped), Vector.empty)
    // A run with results that leaves the locked test out: it did not run; a run without results tells nothing.
    val other = Vector(result(root, "other", TestState.Passed, 9))
    assertEquals(
      Guards.missingNow(lock, root, names, other).map(one => one.kind -> one.detail),
      Vector(Weaker.Removed -> "PayTest > doubles did not run")
    )
    assertEquals(Guards.missingNow(lock, root, names, Vector.empty), Vector.empty)
    assertEquals(Guards.missingNow(lock, root, names, base), Vector.empty)
    val absent = Guards.allow(lock, root, names, Guards.missingNow(lock, root, names, other), "c0ffee", 9)
    assertEquals(Guards.missingNow(absent, root, names, other), Vector.empty)
    // Names taken from the declarations (no run at the lock) are never counted as missing.
    assertEquals(Guards.missingNow(Guards.lock(root, names, None, "abc", 5), root, names, other), Vector.empty)
    // Allowed once, the same skip is not asked about again; the record keeps the base result.
    val allowed = Guards.allow(lock, root, names, Guards.skippedNow(lock, root, names, skipped), "c0ffee", 9)
    assertEquals(allowed.checks.head.tests, Vector(Guards.Test("PayTest > doubles", "passed; skip allowed")))
    assertEquals(Guards.skippedNow(allowed, root, names, skipped), Vector.empty)
  }

  // spec: aivrelon-180/AC-1.1
  test("a test added to a part already locked is locked too, and weakening it later is caught") {
    val whole = "// spec: pay/AC-1.2\nclass RefuseTest:\n  test(\"a\") {\n    assert(true)\n  }\n"
    val root = folder(names(0) -> requirements, "test/RefuseTest.scala" -> whole)
    val files = Vector(names(0), "test/RefuseTest.scala")
    val lock = Guards.lock(root, files, None, "abc", 5)
    val added = whole + "\n  test(\"b\") {\n    assertEquals(Pay.refused, 0)\n  }\n"
    write(root, "test/RefuseTest.scala", added)
    val more = Guards.extend(lock, root, files)
    val part = more.checks.find(_.criterion == "pay/AC-1.2").get
    assertEquals(part.tests, Vector(Guards.Test("a", "not run"), Guards.Test("b", "new")))
    assert(part.body.contains("assertEquals(Pay.refused, 0)"), part.body)
    write(root, "test/RefuseTest.scala", added.replace("assertEquals(Pay.refused, 0)", "assertEquals(Pay.refused, 1)"))
    assertEquals(Guards.weaker(more, root, files).map(_.kind), Vector(Weaker.Expected))
    // A part that lost something keeps its lock when extended.
    assertEquals(Guards.extend(more, root, files), more)
  }

  // spec: aivrelon-180/AC-2.2
  test("an allowed weaker check is locked as it is now and recorded with its commit") {
    val root = project
    val lock = Guards.lock(root, names, None, "abc", 5)
    write(root, "test/PayTest.scala", test.replace("    assertEquals(got, 4)\n", ""))
    val found = Guards.weaker(lock, root, names)
    val allowed = Guards.allow(lock, root, names, found, "def5678", 9)
    assertEquals(allowed.allowed.map(one => (one.criterion, one.commit)), Vector("pay/AC-1.1" -> "def5678"))
    assert(allowed.allowed.head.what.startsWith("assertion removed"), allowed.allowed.head.what)
    assertEquals(Guards.weaker(allowed, root, names), Vector.empty)
    // A further weakening is caught again.
    write(
      root,
      "test/PayTest.scala",
      test.replace("    assertEquals(got, 4)\n", "").replace("    assert(got > 0)\n", "")
    )
    assertEquals(Guards.weaker(allowed, root, names).map(_.kind), Vector(Weaker.Assertion))
  }

  // spec: aivrelon-180/AC-3.1
  test("test files are told apart from code") {
    assertEquals(
      Guards.split(Vector("src/Pay.scala", "test/src/forge/PayTest.scala", "specs/x/done.md", "tests/test_pay.py")),
      (Vector("test/src/forge/PayTest.scala", "tests/test_pay.py"), Vector("src/Pay.scala", "specs/x/done.md"))
    )
  }

  // spec: aivrelon-180/AC-4.1
  test("limits come from the level of control, and reaching one stops with what was tried") {
    assertEquals(Limits.of("Approved"), Limits.usual)
    assert(Limits.of("Fast").rounds > Limits.usual.rounds && Limits.of("Step by step").rounds == 1)
    val limits = Limits(3, 10, 5)
    assertEquals(Guards.reached(limits, Spent(60_000, 4_999)), None)
    assertEquals(Guards.reached(limits, Spent(60_000, 5_000)), Some("5k tokens (about 5k used)"))
    assertEquals(Guards.reached(limits, Spent(600_000, 0)), Some("10 minutes (10 used)"))
    assertEquals(Guards.tokens("abcd", "efgh"), 2L)
    val words = Guards.stop("10 minutes", Vector("round 1: an error of the code: 0 of 1 passed"))
    assert(words.startsWith("Limit reached: 10 minutes"), words)
    assert(words.contains("What was tried:\nround 1: an error of the code"), words)
  }

  // spec: aivrelon-180/AC-5.1
  test(
    "kinds of failure: a missing dependency, an error of the code, a broken build; the same failure looks the same"
  ) {
    val module =
      Trial("the run broke", Some(false), log = "E   ModuleNotFoundError: No module named 'requests'", broke = true)
    assertEquals(Guards.kind(module), Failure.Dependency)
    val failing = Trial(
      "0 of 1 passed",
      Some(false),
      Vector(TestResult(Some(Path.of("/p/t/PayTest.scala")), "doubles", TestState.Failed, 1, "4 != 5", Some(3)))
    )
    assertEquals(Guards.kind(failing), Failure.Code)
    val broken = Trial("the run broke", Some(false), log = "[error] Pay.scala:3:7: type mismatch", broke = true)
    assertEquals(Guards.kind(broken), Failure.Build)
    assertEquals(Guards.kind(Trial.from("1 of 1 failed" -> Some(false))), Failure.Code)
    assertEquals(Guards.kind(Trial.from("No Maven, Gradle or pytest tests found here" -> None)), Failure.Build)
    // Numbers (times, lines) do not make two failures different.
    assertEquals(
      Guards.signature(Failure.Build, broken),
      Guards.signature(Failure.Build, broken.copy(log = "[error] Pay.scala:9:2: type mismatch"))
    )
    assertNotEquals(Guards.signature(Failure.Code, failing), Guards.signature(Failure.Build, broken))
  }

  // spec: aivrelon-180/AC-5.2
  test("a test that fails and then passes on the same version is flaky; one that fails twice is a real failure") {
    val root = Path.of("/p")
    val file = root.resolve("t/PayTest.scala")
    def one(state: TestState) = TestResult(Some(file), "doubles", state, 1, "", Some(3))
    val failed = Trial("0 of 1 passed", Some(false), Vector(one(TestState.Failed)))
    var asked = Option.empty[Vector[String]]
    val flaky = Guards.judge(
      root,
      failed,
      files => { asked = files; Trial("1 of 1 passed", Some(true), Vector(one(TestState.Passed))) }
    )
    assertEquals((flaky.failure, flaky.flaky), (Some(Failure.Flaky), Vector("doubles")))
    // Only the files of the failed tests run again.
    assertEquals(asked, Some(Vector("t/PayTest.scala")))
    val real = Guards.judge(root, failed, _ => failed)
    assertEquals((real.failure, real.flaky), (Some(Failure.Code), Vector.empty))
    // A retry that finds a dependency missing tells the kind, with its log.
    val missing = Trial("the run broke", Some(false), log = "Could not resolve dependencies for project", broke = true)
    val infra = Guards.judge(root, failed, _ => missing)
    assertEquals((infra.failure, infra.trial.log), (Some(Failure.Dependency), missing.log))
    val passed = Trial("1 of 1 passed", Some(true))
    assertEquals(Guards.judge(root, passed, _ => fail("a passing run is not run again")).failure, None)
  }

  // spec: aivrelon-180/AC-6.1
  test("a finding of the second model counts only with a known criterion, a known file and a reproduction") {
    val said =
      """{"findings": [
        |{"criterion": "AC-1.1", "file": "src/Pay.scala", "reproduce": "Pay.double(3) gives 5, not 6", "problem": "adds two"},
        |{"criterion": "pay/AC-1.1", "file": "src/Pay.scala", "reproduce": "", "problem": "looks wrong"},
        |{"criterion": "", "file": "src/Pay.scala", "reproduce": "run the tests", "problem": "style"},
        |{"criterion": "pay/AC-9.9", "file": "src/Pay.scala", "reproduce": "run the tests", "problem": "?"},
        |{"criterion": "pay/AC-1.1", "file": "src/Other.scala", "reproduce": "run the tests", "problem": "?"}
        |]}""".stripMargin
    val (found, dropped) = Guards.findings(said, Set("pay/AC-1.1", "pay/AC-1.2"), Set("src/Pay.scala"))
    assertEquals(
      found,
      Vector(Guards.Finding("pay/AC-1.1", "src/Pay.scala", "Pay.double(3) gives 5, not 6", "adds two"))
    )
    assertEquals(dropped, 4)
    assertEquals(Guards.findings("I think it is fine.", Set("pay/AC-1.1"), Set("src/Pay.scala")), (Vector.empty, 0))
  }

  // spec: aivrelon-180/AC-6.2
  test("the second model's silence or agreement is never called proof") {
    val quiet = Guards.opinion("Codex", Vector.empty, 1)
    assert(quiet.contains("That is no proof"), quiet)
    val found = Guards.opinion("Codex", Vector(Guards.Finding("pay/AC-1.1", "src/Pay.scala", "run it", "adds")), 0)
    assert(found.contains("not proof"), found)
    Vector(quiet, found).foreach(words =>
      assert(!words.toLowerCase.matches(".*\\b(verified|proved|confirmed|agree\\w*)\\b.*"), words)
    )
  }

  test("the guards of a run are kept and read back") {
    val root = project
    val record = Guards.Record(
      Some(Guards.allow(Guards.lock(root, names, None, "abc", 5), root, names, Vector.empty, "c", 1)),
      Vector(Guards.Weakening("pay/AC-1.1", "Two", "test/PayTest.scala", Weaker.Expected, "4 → 5", "-a\n+b")),
      allowed = true,
      Limits(2, 30, 100),
      Spent(1000, 2000),
      Vector("round 1: a broken build"),
      Vector("doubles"),
      "Codex",
      Vector(Guards.Finding("pay/AC-1.1", "src/Pay.scala", "run it", "adds"))
    )
    val json = com.google.gson.JsonParser.parseString(Guards.json(record).toString).getAsJsonObject
    assertEquals(Guards.read(Some(json)), record)
    assertEquals(Guards.read(None), Guards.Record())
  }
