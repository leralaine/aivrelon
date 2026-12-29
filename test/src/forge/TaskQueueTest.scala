package forge

import java.util.concurrent.CompletableFuture

/** The queue of the window: what runs comes first, a request is followed to its end, and a stop stops it. */
class TaskQueueTest extends munit.FunSuite:
  private final class Request extends AiRequest:
    val result = CompletableFuture[CliResult]()
    var cancelled = false
    def cancel(): Unit = cancelled = true

  private def answer(code: Int, cancelled: Boolean = false, timedOut: Boolean = false) =
    CliResult(code, "", "", timedOut, cancelled)

  test("running work comes first, and each request ends in the state it ended in") {
    var time = 0L
    val queue = TaskQueue(() => time)
    var told = 0
    queue.onChange(() => told += 1)
    val (build, ai, broken) = (Request(), Request(), Request())
    queue.track("Build", "build", build)
    time = 1000
    queue.track("Ask Claude", "ai", ai)
    queue.track("Broken", "build", broken)
    assertEquals(queue.running, 3)
    time = 5000
    build.result.complete(answer(0))
    broken.result.complete(answer(1))
    assertEquals(
      queue.now.map(e => e.title -> e.state),
      Vector(
        "Ask Claude" -> TaskQueue.State.Running,
        "Build" -> TaskQueue.State.Done,
        "Broken" -> TaskQueue.State.Failed
      )
    )
    assertEquals(queue.elapsed(queue.now.find(_.title == "Build").get), "5 s")
    time = 200_000
    assertEquals(queue.elapsed(queue.now.head), "3 min 19 s")
    queue.stop(queue.now.head)
    assert(ai.cancelled)
    assertEquals(queue.now.find(_.title == "Ask Claude").map(_.state), Some(TaskQueue.State.Stopped))
    // The answer of a stopped request does not change it again.
    ai.result.complete(answer(0, cancelled = true))
    assertEquals(queue.now.find(_.title == "Ask Claude").map(_.state), Some(TaskQueue.State.Stopped))
    assert(told >= 6)
  }

  test("only the last finished ones stay") {
    var time = 0L
    val queue = TaskQueue(() => time, kept = 3)
    (1 to 5).foreach { n =>
      time = n
      queue.finish(queue.start("job " + n, "x", None), TaskQueue.State.Done)
    }
    val running = queue.start("still", "x", None)
    assertEquals(queue.now.map(_.title), Vector("still", "job 5", "job 4", "job 3"))
    assertEquals(running.state, TaskQueue.State.Running)
  }
