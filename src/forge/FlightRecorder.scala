package forge

import com.google.gson.{JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path, StandardCopyOption, StandardOpenOption}
import java.time.{Instant, ZoneId}
import java.time.format.DateTimeFormatter
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What happened while a project was worked on, kept in `.aivrelon/flight` of the project: names and results, never the
  * text of a file, a question or an answer.
  */
object FlightRecorder:
  /** `change` is the id of a change of ChangeSets when the event is one, so that the project can be seen before it. */
  case class Event(time: Long, kind: String, text: String, change: Option[String] = None)

  val most = 2000
  private val age = 30L * 24 * 60 * 60 * 1000
  private val large = 1024 * 1024

  private val secrets = Vector(
    """(?i)(https?://)[^/\s@]+@""" -> "$1***@",
    """(?i)\b(password|passwd|secret|token|api[_-]?key|authorization)(["']?\s*[:=]\s*)(bearer\s+)?[^\s,;"']+""" ->
      "$1$2***",
    """-----BEGIN [A-Z ]*PRIVATE KEY-----(?s:.*)""" -> "***",
    """\beyJ[\w-]{8,}\.[\w-]{8,}\.[\w-]+""" -> "***",
    """\bAIza[\w-]{30,}""" -> "***",
    """(?i)\b(password|passwd)(\s+)(?=[^\s]*\d)[^\s,;"']{4,}""" -> "$1$2***",
    """\b(sk-[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9]{16,}|github_pat_\w{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[\w-]{10,})""" ->
      "***"
  )

  /** Takes out what looks like a password or a key, and the name of the person in paths. */
  def clean(text: String): String =
    val home = sys.props("user.home")
    secrets.foldLeft(text.replace(home, "~"))((told, rule) => told.replaceAll(rule._1, rule._2))

  private def file(root: Path): Path = root.resolve(".aivrelon").resolve("flight").resolve("events.jsonl")

  /** Writes an event down. A journal that cannot be written never stops the work it is about. */
  def record(
    root: Path,
    kind: String,
    text: String,
    change: Option[String] = None,
    now: Long = System.currentTimeMillis()
  ): Unit = synchronized {
    Try {
      val own = root.resolve(".aivrelon")
      val target = file(root)
      require(
        Vector(own, target.getParent, target).forall(!Files.isSymbolicLink(_)),
        "A link stands where aivrelon keeps its files"
      )
      Files.createDirectories(target.getParent)
      val ignore = own.resolve(".gitignore")
      if !Files.exists(ignore, LinkOption.NOFOLLOW_LINKS) then Files.writeString(ignore, OwnFiles.ignored)
      // The window, --cli and --mcp are separate programs: one must not shorten the file while another adds to it.
      val lock = target.resolveSibling("events.lock")
      require(!Files.isSymbolicLink(lock), "A link stands where aivrelon keeps its files")
      scala.util.Using.resource(java.nio.channels.FileChannel.open(
        lock,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )) { channel =>
        scala.util.Using.resource(channel.lock()) { _ =>
          Files.writeString(
            target,
            line(Event(now, kind, clean(text).take(500), change)) + "\n",
            UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
          )
          if Files.size(target) > large then trim(target, now, most / 2)
          else if read(target).headOption.exists(_.time < now - age) then trim(target, now, most)
        }
      }
    }.failed.foreach(problem => Problems.note("The journal of the project was not written", problem))
  }

  private def line(event: Event): String =
    val json = JsonObject()
    json.addProperty("time", java.lang.Long.valueOf(event.time))
    json.addProperty("kind", event.kind)
    json.addProperty("text", event.text)
    event.change.foreach(json.addProperty("change", _))
    json.toString

  private def trim(target: Path, now: Long, keep: Int): Unit =
    val kept = read(target).filter(_.time >= now - age).takeRight(keep)
    val temp = Files.createTempFile(target.getParent, "events", ".tmp")
    Files.writeString(temp, kept.map(line(_) + "\n").mkString)
    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    ()

  private def read(target: Path): Vector[Event] =
    if !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) then Vector.empty
    else
      Files.readAllLines(target, UTF_8).asScala.toVector.flatMap(one =>
        Try {
          val json = JsonParser.parseString(one).getAsJsonObject
          Event(
            json.get("time").getAsLong,
            json.get("kind").getAsString,
            json.get("text").getAsString,
            Option(json.get("change")).map(_.getAsString)
          )
        }.toOption
      )

  /** Oldest first; what is older than a month is not told any more. */
  def events(root: Path, now: Long = System.currentTimeMillis()): Vector[Event] =
    synchronized(read(file(root))).filter(_.time >= now - age).takeRight(most)

  private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
  def when(event: Event): String = time.format(Instant.ofEpochMilli(event.time).atZone(ZoneId.systemDefault()))

  /** A report for a bug: the version, the system and the last events, without secrets. It is only shown; saving is by
    * hand.
    */
  def report(root: Path, version: String, last: Int = 100): String =
    val rows = events(root).takeRight(last).map(event => s"- ${when(event)} ${event.kind}: ${clean(event.text)}")
    (Vector(
      "# aivrelon bug report",
      "",
      s"- aivrelon $version",
      s"- ${sys.props("os.name")} ${sys.props("os.arch")}, Java ${sys.props("java.version")}",
      "",
      "## What happened last",
      ""
    ) ++ (if rows.isEmpty then Vector("Nothing is written down yet.") else rows) ++
      Vector("", "## What went wrong", "", "(write here)")).mkString("\n") + "\n"
