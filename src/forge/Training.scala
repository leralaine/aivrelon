package forge

import java.nio.file.Files
import java.util.prefs.Preferences

/** A start that nobody sees, during the build: Java writes down the classes a start needs, and later starts read them
  * ready. It has a home folder and settings of its own, so nothing of the person who builds is read or changed.
  */
object Training:
  def running: Boolean = sys.props.contains("aivrelon.train")

  def prepare(): Unit =
    // A build never waits for a start that hangs, on a computer without a screen for one.
    val guard = Threads.unstarted(
      "training-guard",
      () =>
        Thread.sleep(120_000)
        Runtime.getRuntime.halt(1)
    )
    guard.start()
    val home = Files.createTempDirectory("aivrelon-training")
    Files.writeString(
      Files.createDirectories(home.resolve("project")).resolve("Main.java"),
      "public class Main {\n  public static void main(String[] args) {}\n}\n"
    )
    val node = "aivrelon-training-" + ProcessHandle.current.pid
    System.setProperty("aivrelon.train", node)
    System.setProperty("aivrelon.prefs", node)
    System.setProperty("user.home", home.toString)
    val prefs = Preferences.userRoot().node(node)
    prefs.node("session").put("project", home.resolve("project").toString)
    prefs.put("setup.asked", "yes")
    prefs.putBoolean("updates.automatic", false)

  def finish(): Unit =
    Preferences.userRoot().node(sys.props("aivrelon.train")).removeNode()
