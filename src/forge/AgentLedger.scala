package forge

import com.google.gson.{JsonElement, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path, StandardCopyOption, StandardOpenOption}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What a provider said about one call: tokens in and out, their total and the cost in dollars, each None where it said
  * nothing. Nothing said is unknown, never zero (F11, AC-1.2).
  */
final case class Usage(
  input: Option[Long] = None,
  output: Option[Long] = None,
  total: Option[Long] = None,
  cost: Option[BigDecimal] = None
):
  def tokens: Option[Long] =
    total.orElse(Option.when(input.nonEmpty || output.nonEmpty)(input.getOrElse(0L) + output.getOrElse(0L)))
  def known: Boolean = tokens.nonEmpty || cost.nonEmpty

object Usage:
  val unknown: Usage = Usage()

  private val codex = """(?i)tokens used\s*:?\s*([0-9][0-9,]*)""".r

  /** The usage one JSON object of an answer reports: Claude's `total_cost_usd` and `usage` (its cache tokens count as
    * input), or the `usage` of a chat completion (`prompt_tokens`, `completion_tokens`, `total_tokens`).
    */
  def of(json: JsonObject): Usage =
    def number(of: JsonObject, names: String*): Option[Long] =
      val found =
        names.flatMap(name => Option(of.get(name)).filter(_.isJsonPrimitive).flatMap(n => Try(n.getAsLong).toOption))
      Option.when(found.nonEmpty)(found.sum)
    val usage = Option(json.get("usage")).filter(_.isJsonObject).map(_.getAsJsonObject)
    val cost = Seq("total_cost_usd", "cost_usd").flatMap(name =>
      Option(json.get(name)).filter(_.isJsonPrimitive).flatMap(n => Try(BigDecimal(n.getAsBigDecimal)).toOption)
    ).headOption
    usage.fold(Usage(cost = cost))(one =>
      Usage(
        number(one, "input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens", "prompt_tokens"),
        number(one, "output_tokens", "completion_tokens"),
        number(one, "total_tokens"),
        cost
      )
    )

  /** What the output of a program or the body of an answer reports: the whole text as JSON, else the last JSON line
    * that reports something, else Codex's "tokens used" line of its log. Unknown when it reports nothing; never fails.
    */
  def read(stdout: String, stderr: String): Usage =
    def json(text: String): Option[JsonObject] =
      Option.when(text.trim.startsWith("{"))(Try(JsonParser.parseString(text.trim)).toOption).flatten
        .filter(_.isJsonObject).map(_.getAsJsonObject)
    Try {
      json(stdout).map(of).filter(_.known).orElse(
        stdout.linesIterator.flatMap(json).map(of).filter(_.known).toVector.lastOption
      ).orElse(
        // From the log only: the words of an answer may say "tokens used" too.
        codex.findAllMatchIn(stderr).toVector.lastOption.flatMap(found =>
          found.group(1).replace(",", "").toLongOption.map(n => Usage(total = Some(n)))
        )
      ).getOrElse(unknown)
    }.getOrElse(unknown)

/** What each agent cost and brought (F11), kept per project in `.aivrelon/agents/ledger.jsonl`: names, numbers and
  * outcomes, never the text of a file, a question or an answer, and without secrets (the Flight Recorder's rule).
  */
