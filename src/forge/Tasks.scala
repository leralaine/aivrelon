package forge

import java.util.concurrent.Executors
import scala.util.Try

/** Work beside the window. What reads a whole project shares a few threads, so that it never takes every core from the
  * window; a newer question of one kind makes the older one not wanted any more.
  */
object Tasks:
  private val heavy = Executors.newFixedThreadPool((Runtime.getRuntime.availableProcessors - 1).max(2), work => {
    val thread = Thread(work, "aivrelon-work")
    thread.setDaemon(true)
    thread.setPriority(Thread.NORM_PRIORITY - 1)
    thread
  })

  /** Work asks between files whether it is still wanted. */
  final class Ticket:
    @volatile private var dropped = false
    def cancelled: Boolean = dropped
    def cancel(): Unit = dropped = true

  /** The last one wins: an older piece of work is told to stop, and its answer is thrown away. */
  final class Latest:
    private var current = Option.empty[Ticket]
    def cancel(): Unit =
      current.foreach(_.cancel())
      current = None
    /** Asked and answered on the window's thread. */
    def apply[A](work: Ticket => A)(done: Try[A] => Unit): Unit =
      cancel()
      val ticket = Ticket()
      current = Some(ticket)
      heavy.execute { () =>
        if !ticket.cancelled then
          val outcome = Try(work(ticket))
          javafx.application.Platform.runLater(() => if !ticket.cancelled then done(outcome))
      }

  /** One at a time: what is asked while it runs is done once more after it, however often it was asked. */
  final class OneAtATime(start: (() => Unit) => Unit):
    private var running = false
    private var again = false
    def apply(): Unit =
      if running then again = true
      else
        running = true
        start { () =>
          running = false
          if again then
            again = false
            apply()
        }
