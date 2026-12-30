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
    write("src/test/java/PayTest.java", "// spec: pay/AC-1.1\n// spec: pay/AC-1.2\nclass PayTest {}\n")
    folder

  private def states(root: Path) = Passport.read(Project.scan(root)).head.items.map(_.state)

  test("a criterion is verified by its tests until its text or a linked file changes") {
    import Passport.State.*
    val root = project()
    assertEquals(states(root), Vector(NotRun, NotRun, NoTest))
    def result(state: TestState) =
      TestResult(Some(root.resolve("src/test/java/PayTest.java")), "pays", state, 1, "", None)
    val passed = Passport.verify(
      Project.scan(root),
      "pay",
      tests = files => {
        assertEquals(files, Vector("src/test/java/PayTest.java"))
        Right(Vector(result(TestState.Passed)))
      }
    )
    assertEquals(passed.map(_.items.map(_.state)), Right(Vector(Verified, Verified, NoTest)))
    Files.writeString(root.resolve("src/main/java/Pay.java"), "// spec: pay/AC-1.1\nclass Pay { int x; }\n")
    assertEquals(states(root), Vector(Stale, Verified, NoTest))
    val spec = root.resolve("specs/pay/requirements.md")
    Files.writeString(spec, Files.readString(spec).replace("A refusal is said", "A refusal is shown"))
    assertEquals(states(root), Vector(Stale, Stale, NoTest))
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(result(TestState.Failed))))
    assertEquals(states(root), Vector(Failed, Failed, NoTest))
    Passport.verify(Project.scan(root), "pay", tests = _ => Right(Vector(result(TestState.Skipped))))
    assertEquals(states(root), Vector(NotRun, NotRun, NoTest))
  }

  test("tests that did not run prove nothing, and the report says what is open") {
    val root = project()
    assertEquals(Passport.verify(Project.scan(root), "pay", tests = _ => Left("broken build")), Left("broken build"))
    assert(!Files.exists(root.resolve("specs/pay/verification.json")))
    val report = Passport.markdown(Passport.read(Project.scan(root)).head)
    assert(report.contains("3 criteria: 2 not run, 1 no test."), report)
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
    write("src/test/java/ShopTest.java", "// spec: shop/AC-1.1\n// spec: shop/AC-1.2\nclass ShopTest {}\n")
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
