package forge

import java.nio.file.{Files, Path, Paths}

/** `--cli <folder> arena ...`: the arena without the window. A run ends with the verdict and waits, like in the window,
  * for the person to approve, reject with a reason or edit points.
  */
object ArenaCli:
  val usage: String =
    """  arena <brief.md> [--with <assistant>]... [--judge <assistant>]   questions to several assistants, one per stance,
    |                  and a judge's verdict that waits for your decision
    |  arena list | show <id> | approve <id> | edit <id> <point> <text> | reject <id> <reason> [--with ...] [--judge ...]
    |""".stripMargin

  /** The assistants of the window: the installed programs first, so that the usual judge is one, then the local models
    * of AI Setup.
    */
  def providers(): Vector[AiProvider] =
    val all = AiProvider.all(LocalAI.load(Settings.root.node("localModels")))
    all.filterNot(_.isInstanceOf[AiProvider.Local]) ++ all.filter(_.isInstanceOf[AiProvider.Local])

  private def rows(lines: String): Vector[Cli.Row] =
    lines.linesIterator.toVector.map(line => Cli.Row(line, Vector("line" -> line)))

  private def next(record: Arena.Record): Vector[Cli.Row] =
    if record.state != Arena.State.Waiting then Vector.empty
    else
      Vector(Cli.Row(
        s"Arena ${record.id} waits: arena approve ${record.id} | arena reject ${record.id} <reason> | arena edit ${record.id} <point> <text>",
        Vector("arena" -> record.id, "state" -> record.state.toString)
      ))

  private def shown(record: Arena.Record): Vector[Cli.Row] = rows(Arena.verdictText(record)) ++ next(record)

  /** `--with` and `--judge` name assistants; without `--with` every assistant that is set up takes a stance in turn. */
  private def chosen(options: Vector[String], providers: Vector[AiProvider]): (Vector[AiProvider], AiProvider) =
    def read(left: Vector[String], wanted: Vector[String], judge: Option[String]): (Vector[String], Option[String]) =
      left match
        case "--with" +: name +: more  => read(more, wanted :+ name, judge)
        case "--judge" +: name +: more => read(more, wanted, Some(name))
        case Vector()                  => wanted -> judge
        case other                     => throw IllegalArgumentException("Unknown option " + other.head)
    val (wanted, judge) = read(options, Vector.empty, None)
    require(
      providers.nonEmpty,
      "No assistant is set up on this computer: install Claude, Codex or Kimi, or add a local model"
    )
    def find(name: String) =
      providers.find(_.name == name).getOrElse(
        throw IllegalArgumentException(s"No assistant $name; there are: " + providers.map(_.name).mkString(", "))
      )
    val contestants = if wanted.isEmpty then providers else wanted.map(find)
    contestants -> judge.fold(contestants.head)(find)

  private def run(
    root: Path,
    brief: Arena.Brief,
    options: Vector[String],
    providers: Vector[AiProvider]
  ): Arena.Record =
    val (speakers, judge) = chosen(options, providers)
    val contestants = Arena.contestants(brief, speakers.map(one => one.name -> one.ask))
    Arena.start(root, brief, contestants, judge.name -> judge.ask).result.get().fold(
      problem => throw IllegalArgumentException(problem),
      identity
    )

  private def loaded(root: Path, id: String) =
    Arena.load(root, id).fold(problem => throw IllegalArgumentException(problem), identity)

  def answer(root: Path, rest: Vector[String], providers: () => Vector[AiProvider]): Vector[Cli.Row] = rest match
    case Vector("list") =>
      Arena.list(root).flatMap(id => Arena.load(root, id).toOption).map(record =>
        Cli.Row(
          s"${record.id}  ${record.state.toString.toLowerCase}  ${record.brief.title}",
          Vector("arena" -> record.id, "state" -> record.state.toString, "title" -> record.brief.title)
        )
      )
    case Vector("show", id)    => shown(loaded(root, id))
    case Vector("approve", id) =>
      val done =
        Arena.approve(root, loaded(root, id)).fold(problem => throw IllegalArgumentException(problem), identity)
      done.tasks.map(name =>
        Cli.Row(s"specs/$name/requirements.md", Vector("task" -> name, "file" -> s"specs/$name/requirements.md"))
      )
    case "edit" +: id +: point +: words if words.nonEmpty =>
      val record = Arena.edit(loaded(root, id), point, words.mkString(" ")).fold(
        problem => throw IllegalArgumentException(problem),
        identity
      )
      Arena.save(root, record).fold(problem => throw IllegalArgumentException(problem), _ => shown(record))
    case "reject" +: id +: reason +: options =>
      val record = loaded(root, id)
      require(record.state == Arena.State.Waiting, "This verdict was already decided")
      val brief =
        Arena.rejected(record.brief, reason).fold(problem => throw IllegalArgumentException(problem), identity)
      // The old verdict is marked only when the new one is there, so that a failed run can be rejected again.
      val again = run(root, brief, options, providers())
      Arena.save(root, record.copy(state = Arena.State.Rejected, reason = reason))
        .fold(problem => throw IllegalArgumentException(problem), identity)
      FlightRecorder.record(root, "arena", s"rejected ${record.id}, ran again as ${again.id}")
      shown(again)
    case file +: options if !Set("list", "show", "approve", "edit", "reject")(file) =>
      val path = Paths.get(file)
      require(Files.isRegularFile(path), "No brief " + file)
      val brief =
        Arena.Brief.parse(Files.readString(path)).fold(problem => throw IllegalArgumentException(problem), identity)
      shown(run(root, brief, options, providers()))
    case _ => throw IllegalArgumentException("Usage:\n" + usage)
