package forge

import javafx.application.Platform
import java.nio.file.Path
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.util.Try

/** Notices when the window does not answer and remembers where it was, so that every freeze a person sees has a cause
  * that can be read in the Logs, in the journal and in a bug report. Nothing leaves the computer.
  */
final class Watchdog(said: String => Unit, late: Long = 200, apart: Long = 30_000) extends AutoCloseable:
  @volatile private var going = true
  private val thread = Threads.unstarted("aivrelon-watchdog", () => watch())
  private var last = 0L

  def start(): Unit = thread.start()
  def close(): Unit =
    going = false
    thread.interrupt()

  // Being told to stop while it sleeps is the usual end, not an error.
  private def watch(): Unit = try watching()
  catch case _: InterruptedException => ()
  private def watching(): Unit = Try {
    var window: Thread = null
    Platform.runLater(() => window = Thread.currentThread())
    while going do
      Thread.sleep(250)
      val answered = CountDownLatch(1)
      Platform.runLater(() => answered.countDown())
      if !answered.await(late, TimeUnit.MILLISECONDS) then
        val where = Option(window).fold(Array.empty[StackTraceElement])(_.getStackTrace)
        answered.await()
        // A question that waits for the person keeps the window busy too, and that is no freeze.
        val asking = where.exists(_.getMethodName == "showAndWait") ||
          where.exists(_.getMethodName == "enterNestedEventLoop")
        val now = System.currentTimeMillis()
        if !asking && now - last > apart then
          last = now
          said(Watchdog.describe(where))
  }

object Watchdog:
  /** The first own line of the stack, and what it was doing in the end. */
  def describe(stack: Array[StackTraceElement]): String =
    val own = stack.filter(_.getClassName.startsWith("forge.")).take(3).map(frame =>
      frame.getClassName.stripPrefix("forge.") + "." + frame.getMethodName + ":" + frame.getLineNumber
    )
    "The window did not answer" +
      (if own.nonEmpty then " in " + own.mkString(" ← ")
       else stack.headOption.fold("")(top => " in " + top.getClassName + "." + top.getMethodName))

/** The last minutes of what the program did, kept in memory by Java's own recorder and written out only when asked for.
  * Only the events named here: the usual profile would also keep the variables of the environment, where secrets live.
  * No sampling of stacks: it stops threads by signals, and Java 25 on a Mac has ended the whole program there when a
  * thread of the system (the one that tells of changed files) went away meanwhile. Where the window hung is told by the
  * watchdog.
  */
object Recording:
  private lazy val running: Option[jdk.jfr.Recording] = Try {
    val recording = jdk.jfr.Recording()
    Vector(
      "jdk.GarbageCollection",
      "jdk.JavaMonitorEnter",
      "jdk.ThreadPark"
    ).foreach(recording.enable(_).withThreshold(java.time.Duration.ofMillis(100)))
    recording.setMaxAge(java.time.Duration.ofMinutes(5))
    recording.setMaxSize(16L * 1024 * 1024)
    recording.start()
    recording
  }.toOption
  def start(): Unit =
    running
    ()

  /** False when this Java cannot record. */
  def save(to: Path): Boolean = running.exists(recording => Try(recording.dump(to)).isSuccess)
