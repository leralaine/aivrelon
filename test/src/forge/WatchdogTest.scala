package forge

class WatchdogTest extends UiSuite:
  test("a window that does not answer is told with the place where it was") {
    var said = Vector.empty[String]
    val watchdog = Watchdog(words => said :+= words)
    watchdog.start()
    try
      Thread.sleep(600)
      on(Thread.sleep(900))
      waitFor("the report")(said.nonEmpty)
      assert(said.head.startsWith("The window did not answer"), said.head)
    finally watchdog.close()
  }

  test("the recording of the last minutes can be saved") {
    Recording.start()
    val file = java.nio.file.Files.createTempDirectory("aivrelon-jfr").resolve("recording.jfr")
    assert(Recording.save(file) && java.nio.file.Files.size(file) > 0)
  }
