package forge

import java.nio.file.Path
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.*

class LiveAiTest extends munit.FunSuite:
  test("the answer is taken from the live output of Claude") {
    val live =
      "{\"type\":\"system\",\"subtype\":\"init\"}\n{\"type\":\"result\",\"result\":\"the answer\",\"is_error\":false}"
    assertEquals(CliKind.Claude.answer(live), "the answer")
    assertEquals(CliKind.Claude.answer("plain words"), "plain words")
    assert(CliKind.Claude.promptCommand("claude", live = true).contains("stream-json"))
    // JSON, so that Claude reports the tokens and the cost of the answer (aivrelon-184).
    assert(CliKind.Claude.promptCommand("claude").contains("json"))
  }

  test("a long live answer of Claude is not cut") {
    assume(!PlatformTools.windows)
    val dir = java.nio.file.Files.createTempDirectory("claude")
    val fake = dir.resolve("claude")
    java.nio.file.Files.writeString(
      fake,
      """#!/bin/sh
cat >/dev/null
echo '{"type":"system"}'
piece=$(head -c 1000 /dev/zero | tr '\0' x)
i=0; while [ $i -lt 6000 ]; do echo "{\"type\":\"stream_event\",\"text\":\"$piece\"}"; i=$((i+1)); done
echo '{"type":"result","result":"the whole answer"}'
"""
    )
    fake.toFile.setExecutable(true)
    var seen = 0L
    val result = CliRunner.prompt(
      CliKind.Claude,
      fake.toString,
      "question",
      120.seconds,
      watch = Some((text, _) => seen += text.length)
    ).result.get(120, TimeUnit.SECONDS)
    assertEquals(result.stdout, "the whole answer")
    assert(seen > CliRunner.most, seen.toString)
    java.nio.file.Files.delete(fake)
    java.nio.file.Files.delete(dir)
  }

  test("a program that keeps talking is not stopped, a silent one is") {
    assume(!PlatformTools.windows)
    def run(script: String) = CliRunner.start(
      Seq("/bin/sh", "-c", script),
      Path.of(System.getProperty("java.io.tmpdir")),
      60.seconds,
      silence = Some(2.seconds),
      watch = Some((_, _) => ())
    ).result.get(30, TimeUnit.SECONDS)
    val talking = run("for i in 1 2 3 4 5 6; do echo $i; sleep 0.7; done")
    assert(!talking.timedOut, talking.toString)
    assert(run("sleep 20").timedOut)
  }