object AgentLedger:
  enum Outcome(val word: String):
    case Accepted extends Outcome("accepted")
    case Rejected extends Outcome("rejected")
    case Reverted extends Outcome("reverted later")
    case Caught extends Outcome("caught by checks")

  /** The three counts that must stay at zero (R-3). */
  enum Incident(val word: String):
    case FalseGreen extends Incident("false green statuses")
    case LostEdit extends Incident("lost hand edits")
    case Unpermitted extends Incident("publishing without permission")

  /** Who worked: the task, its process (assistant, pipeline, battle, arena, workflow, reviewer, swarm), the agent as
    * its provider names itself (model included), and its role in the task.
    */
  final case class Tag(task: String, process: String, agent: String = "", role: String = "")

  /** One line of the ledger. `kind` is one of `call`, `outcome`, `clarified`, `checked`, `published`, `incident` and
    * `started`. `what` is the outcome or the incident, or how a call ended; `detail` a file or a check by name only.
    */
  final case class Entry(
    time: Long,
    kind: String,
    tag: Tag,
    millis: Long = 0,
    usage: Usage = Usage.unknown,
    what: String = "",
    passed: Option[Boolean] = None,
    version: String = "",
    count: Int = 1,
    detail: String = ""
  )

  private val large = 4 * 1024 * 1024
  private val most = 20_000
  private val age = 366L * 24 * 60 * 60 * 1000

  private[forge] def file(root: Path): Path = root.resolve(".aivrelon").resolve("agents").resolve("ledger.jsonl")

  /** Writes an entry down. A ledger that cannot be written never stops the work it is about. */
  def record(root: Path, entry: Entry): Unit = synchronized {
    Try {
      val own = root.resolve(".aivrelon")
      val target = file(root)
      val lock = target.resolveSibling("ledger.lock")
      require(
        Vector(own, target.getParent, target, lock).forall(!Files.isSymbolicLink(_)),
        "A link stands where aivrelon keeps its files"
      )
      Files.createDirectories(target.getParent)
      val ignore = own.resolve(".gitignore")
      if !Files.exists(ignore, LinkOption.NOFOLLOW_LINKS) then Files.writeString(ignore, "*\n")
      // The window, --cli and --mcp are separate programs: one must not shorten the file while another adds to it.
      scala.util.Using.resource(java.nio.channels.FileChannel.open(
        lock,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )) { channel =>
        scala.util.Using.resource(channel.lock()) { _ =>
          Files.writeString(
            target,
            line(cleaned(entry)) + "\n",
            UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
          )
          if Files.size(target) > large then trim(target, entry.time)
        }
      }
    }.failed.foreach(problem => Problems.note("The ledger of the agents was not written", problem))
  }

  /** Names only, as the Flight Recorder keeps them: what looks like a secret or the person's home goes. */
  private def cleaned(entry: Entry): Entry =
    def clean(text: String) = FlightRecorder.clean(text).replaceAll("[\\r\\n\\t]+", " ").take(200)
    entry.copy(
      tag = Tag(clean(entry.tag.task), clean(entry.tag.process), clean(entry.tag.agent), clean(entry.tag.role)),
      what = clean(entry.what),
      version = clean(entry.version).take(64),
      detail = clean(entry.detail)
    )

  private def trim(target: Path, now: Long): Unit =
    val kept = read(target).filter(_.time >= now - age).takeRight(most / 2)
    val temp = Files.createTempFile(target.getParent, "ledger", ".tmp")
    Files.writeString(temp, kept.map(line(_) + "\n").mkString, UTF_8)
    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    ()

  private[forge] def line(entry: Entry): String =
    val json = JsonObject()
    json.addProperty("time", java.lang.Long.valueOf(entry.time))
    json.addProperty("kind", entry.kind)
    json.addProperty("task", entry.tag.task)
    json.addProperty("process", entry.tag.process)
    if entry.tag.agent.nonEmpty then json.addProperty("agent", entry.tag.agent)
    if entry.tag.role.nonEmpty then json.addProperty("role", entry.tag.role)
    if entry.millis != 0 then json.addProperty("millis", java.lang.Long.valueOf(entry.millis))
    entry.usage.input.foreach(n => json.addProperty("input", java.lang.Long.valueOf(n)))
    entry.usage.output.foreach(n => json.addProperty("output", java.lang.Long.valueOf(n)))
    entry.usage.total.foreach(n => json.addProperty("total", java.lang.Long.valueOf(n)))
    entry.usage.cost.foreach(n => json.addProperty("cost", n.bigDecimal))
    if entry.what.nonEmpty then json.addProperty("what", entry.what)
    entry.passed.foreach(yes => json.addProperty("passed", java.lang.Boolean.valueOf(yes)))
    if entry.version.nonEmpty then json.addProperty("version", entry.version)
    if entry.count != 1 then json.addProperty("count", Integer.valueOf(entry.count))
    if entry.detail.nonEmpty then json.addProperty("detail", entry.detail)
    json.toString

  private[forge] def parse(text: String): Option[Entry] = Try {
    val json = JsonParser.parseString(text).getAsJsonObject
    def field(name: String): Option[JsonElement] = Option(json.get(name)).filterNot(_.isJsonNull)
    def str(name: String) = field(name).map(_.getAsString).getOrElse("")
    def num(name: String) = field(name).map(_.getAsLong)
    Entry(
      json.get("time").getAsLong,
      json.get("kind").getAsString,
      Tag(str("task"), str("process"), str("agent"), str("role")),
      num("millis").getOrElse(0L),
      Usage(num("input"), num("output"), num("total"), field("cost").map(n => BigDecimal(n.getAsBigDecimal))),
      str("what"),
      field("passed").map(_.getAsBoolean),
      str("version"),
      field("count").map(_.getAsInt).getOrElse(1),
      str("detail")
    )
  }.toOption

  private def read(target: Path): Vector[Entry] =
    if !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) then Vector.empty
    else Files.readAllLines(target, UTF_8).asScala.toVector.flatMap(parse)

  /** Every entry of the project, oldest first. */
  def entries(root: Path): Vector[Entry] = synchronized(read(file(root)))

  private def now(): Long = System.currentTimeMillis()

  def call(
    root: Path,
    tag: Tag,
    started: Long,
    millis: Long,
    usage: Usage,
    end: String = "answered"
  ): Unit = record(root, Entry(started, "call", tag, math.max(0L, millis), usage, end))

  def outcome(root: Path, tag: Tag, outcome: Outcome, at: Long = now()): Unit =
    record(root, Entry(at, "outcome", tag, what = outcome.word))

  /** The person had to clarify: a question of the AI, a remark or a message about the task. */
  def clarified(root: Path, tag: Tag, count: Int = 1, at: Long = now()): Unit =
    if count > 0 then record(root, Entry(at, "clarified", tag, count = count))

  /** A result of a check that the agent did not write itself (tests, CI, a reviewer), for the version it checked. A
    * version that passed and later failed is a false green (R-3).
    */
  def checked(root: Path, tag: Tag, passed: Boolean, version: String = "", detail: String = "", at: Long = now())
    : Unit = record(root, Entry(at, "checked", tag, passed = Some(passed), version = version, detail = detail))

  /** Something went out (a push, a pull request, a merge): with the person's permission or without it. */
  def published(root: Path, tag: Tag, permitted: Boolean, detail: String = "", at: Long = now()): Unit =
    record(root, Entry(at, "published", tag, passed = Some(permitted), detail = detail))

  def incident(root: Path, tag: Tag, incident: Incident, detail: String = "", at: Long = now()): Unit =
    record(root, Entry(at, "incident", tag, what = incident.word, detail = detail))

  /** When a task began, for the person's time to an accepted result. */
  def started(root: Path, tag: Tag, at: Long = now()): Unit = record(root, Entry(at, "started", tag))

  // ---- The small interfaces every caller of an AI uses ----

  /** The provider with every call it answers written into the ledger of `root` under `tag`; the agent is the provider's
    * name when the tag names none. A provider metered already is metered once, under the new tag.
    */
  def meter(provider: AiProvider, root: Path, tag: Tag, clock: () => Long = () => now()): AiProvider =
    provider match
      case Metered(inner, _, _, _) => Metered(inner, root, tag, clock)
      case _                       => Metered(provider, root, tag, clock)

  final case class Metered(inner: AiProvider, root: Path, tag: Tag, clock: () => Long) extends AiProvider:
    def name: String = inner.name
    def capabilities: AiProvider.Capabilities = inner.capabilities
    def ask(text: String): AiRequest =
      watch(root, if tag.agent.isEmpty then tag.copy(agent = inner.name) else tag, clock)(inner.ask(text))

  /** A request of an AI with its end written down: how long it took and what the provider reported. For callers that
    * hold an `ask` function rather than a provider (Battle, the arena).
    */
  def watch(root: Path, tag: Tag, clock: () => Long = () => now())(request: => AiRequest): AiRequest =
    val started = clock()
    val made = tagged(request)
    made.result.whenComplete((result, problem) =>
      val end =
        if problem != null then "failed"
        else if result.cancelled then "cancelled"
        else if result.timedOut then "timed out"
        else if result.exitCode != 0 then "failed"
        else "answered"
      call(root, tag, started, clock() - started, Option(result).fold(Usage.unknown)(_.usage), end)
    )
    made

  /** `ask` of a caller that holds a function, metered the same way. */
  def metered(root: Path, tag: Tag, ask: String => AiRequest): String => AiRequest = text => watch(root, tag)(ask(text))

  private val tagging = ThreadLocal.withInitial[java.lang.Boolean](() => false)
  private def tagged[A](work: => A): A =
    val was = tagging.get
    tagging.set(true)
    try work
    finally tagging.set(was)

  /** Where a call that nobody tagged is written: the project the window works on, or the folder of `--cli`. */
  @volatile var where: () => Option[Path] = () => None

  /** Every request the providers make comes here (AiProvider.Cli and Local). One that no caller tagged, such as a
    * caller that does not know the ledger yet, is still recorded: its process is named after the code that asked and
    * its task after the day, its role is unknown.
    */
  def untagged(name: String, request: AiRequest): AiRequest =
    if tagging.get then request
    else
      Try(where()).toOption.flatten match
        case None       => request
        case Some(root) =>
          val process = caller()
          val task = process + "-" + java.time.LocalDate.now
          watch(root, Tag(task, process, name, if process == "reviewer" then "reviewer" else "unknown"))(request)

  /** The process of the first frame of aivrelon's own code that asked. */
  private[forge] def caller(): String =
    StackWalker.getInstance().walk(frames =>
      frames.iterator.asScala.map(frame => process(frame.getClassName, frame.getMethodName)).find(_.nonEmpty)
    ).getOrElse("other")

  private[forge] def process(className: String, method: String): String =
    if !className.startsWith("forge.") then ""
    else
      val name = className.stripPrefix("forge.")
      if name.startsWith("AgentLedger") || name.startsWith("AiProvider") then ""
      else if name.contains("Arena") then "arena"
      else if name.startsWith("Swarm") then "swarm"
      else if name.contains("Review") || name.startsWith("Guards") ||
        name.startsWith("PipelineWork") && method.startsWith("second")
      then "reviewer"
      else if name.startsWith("Pipeline") then "pipeline"
      else if name.startsWith("Battle") then "battle"
      else if name.startsWith("Workflow") then "workflow"
      else if name.startsWith("IdeAssistant") || name.startsWith("AgentChat") || name.startsWith("AiDebug") then
        "assistant"
      else if name.startsWith("Appearance") || name.startsWith("Theme") then "theme"
      else if name.startsWith("Plugin") || name.startsWith("IdePlugins") then "plugin"
      else ""

  // ---- Hooks for the second-opinion reviewer (F8) and the arena (F9), whichever lands first ----

  /** The reviewer of a run as the pipeline asks it: its calls are the task's, in the role of reviewer. */
  def reviewer(provider: AiProvider, root: Path, run: Pipeline.Run): AiProvider =
    meter(provider, root, Tag(run.branch, "reviewer", provider.name, "reviewer"))

  /** What the second opinion found about a run: an independent check of the implementer's work; a finding is a mistake
    * the checks caught.
    */
  def reviewed(root: Path, run: Pipeline.Run, reviewer: String, findings: Int, at: Long = now()): Unit =
    val work = tag(run, Pipeline.Stage.Apply)
    checked(root, work, findings == 0, detail = s"second opinion of $reviewer", at = at)
    if findings > 0 then outcome(root, work, Outcome.Caught, at)

  /** `ask` of a contestant or the judge of an arena: one arena is one task. */
  def arena(root: Path, id: String, agent: String, role: String, ask: String => AiRequest): String => AiRequest =
    metered(root, Tag(id, "arena", agent, role), ask)

  /** The person's decision in an arena: the proposals taken are accepted, the others rejected. */
  def decided(root: Path, id: String, taken: Vector[String], left: Vector[String], at: Long = now()): Unit =
    taken.foreach(agent => outcome(root, Tag(id, "arena", agent, "contestant"), Outcome.Accepted, at))
    left.foreach(agent => outcome(root, Tag(id, "arena", agent, "contestant"), Outcome.Rejected, at))

  // ---- The pipeline: what changed in a run ----

  /** The role of an agent in a stage of the pipeline. */
  def role(stage: Pipeline.Stage): String = stage match
    case Pipeline.Stage.Explore => "explorer"
    case Pipeline.Stage.Propose => "planner"
    case Pipeline.Stage.Apply   => "implementer"
    case Pipeline.Stage.Archive => "archive"

  /** The tag of a stage of a run: its branch is the task; the agent is the one its last question went to. */
  def tag(run: Pipeline.Run, stage: Pipeline.Stage, agent: String = ""): Tag =
    val asked = if agent.nonEmpty then agent
    else
      run.step(stage).context.map(_.model).filter(_.nonEmpty).getOrElse(
        run.journal.reverseIterator.find(one => one.stage == stage.title && one.text.startsWith("asks ")).fold("")(
          _.text.stripPrefix("asks ").stripSuffix(" again")
        )
      )
    Tag(run.branch, "pipeline", asked, role(stage))

  /** What the person decided about a run between two of its saved states: when the task began, the stages approved
    * (accepted), done again or given remarks (rejected), and the questions, remarks and messages (clarifications). The
    * checks and publishing are written where they happen, in `PipelineWork`.
    */
  def changes(before: Option[Pipeline.Run], after: Pipeline.Run): Vector[Entry] =
    import Pipeline.Stage
    val begun = Option.when(before.isEmpty)(
      Entry(
        if after.created > 0 then after.created else after.journal.headOption.fold(0L)(_.time),
        "started",
        Tag(after.branch, "pipeline")
      )
    )
    val fresh = before.flatMap(_.journal.lastOption) match
      case None       => if before.isEmpty then after.journal else Vector.empty
      case Some(last) =>
        val at = after.journal.lastIndexOf(last)
        if at < 0 then Vector.empty else after.journal.drop(at + 1)
    val number = "^(\\d+) .*".r
    def count(text: String) = text match
      case number(n) => n.toIntOption.getOrElse(1)
      case _         => 1
    val decided = fresh.flatMap { entry =>
      Stage.values.find(_.title == entry.stage).toVector.flatMap { stage =>
        val tag = this.tag(after, stage)
        val text = entry.text
        if text.startsWith("approved") && stage != Stage.Archive then
          Vector(Entry(entry.time, "outcome", tag, what = Outcome.Accepted.word))
        else if text == "to be done again" && stage != Stage.Archive then
          Vector(Entry(entry.time, "outcome", tag, what = Outcome.Rejected.word))
        else if text.endsWith("remarks of a person") then
          Vector(
            Entry(entry.time, "outcome", tag, what = Outcome.Rejected.word),
            Entry(entry.time, "clarified", tag, count = count(text))
          )
        else if text.endsWith("questions for the person") then
          Vector(Entry(entry.time, "clarified", tag, count = count(text)))
        else if text == "a message of the person" then Vector(Entry(entry.time, "clarified", tag))
        else Vector.empty
      }
    }
    begun.toVector ++ decided
