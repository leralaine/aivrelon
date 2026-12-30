package forge

import java.nio.file.Files
import java.util.concurrent.{Semaphore, TimeUnit}

class WatcherTest extends munit.FunSuite:
  test("a file made by another program is told, what the program keeps for itself is not") {
    val root = Files.createTempDirectory("aivrelon-watch").toRealPath()
    Files.createDirectories(root.resolve("sub"))
    val heard = Semaphore(0)
    // The system may still tell of the folders that were just made.
    Thread.sleep(1000)
    val watching = Watcher.start(root, () => heard.release()).getOrElse(fail("cannot watch"))
    try
      Thread.sleep(1500)
      heard.drainPermits()
      Files.writeString(root.resolve("sub/new.txt"), "x")
      assert(heard.tryAcquire(30, TimeUnit.SECONDS), "not told")
    finally watching.close()
    assert(!Watcher.matters(root, root.resolve(".git/objects/ab/cd")) &&
      !Watcher.matters(root, root.resolve(".aivrelon/flight/events.jsonl")))
    assert(Watcher.matters(root, root.resolve(".git/HEAD")) && Watcher.matters(root, root.resolve("src/a.txt")))
  }
