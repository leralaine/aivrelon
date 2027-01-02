package forge

import java.nio.file.{Files, Path}

class PassportTest extends munit.FunSuite:
  private def project(): Path =
    val folder = Files.createTempDirectory("aivrelon-passport").toRealPath()
    def write(name: String, text: String) =
      val file = folder.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    write(
      "specs/pay/requirements.md",
      "## R-1 Pay\n- AC-1.1 Money is taken once\n- AC-1.2 A refusal is said\n- AC-1.3 No test yet\n"
    )
    write("src/main/java/Pay.java", "// spec: pay/AC-1.1\nclass Pay {}\n")
    write(
      "src/test/java/PayTest.java",
      "class PayTest {\n  // spec: pay/AC-1.1\n  @Test void pays() {}\n\n  // spec: pay/AC-1.2\n  @Test void refuses() {}\n}\n"
    )
    folder

  private def states(root: Path) = Passport.read(Project.scan(root)).head.items.map(_.state)

  /** The end code, the answer and the errors of the command line. */
  private def cli(root: Path, words: String*): (Int, String, String) =
    val (out, errors) = (java.io.ByteArrayOutputStream(), java.io.ByteArrayOutputStream())
    val code = Cli.main(root.toString +: words.toVector, java.io.PrintStream(out), java.io.PrintStream(errors))
    (code, out.toString, errors.toString)

  test("verify fails unless every criterion is proved; --allow-unproved fails only on Failed") {
    import Passport.State.*
    val root = project()
    def test(name: String, state: TestState) =
      TestResult(Some(root.resolve("src/test/java/PayTest.java")), "PayTest > " + name, state, 1, "", None)
    def verified(results: TestResult*) =
      Passport.verify(Project.scan(root), "pay", tests = _ => Right(results.toVector)).toOption.get
    def failing(found: Cli.Found) = found.rows.filter(_.fields.contains("failed" -> true)).map(_.fields.head)
    val skipped = verified(test("pays", TestState.Passed), test("refuses", TestState.Skipped))
    assertEquals(skipped.items.map(_.state), Vector(Verified, Skipped, NoTest))
    val strict = Cli.verdict(skipped, allowUnproved = false)
    assertEquals(strict.rows.map(_.fields.contains("failed" -> true)), Vector(false, true, true))
    assertEquals(strict.rows.map(_.fields.contains("proved" -> true)), Vector(true, false, false))
    assertEquals(strict.notes, Vector("1 of 3 verified; not proved: AC-1.2 Skipped, AC-1.3 No test"))
    assertEquals(failing(Cli.verdict(skipped, allowUnproved = true)), Vector())
    assert(Cli.verdict(skipped, allowUnproved = true).notes.head.contains("allowed by --allow-unproved"))
    // A mark whose file ran but holds no result of the test it names proves nothing.
    val unknown = verified(test("pays", TestState.Passed))
    assertEquals(unknown.items.map(_.state), Vector(Verified, Unknown, NoTest))
    assertEquals(failing(Cli.verdict(unknown, allowUnproved = false)).size, 2)
    val failed = verified(test("pays", TestState.Failed), test("refuses", TestState.Skipped))
    assertEquals(failing(Cli.verdict(failed, allowUnproved = true)), Vector("feature" -> "pay"))
    assertEquals(
      Cli.verdict(failed, allowUnproved = true).rows.map(_.fields.contains("failed" -> true)),
      Vector(true, false, false)
    )
    // With every criterion proved nothing fails and nothing is said.
    val spec = root.resolve("specs/pay/requirements.md")
    Files.writeString(spec, Files.readString(spec).replace("- AC-1.3 No test yet\n", ""))
    val all = verified(test("pays", TestState.Passed), test("refuses", TestState.Passed))
    assertEquals(Cli.verdict(all, allowUnproved = false), Cli.Found(Cli.verdict(all, false).rows))
    assertEquals(failing(Cli.verdict(all, allowUnproved = false)), Vector())
    // The options: in any order, the permission to run first, nothing unknown.
    assertEquals(cli(root, "verify", "pay", "--allow-unproved")._1, 1)
    assert(cli(root, "verify", "pay", "--allow-unproved")._3.contains("--allow-run"))
    val unknownOption = cli(root, "verify", "pay", "--allow-run", "--strikt")
    assertEquals(unknownOption._1, 1)
    assert(unknownOption._3.contains("Unknown option --strikt"), unknownOption._3)
  }

  test("a criterion is verified by its tests until its text or a linked file changes") {
    import Passport.State.*
    val root = project()
    assertEquals(states(root), Vector(NotRun, NotRun, NoTest))
    def result(state: TestState) = Vector("pays", "refuses").map(name =>
      TestResult(Some(root.resolve("src/test/java/PayTest.java")), "PayTest > " + name, state, 1, "", None)
    )
    val passed = Passport.verify(
      Project.scan(root),
      "pay",
      tests = files => {
        assertEquals(files, Vector("src/test/java/PayTest.java"))
        Right(result(TestState.Passed))
      }
    )
    assertEquals(passed.map(_.items.map(_.state)), Right(Vector(Verified, Verified, NoTest)))
    Files.writeString(root.resolve("src/main/java/Pay.java"), "// spec: pay/AC-1.1\nclass Pay { int x; }\n")
    assertEquals(states(root), Vector(Stale, Verified, NoTest))
    val spec = root.resolve("specs/pay/requirements.md")
    Files.writeString(spec, Files.readString(spec).replace("A refusal is said", "A refusal is shown"))
    assertEquals(states(root), Vector(Stale, Stale, NoTest))
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(result(TestState.Failed)))
    assertEquals(states(root), Vector(Failed, Failed, NoTest))
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(result(TestState.Skipped)))
    assertEquals(states(root), Vector(Skipped, Skipped, NoTest))
  }

  test("tests that did not run prove nothing, and the report says what is open") {
    val root = project()
    assertEquals(Passport.verify(Project.scan(root), "pay", tests = _ => Left("broken build")), Left("broken build"))
    assert(!Files.exists(root.resolve("specs/pay/verification.json")))
    val report = Passport.markdown(Passport.read(Project.scan(root)).head)
    assert(report.contains("3 criteria, 0 of 3 verified: 2 not run, 1 no test."), report)
    assert(report.contains("`src/main/java/Pay.java:1`"), report)
  }

  test("a broken build and a linked file of tests that did not run prove nothing") {
    val root = project()
    def result(file: String, state: TestState) = TestResult(Some(root.resolve(file)), "pays", state, 1, "", None)
    val passed = result("src/test/java/PayTest.java", TestState.Passed)
    assert(Passport.proof(Vector(Vector(passed) -> ToolRun.Result(2, "broken", ""))).isLeft)
    Files.writeString(root.resolve("src/test/java/RefusalTest.java"), "// spec: pay/AC-1.2\nclass RefusalTest {}\n")
    val after = Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(passed)))
    assertEquals(after.map(_.items.map(_.state).take(2)), Right(Vector(Passport.State.Verified, Passport.State.NotRun)))
  }

  test("the command line does not tell specifications that the project leaves out") {
    val root = project()
    Files.writeString(root.resolve(".gitignore"), "specs/pay/\n")
    def ask(words: String*) =
      val out = java.io.ByteArrayOutputStream()
      val code = Cli.main(
        root.toString +: words.toVector,
        java.io.PrintStream(out),
        java.io.PrintStream(java.io.ByteArrayOutputStream())
      )
      code -> out.toString
    assertEquals(ask("passport"), 0 -> "")
    assertEquals(ask("report", "pay")._1, 1)
    assertEquals(ask("verify", "pay", "--allow-run")._1, 1)
  }

  test("a run that cannot finish takes back the earlier proof, and nothing is written through a link") {
    val root = project()
    val passed = TestResult(Some(root.resolve("src/test/java/PayTest.java")), "pays", TestState.Passed, 1, "", None)
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(passed)))
    assertEquals(states(root).head, Passport.State.Verified)
    assert(Passport.verify(Project.scan(root), "pay", tests = _ => Left("broken build")).isLeft)
    assertEquals(states(root).head, Passport.State.NotRun)
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(passed)))
    assert(Passport.verify(Project.scan(root), "pay", tests = _ => throw java.io.IOException("cannot start")).isLeft)
    assertEquals(states(root).head, Passport.State.NotRun)
    assume(!PlatformTools.windows)
    val outside = Files.createTempDirectory("aivrelon-outside")
    Files.writeString(outside.resolve("requirements.md"), "## R-1 Out\n- AC-1.1 Outside\n")
    Files.createSymbolicLink(root.resolve("specs/out"), outside)
    Files.writeString(root.resolve("src/test/java/OutTest.java"), "// spec: out/AC-1.1\nclass OutTest {}\n")
    val said = Passport.verify(Project.scan(root), "out", tests = _ => Right(Vector(passed)))
    assert(said.isLeft, said)
    assert(!Files.exists(outside.resolve("verification.json")))
  }

  test("the part of a file that a mark names is the declaration under it and its body") {
    val code = Vector(
      "class Shop {",
      "  // spec: shop/AC-1.1",
      "  def pay(): Unit = {",
      "    take()",
      "  }",
      "",
      "  def refund(): Unit = give() // spec: shop/AC-1.2",
      "  def other(): Unit = ()",
      "}"
    )
    assertEquals(Passport.region(code, 2), code.slice(1, 5))
    assertEquals(Passport.region(code, 7), Vector(code(6)))
    val python =
      Vector("# spec: shop/AC-2.1", "def pay():", "    take()", "", "    more()", "", "def other():", "    pass")
    assertEquals(Passport.region(python, 1), python.slice(0, 5))
    // An annotation on the line of its declaration ends the part there; one on its own line takes the declaration under
    // it, also with arguments.
    val java = Vector(
      "class PayTest {",
      "  // spec: pay/AC-1.1",
      "  @Test void pays() {}",
      "",
      "  // spec: pay/AC-1.2",
      "  @Test void refuses() {}",
      "",
      "  // spec: pay/AC-1.3",
      "  @Tag(\"slow\") @Test",
      "  void waits() {",
      "    sleep();",
      "  }",
      "}"
    )
    assertEquals(Passport.region(java, 2), java.slice(1, 3))
    assertEquals(Passport.region(java, 5), java.slice(4, 6))
    assertEquals(Passport.region(java, 8), java.slice(7, 12))
  }

  test("a change inside one file marks only the criterion whose part changed, and says where") {
    import Passport.State.*
    val root = Files.createTempDirectory("aivrelon-passport-drift").toRealPath()
    def write(name: String, text: String) =
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    write("specs/shop/requirements.md", "## R-1 Shop\n- AC-1.1 Pay\n- AC-1.2 Refund\n")
    val shop =
      "class Shop {\n  // spec: shop/AC-1.1\n  void pay() {\n    take();\n  }\n\n  // spec: shop/AC-1.2\n  void refund() {\n    give();\n  }\n}\n"
    write("src/main/java/Shop.java", shop)
    // Marks above the class name every test in it.
    write(
      "src/test/java/ShopTest.java",
      "// spec: shop/AC-1.1\n// spec: shop/AC-1.2\nclass ShopTest {\n  void t() {}\n}\n"
    )
    val test = TestResult(Some(root.resolve("src/test/java/ShopTest.java")), "t", TestState.Passed, 1, "", None)
    Passport.verify(Project.scan(root), "shop", tests = _ => Right(Vector(test)))
    assertEquals(states(root), Vector(Verified, Verified))
    write("src/main/java/Shop.java", shop.replace("give();", "give();\n    log();"))
    val items = Passport.read(Project.scan(root)).head.items
    assertEquals(items.map(_.state), Vector(Verified, Stale))
    assert(items(0).why.contains("changed only elsewhere"), items(0).why)
    assert(items(1).why.contains("src/main/java/Shop.java:7"), items(1).why)
  }

  test("the decisions about the files of a criterion come from the journal, the newest first") {
    val root = project()
    val start = System.currentTimeMillis() - 10_000
    FlightRecorder.record(root, "proposed", "src/main/java/Pay.java, README.md", now = start)
    FlightRecorder.record(root, "commit", "src/main/java/Pay.java", now = start + 1000)
    FlightRecorder.record(root, "applied", "src/main/java/Pay.java", Some("c1"), now = start + 2000)
    FlightRecorder.record(root, "rejected", "other.txt", now = start + 3000)
    val item = Passport.read(Project.scan(root)).head.items.head
    assertEquals(Passport.decisions(root, item).map(_.kind), Vector("applied", "proposed"))
  }

  /** A feature whose two criteria share one method of code and have a test each in one file. */
  private def shared(): Path =
    val root = Files.createTempDirectory("aivrelon-passport-tests").toRealPath()
    def write(name: String, text: String) =
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    write("specs/shop/requirements.md", "## R-1 Shop\n- AC-1.1 Pay once\n- AC-1.2 Say a refusal\n")
    write(
      "src/main/java/Shop.java",
      "class Shop {\n  // spec: shop/AC-1.1\n  // spec: shop/AC-1.2\n  void pay() {\n    take();\n  }\n}\n"
    )
    write(
      "src/test/java/ShopTest.java",
      Vector(
        "class ShopTest {",
        "  // spec: shop/AC-1.1",
        "  @Test",
        "  void paysOnce() {",
        "    assertTrue(true);",
        "  }",
        "",
        "  // spec: shop/AC-1.2",
        "  @Disabled @Test void refusesClearly() {}",
        "}"
      ).mkString("", "\n", "\n")
    )
    root

  private def shopResult(root: Path, name: String, state: TestState, line: Option[Int] = None) =
    TestResult(Some(root.resolve("src/test/java/ShopTest.java")), name, state, 1, "", line)

  test("two tests of one file for two criteria: the skipped one is Skipped, the summary says 1 of 2") {
    import Passport.State.*
    val root = shared()
    val feature = Passport.verify(
      Project.scan(root),
      "shop",
      tests = _ =>
        Right(Vector(
          shopResult(root, "ShopTest > paysOnce()", TestState.Passed),
          shopResult(root, "ShopTest > refusesClearly()", TestState.Skipped)
        ))
    ).toOption.get
    assertEquals(feature.items.map(_.state), Vector(Verified, Skipped))
    assertEquals(
      feature.items.map(_.run.flatMap(_.tests).get.map(_.name)),
      Vector(
        Vector("ShopTest > paysOnce()"),
        Vector("ShopTest > refusesClearly()")
      )
    )
    assert(feature.items(0).why.contains("1 passed: ShopTest > paysOnce()"), feature.items(0).why)
    assertEquals(Passport.summary(feature), "1 of 2 verified")
    val report = Passport.markdown(feature)
    assert(report.contains("2 criteria, 1 of 2 verified: 1 verified, 1 skipped."), report)
    // What is written down reads back the same.
    assertEquals(Passport.read(Project.scan(root)).head.items.map(_.run), feature.items.map(_.run))
  }

  test("a change to the code both tests share makes both criteria out of date") {
    import Passport.State.*
    val root = shared()
    Passport.verify(
      Project.scan(root),
      "shop",
      tests = _ =>
        Right(Vector(
          shopResult(root, "ShopTest > paysOnce()", TestState.Passed),
          shopResult(root, "ShopTest > refusesClearly()", TestState.Passed)
        ))
    )
    assertEquals(states(root), Vector(Verified, Verified))
    val code = root.resolve("src/main/java/Shop.java")
    Files.writeString(code, Files.readString(code).replace("take();", "take(2);"))
    val items = Passport.read(Project.scan(root)).head.items
    assertEquals(items.map(_.state), Vector(Stale, Stale))
    assert(items.forall(_.why.contains("src/main/java/Shop.java")), items.map(_.why))
  }

  test("a file-level result or a mark that names no test leaves the criterion unknown") {
    import Passport.State.*
    val root = shared()
    val file = Passport.verify(
      Project.scan(root),
      "shop",
      tests = _ => Right(Vector(shopResult(root, "ShopTest", TestState.Passed)))
    ).toOption.get
    assertEquals(file.items.map(_.state), Vector(Unknown, Unknown))
    assert(file.items(0).why.startsWith("File checked, result for this criterion unknown"), file.items(0).why)
    assertEquals(Passport.summary(file), "0 of 2 verified")
    // A run written before the results were kept per test proves nothing about one criterion.
    Passport.verify(
      Project.scan(root),
      "shop",
      tests = _ => Right(Vector(shopResult(root, "ShopTest > paysOnce()", TestState.Passed)))
    )
    assertEquals(states(root), Vector(Verified, Unknown))
    val runs = root.resolve("specs/shop/verification.json")
    val json = com.google.gson.JsonParser.parseString(Files.readString(runs)).getAsJsonObject
    json.getAsJsonArray("runs").forEach { run =>
      run.getAsJsonObject.remove("tests"); run.getAsJsonObject.remove("unknown"); ()
    }
    Files.writeString(runs, json.toString)
    val old = Passport.read(Project.scan(root)).head.items
    assertEquals(old.map(_.state), Vector(Unknown, Unknown))
    assert(old(0).why.contains("counted whole files"), old(0).why)
    // The passport shows what is stored and fails only on Failed, so an old run does not turn it red.
    assertEquals(cli(root, "passport", "shop")._1, 0)
  }

  test("a parameterised test and a failed line inside the part belong to the criterion") {
    import Passport.State.*
    val root = shared()
    val feature = Passport.verify(
      Project.scan(root),
      "shop",
      tests = _ =>
        Right(Vector(
          shopResult(root, "ShopTest > paysOnce(int)[1]", TestState.Passed),
          shopResult(root, "ShopTest > paysOnce(int)[2]", TestState.Passed),
          shopResult(root, "a name the file does not hold", TestState.Failed, Some(9))
        ))
    ).toOption.get
    assertEquals(feature.items.map(_.state), Vector(Verified, Failed))
    assert(feature.items(0).why.contains("paysOnce(int)[1], ShopTest > paysOnce(int)[2]"), feature.items(0).why)
    def result(name: String) = TestResult(None, name, TestState.Passed, 0, "", None)
    val python =
      Vector("# spec: shop/AC-2.1", "@pytest.mark.parametrize('n', [1, 2])", "def test_pay(n):", "    take(n)")
    assert(Passport.names(python, Vector(1), result("tests.test_shop > test_pay[2]")))
    assert(!Passport.names(python, Vector(1), result("test_pa")))
    assert(!Passport.names(python, Vector(1), result("pay")))
  }

  // spec: aivrelon-180/AC-5.2
  test("a test that fails and then passes on the same version is Flaky and proves nothing") {
    import Passport.State.*
    val root = project()
    def test(name: String, state: TestState) =
      TestResult(Some(root.resolve("src/test/java/PayTest.java")), "PayTest > " + name, state, 1, "", None)
    var runs = Vector.empty[Vector[String]]
    val feature = Passport.verify(
      Project.scan(root),
      "pay",
      tests = files =>
        runs :+= files
        // The second run, of the file whose test failed, passes it.
        Right(Vector(
          test("pays", if runs.size == 1 then TestState.Failed else TestState.Passed),
          test("refuses", TestState.Passed)
        ))
    ).toOption.get
    assertEquals(runs, Vector(Vector("src/test/java/PayTest.java"), Vector("src/test/java/PayTest.java")))
    assertEquals(feature.items.map(_.state), Vector(Flaky, Verified, NoTest))
    assert(feature.items.head.why.startsWith("1 passed and failed on the same version"), feature.items.head.why)
    assertEquals(feature.items.head.run.get.flaky, Vector("PayTest > pays"))
    assert(Cli.verdict(feature, allowUnproved = false).rows.head.fields.contains("failed" -> true), "flaky is no proof")
    // Kept and read back.
    assertEquals(Passport.read(Project.scan(root)).head.items.map(_.state), Vector(Flaky, Verified, NoTest))
    // A test that passed first and fails when its file runs again is flaky too.
    runs = Vector.empty
    val turned = Passport.verify(
      Project.scan(root),
      "pay",
      tests = files =>
        runs :+= files
        Right(
          if runs.size == 1 then Vector(test("pays", TestState.Failed), test("refuses", TestState.Passed))
          else Vector(test("pays", TestState.Failed), test("refuses", TestState.Failed))
        )
    ).toOption.get
    assertEquals(turned.items.map(_.state), Vector(Failed, Flaky, NoTest))
  }
