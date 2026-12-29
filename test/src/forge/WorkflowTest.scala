package forge

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.Files

class WorkflowTest extends munit.FunSuite:
  test("a file is read, and mistakes are named") {
    val steps = Workflow.parse(Workflow.example).fold(fail(_), identity)
    assertEquals(
      Workflow.levels(steps).map(_.map(_.name)),
      Vector(Vector("check", "arch"), Vector("test"), Vector("ok"), Vector("report"))
    )
    assert(Workflow.parse("a: shell").left.exists(_.startsWith("Line 1")))
    assert(Workflow.parse("a: report after b\nb: report after a").left.exists(_.contains("circle")))
    assert(Workflow.parse("a: report after c").left.exists(_.contains("No step c")))
  }

  test("a failed step stops those after it, others go on, and a retry is counted") {
    val steps = Workflow.parse("a: problems retry 2\nb: spec\nc: report after a\nd: report after b").toOption.get
    var tried = 0
    val outcomes = Workflow.run(
      steps,
      (step, _) =>
        step.name match
          case "a" => tried += 1; Some(false) -> "no"
          case _   => Some(true) -> "yes"
    )
    assertEquals(tried, 3)
    assertEquals(
      outcomes.map(one => one.step.name -> one.state).toMap,
      Map(
        "a" -> Workflow.State.Failed,
        "b" -> Workflow.State.Passed,
        "c" -> Workflow.State.Skipped,
        "d" -> Workflow.State.Passed
      )
    )
  }

  test("the command line runs a workflow and waits for an approval") {
    val root = Files.createTempDirectory("aivrelon-flow").toRealPath()
    Files.createDirectories(root.resolve("workflows"))
    Files.writeString(
      root.resolve("workflows/a.workflow"),
      "check: problems\nok: approval after check\nreport: report after ok\n"
    )
    def run(more: String*): (Int, String) =
      val out = ByteArrayOutputStream()
      val code =
        Cli.main(Vector(root.toString, "workflow", "workflows/a.workflow") ++ more, PrintStream(out), PrintStream(out))
      code -> out.toString
    val (stopped, told) = run()
    assertEquals(stopped, 3, told)
    assert(told.contains("waiting  ok") && told.contains("skipped  report"), told)
    assertEquals(run("--approve", "ok")._1, 0)
    assertEquals(run("--wrong")._1, 1)
    assert(FlightRecorder.events(root).exists(_.kind == "workflow"))
  }
