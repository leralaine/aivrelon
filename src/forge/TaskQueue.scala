package forge

/** What aivrelon is doing for the person right now and did a moment ago: builds, answers of an AI, downloads, voice.
  * Each entry can be stopped while it runs. The window shows it in the Tasks panel; nothing here needs a window.
  */
final class TaskQueue(clock: () => Long = () => System.currentTimeMillis(), kept: Int = 20):
  import TaskQueue.*
  private var entries = Vector.empty[Entry]
  private var count = 0
  private var listeners = Vector.empty[() => Unit]

  /** Told after every change, on the thread that made it. */
  def onChange(listener: () => Unit): Unit = synchronized { listeners :+= listener }
  private def changed(): Unit = synchronized(listeners).foreach(_())

  /** The running ones first, the newest first; then the finished ones, the newest first. */
  def now: Vector[Entry] = synchronized {
    val (running, ended) = entries.partition(_.state == State.Running)
    running.sortBy(-_.started) ++ ended.sortBy(entry => -entry.ended.getOrElse(0L))
  }
  def running: Int = synchronized(entries.count(_.state == State.Running))

  def start(title: String, kind: String, stop: Option[() => Unit]): Entry =
    val entry = synchronized {
      count += 1
      val made = Entry(count, title, kind, clock(), stop)
      entries :+= made
      made
    }
    changed()
    entry

  /** Follows a request to its end: the queue knows when it is done, failed or stopped. */
  def track(title: String, kind: String, request: AiRequest): AiRequest =
    val entry = start(title, kind, Some(() => request.cancel()))
    request.result.whenComplete((result, error) =>
      finish(
        entry,
        if error != null then State.Failed
        else if result.cancelled then State.Stopped
        else if result.timedOut || result.exitCode != 0 then State.Failed
        else State.Done
      )
    )
    request

  def finish(entry: Entry, state: State): Unit =
    synchronized {
      if entry.state == State.Running then
        entry.state = state
        entry.ended = Some(clock())
        // Only the last finished ones stay.
        val ended = entries.filter(_.state != State.Running).sortBy(-_.ended.getOrElse(0L))
        val gone = ended.drop(kept).toSet
        entries = entries.filterNot(gone)
    }
    changed()

  def stop(entry: Entry): Unit =
    if entry.state == State.Running then
      entry.stop.foreach(_())
      finish(entry, State.Stopped)

  /** "12 s", "3 min 5 s": how long it ran, or runs. */
  def elapsed(entry: Entry): String =
    val seconds = (entry.ended.getOrElse(clock()) - entry.started) / 1000
    if seconds < 60 then s"$seconds s" else s"${seconds / 60} min ${seconds % 60} s"

object TaskQueue:
  enum State(val title: String):
    case Running extends State("running")
    case Done extends State("done")
    case Failed extends State("failed")
    case Stopped extends State("stopped")

  /** Its state and end change only through the queue. */
  final class Entry(val id: Int, val title: String, val kind: String, val started: Long, val stop: Option[() => Unit]):
    @volatile private[forge] var state: State = State.Running
    @volatile private[forge] var ended: Option[Long] = None
