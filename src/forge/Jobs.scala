package forge

import java.util.concurrent.{ConcurrentHashMap, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.util.{Failure, Success, Try}

/** Long work, one after another, that can be watched and stopped. */
final class Jobs extends AutoCloseable:
  import Jobs.*
  private val worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("aivrelon-jobs").factory())
  private val known = ConcurrentHashMap[String, Job]()
  private val count = AtomicInteger()

  /** `work` gets the job, to name what stops it. What it returns is kept, the end of it when it is long. */
  def submit(title: String)(work: Job => String): Job =
    val job = Job("job-" + count.incrementAndGet(), title)
    known.put(job.id, job)
    worker.execute { () =>
      if job.start() then
        Try(work(job)) match
          case Success(output)  => job.finish(State.Done, output)
          case Failure(problem) => job.finish(State.Failed, Problems.text(problem))
    }
    job

  def find(id: String): Option[Job] = Option(known.get(id))

  def close(): Unit =
    known.values.forEach(_.cancel())
    worker.shutdownNow()
    worker.awaitTermination(5, TimeUnit.SECONDS)
    ()

object Jobs:
  enum State:
    case Queued, Running, Done, Failed, Cancelled

  val most = 40_000

  final class Job(val id: String, val title: String):
    private var now = State.Queued
    private var text = ""
    private var stopper: () => Unit = () => ()
    def state: State = synchronized(now)
    def output: String = synchronized(text)

    /** What to do when the job is cancelled. A job that was cancelled already is stopped at once. */
    def onCancel(stop: () => Unit): Unit = synchronized {
      stopper = stop
      if now == State.Cancelled then stop()
    }
    def cancel(): Unit = synchronized {
      if now == State.Queued || now == State.Running then
        now = State.Cancelled
        stopper()
    }
    private[Jobs] def start(): Boolean = synchronized {
      if now == State.Queued then now = State.Running
      now == State.Running
    }
    private[Jobs] def finish(state: State, output: String): Unit = synchronized {
      if now == State.Running then now = state
      text = output.takeRight(most)
    }
