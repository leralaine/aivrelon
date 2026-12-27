package forge

import java.nio.file.Path
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.*

class LiveAiTest extends munit.FunSuite:
  test("the answer is taken from the live output of Claude") {
    val live = "{\"type\":\"system\",\"subtype\":\"init\"}\n{\"type\":\"result\",\"result\":\"the answer\",\"is_error\":false}"
    assertEquals(CliKind.Claude.answer(live), "the answer")
    assertEquals(CliKind.Claude.answer("plain words"), "plain words")
    assert(CliKind.Claude.promptCommand("claude", live = true).contains("stream-json"))
    assert(CliKind.Claude.promptCommand("claude").contains("text"))
  }

  test("a program that keeps talking is not stopped, a silent one is") {
    assume(!PlatformTools.windows)
    def run(script: String) = CliRunner.start(Seq("/bin/sh", "-c", script), Path.of(System.getProperty("java.io.tmpdir")), 60.seconds, silence = Some(2.seconds),
      watch = Some((_, _) => ())).result.get(30, TimeUnit.SECONDS)
    val talking = run("for i in 1 2 3 4 5 6; do echo $i; sleep 0.7; done")
    assert(!talking.timedOut, talking.toString)
    assert(run("sleep 20").timedOut)
  }
