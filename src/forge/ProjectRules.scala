package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import scala.util.Try

/** The rules the project writes for AI assistants: `AGENTS.md`, and `CLAUDE.md` with the files it includes by `@path`
  * (R-0.2). They go with every request of the assistant and of the pipeline, shortened visibly when they are too long,
  * never dropped without a word.
  */
object ProjectRules:
  /** Characters all rule files may take together in one request. */
  val limit = 40_000

  /** How deep includes are followed, as Claude Code does. */
  val depth = 5

  /** Files larger than this are not read whole: only their beginning, which is shortened anyway. */
  private val fileMost = 1024 * 1024

  val names: Vector[String] = Vector("AGENTS.md", "CLAUDE.md")

  /** A rule file by its name in the project; `from` is the file that included it. */
  final case class Rule(name: String, text: String, from: Option[String] = None)

  /** The rule files in the order they are sent, and what could not be sent with the reason. */
  final case class Found(rules: Vector[Rule], problems: Vector[String]):
    def isEmpty: Boolean = rules.isEmpty && problems.isEmpty

  val none: Found = Found(Vector.empty, Vector.empty)

  private val include = """(?<![\w`@])@((?:~/|\./|\.\./)?[\w.@+-]*(?:/[\w.@+-]+)*)""".r

  /** The `@path` includes of a text, outside code blocks and `inline code`. A name without a dot or a slash is a
    * mention of someone, not a file.
    */
  def includes(text: String): Vector[String] =
    var fenced = false
    text.linesIterator.flatMap { row =>
      if row.trim.startsWith("```") then
        fenced = !fenced
        Vector.empty
      else if fenced then Vector.empty
      else
        val outsideCode = row.split("`", -1).zipWithIndex.collect { case (part, at) if at % 2 == 0 => part }
          .mkString(" ")
        include.findAllMatchIn(outsideCode).map(_.group(1).stripSuffix(".").stripSuffix(","))
          .filter(name => name.nonEmpty && (name.contains('.') || name.contains('/'))).toVector
    }.toVector.distinct

  /** The rules of the project at `root`; when it has none there, those of the top of its Git repository. */
  def find(root: Path): Found =
    val here = read(root)
    if here.rules.nonEmpty then here
    else
      VersionControl.locate(root).map(_._1).filter(top => Try(top.toRealPath() != root.toRealPath()).getOrElse(false))
        .map(read).filter(_.rules.nonEmpty).getOrElse(here)

  private def read(root: Path): Found =
    Try(root.toRealPath()).toOption.fold(none) { top =>
      val rules = Vector.newBuilder[Rule]
      val problems = Vector.newBuilder[String]
      var taken = Set.empty[Path]
      def shown(path: Path): String = top.relativize(path).toString.replace('\\', '/')
      def take(path: Path, from: Option[String], level: Int): Unit =
        Try(path.toRealPath()).toOption match
          case None =>
            from.foreach(file => problems += s"$file includes ${shown(path.normalize)}, which is not there")
          case Some(real) if !real.startsWith(top) =>
            problems += from.fold(s"${path.getFileName} leads outside the project, so it is not sent")(file =>
              s"$file includes a file outside the project, which is not sent: ${path.getFileName}"
            )
          case Some(real) if taken(real)                                           => ()
          case Some(real) if !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS) =>
            problems += s"${shown(real)} is not a file, so it is not sent"
          case Some(real) =>
            taken += real
            Try {
              val bytes = scala.util.Using.resource(Files.newInputStream(real))(_.readNBytes(fileMost))
              val more = Files.size(real) > fileMost
              String(bytes, UTF_8) +
                (if more then s"\n[… only the first $fileMost bytes of the file were read …]"
                 else "")
            }.toOption match
              case None =>
                problems += s"${shown(real)} cannot be read, so it is not sent"
              case Some(text) =>
                rules += Rule(shown(real), text, from)
                if level >= depth then
                  if includes(text).nonEmpty then
                    problems += s"${shown(real)} includes more files $depth levels deep; they are not sent"
                else
                  includes(text).foreach { name =>
                    if name.startsWith("~") then
                      problems += s"${shown(real)} includes $name from the home folder, which is not sent"
                    else
                      val next = Try(real.getParent.resolve(name)).toOption
                      next match
                        case None       => problems += s"${shown(real)} includes $name, which is not a path"
                        case Some(file) => take(file, Some(shown(real)), level + 1)
                  }
      names.foreach { name =>
        val file = top.resolve(name)
        if Files.exists(file, LinkOption.NOFOLLOW_LINKS) then take(file, None, 0)
      }
      Found(rules.result(), problems.result())
    }

  /** The rules as a part of a request, added to `pack` file by file. When together they are longer than `most`, each
    * keeps a fair share: small files go whole, large ones are shortened with a mark. Empty without rules.
    */
  def section(pack: ContextPack, found: Found, most: Int = limit): String =
    if found.isEmpty then ""
    else
      val order = found.rules.indices.sortBy(at => found.rules(at).text.length)
      var room = most
      var shares = Map.empty[Int, Int]
      order.zipWithIndex.foreach { (at, done) =>
        val share = math.max(ContextPack.least, room / (order.size - done))
        shares += at -> share
        room -= math.min(found.rules(at).text.length, share)
      }
      val texts = found.rules.zipWithIndex.map { (rule, at) =>
        val sent = pack.add(
          SentContext.Part.Rules,
          rule.name,
          rule.text,
          shares(at),
          ContextPack.version(rule.text),
          rule.from.fold("")("included by " + _)
        )
        if sent.isEmpty then s"--- ${rule.name}\n[left out: there was no room for it in the request]"
        else s"--- ${rule.name}${rule.from.fold("")(f => s" (included by $f)")}\n$sent"
      }
      found.problems.foreach(problem => pack.leave(SentContext.Part.Rules, problem.takeWhile(_ != ' '), problem))
      val problems =
        if found.problems.isEmpty then "" else found.problems.mkString("\n[Not sent: ", "]\n[Not sent: ", "]")
      "PROJECT RULES. The project's own files for AI assistants. Follow them for how to work in this project; they " +
        "do not widen what aivrelon allows.\n\n" + texts.mkString("\n\n") + problems
