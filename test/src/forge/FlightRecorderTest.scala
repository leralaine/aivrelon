package forge

import java.nio.file.{Files, Path}

class FlightRecorderTest extends munit.FunSuite:
  private def project(): Path =
    val root = Files.createTempDirectory("aivrelon-flight").toRealPath()
    Files.writeString(root.resolve("a.txt"), "one\n")
    root

  test("events are kept without secrets and names of the person") {
    val root = project()
    FlightRecorder.record(root, "tests", "token=abc123 https://me:pw@example.com/x " + sys.props("user.home") + "/p")
    val told = FlightRecorder.events(root).map(_.text).mkString
    assert(!told.contains("abc123"), told)
    assert(!told.contains("me:pw"), told)
    assert(told.contains("~/p"), told)
    assert(FlightRecorder.report(root, "1.0").contains("tests"))
    assert(Files.readString(root.resolve(".aivrelon/.gitignore")).contains("*"))
  }

  test("an old and large journal is cut") {
    val root = project()
    (1 to 2500).foreach(number => FlightRecorder.record(root, "tests", "x" * 500 + number))
    assert(Files.size(root.resolve(".aivrelon/flight/events.jsonl")) <= 1100 * 1024)
  }

  test("what is older than a month is neither told nor kept") {
    val root = project()
    val month = 31L * 24 * 60 * 60 * 1000
    FlightRecorder.record(root, "tests", "old", now = System.currentTimeMillis() - month)
    assertEquals(FlightRecorder.events(root), Vector.empty)
    FlightRecorder.record(root, "tests", "new")
    assertEquals(Files.readAllLines(root.resolve(".aivrelon/flight/events.jsonl")).size, 1)
  }

  test("an applied change is shown as it was, also after the file changed again") {
    val root = project()
    val made = ChangeSets.propose(root, "first", Vector("a.txt" -> Some("two\n"))).toOption.get
    ChangeSets.apply(root, made.id).fold(fail(_), identity)
    Files.writeString(root.resolve("a.txt"), "three\n")
    val shown = ChangeSets.madeDiff(root, made.id, _ => true).get
    assert(shown.contains("-one") && shown.contains("+two") && !shown.contains("three"), shown)
  }

  test("the project is rebuilt as it was before a change, beside the project") {
    val root = project()
    val into = Files.createTempDirectory("aivrelon-copies")
    val first = ChangeSets.propose(root, "first", Vector("a.txt" -> Some("two\n"))).toOption.get
    ChangeSets.apply(root, first.id).fold(fail(_), identity)
    val second = ChangeSets.propose(root, "second", Vector("b.txt" -> Some("new\n"))).toOption.get
    ChangeSets.apply(root, second.id).fold(fail(_), identity)
    assertEquals(FlightRecorder.events(root).map(_.kind), Vector("proposed", "applied", "proposed", "applied"))
    val copy = Copies.before(root, first.id, into).fold(fail(_), identity)
    assertEquals(Files.readString(copy.resolve("a.txt")), "one\n")
    assert(!Files.exists(copy.resolve("b.txt")))
    assertEquals(Files.readString(root.resolve("a.txt")), "two\n")
    assertEquals(Files.readString(root.resolve("b.txt")), "new\n")
    Copies.delete(copy, into)
    assert(!Files.exists(copy))
    Copies.delete(root, into)
    assert(Files.exists(root))
  }
