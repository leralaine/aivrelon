package forge

import com.google.gson.{JsonArray, JsonObject}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What one request to an AI carried: every part with its kind, its name, its version and whether it went whole, was
  * shortened or was left out, and the secrets taken out of it. The Context view shows it beside the answer (F6).
  */
final case class SentContext(items: Vector[SentContext.Item], model: String = "", time: Long = 0):
  import SentContext.*
  def shortened: Vector[Item] = items.filter(_.fit == Fit.Shortened)
  def leftOut: Vector[Item] = items.filter(_.fit == Fit.LeftOut)
  def removed: Int = items.map(_.removed.size).sum
  def of(part: Part): Vector[Item] = items.filter(_.part == part)

  /** One line for a button or a journal: how many parts and what happened to them. */
  def summary: String =
    val sent = items.count(_.fit != Fit.LeftOut)
    (Vector(s"$sent ${if sent == 1 then "part" else "parts"} sent") ++
      Option.when(shortened.nonEmpty)(s"${shortened.size} shortened") ++
      Option.when(leftOut.nonEmpty)(s"${leftOut.size} left out") ++
      Option.when(removed > 0)(s"$removed ${if removed == 1 then "secret" else "secrets"} removed")).mkString(" · ")

object SentContext:
  enum Part(val title: String):
    case Request extends Part("Request")
    case Rules extends Part("Project rules")
    case Decisions extends Part("Decisions and where the task stands")
    case Criteria extends Part("Criteria and remarks")
    case File extends Part("Files")
    case Run extends Part("Results of runs")
    case Dialog extends Part("Dialog")
    case Other extends Part("Other")

  enum Fit(val word: String):
    case Whole extends Fit("whole")
    case Shortened extends Fit("shortened")
    case LeftOut extends Fit("left out")

  /** `size` is the length of the part before it was sent, `sent` what went; `why` says why it was shortened or left
    * out; `removed` names each secret taken out, by kind and line, never by its value.
    */
  final case class Item(
    part: Part,
    name: String,
    version: String = "",
    size: Int = 0,
    sent: Int = 0,
    fit: Fit = Fit.Whole,
    why: String = "",
    removed: Vector[String] = Vector.empty
  )

  val empty: SentContext = SentContext(Vector.empty)

  def json(context: SentContext): JsonObject =
    val o = JsonObject()
    o.addProperty("model", context.model)
    o.addProperty("time", context.time)
    val list = JsonArray()
    context.items.foreach { item =>
      val i = JsonObject()
      i.addProperty("part", item.part.productPrefix)
      i.addProperty("name", item.name)
      i.addProperty("version", item.version)
      i.addProperty("size", item.size)
      i.addProperty("sent", item.sent)
      i.addProperty("fit", item.fit.productPrefix)
      i.addProperty("why", item.why)
      val removed = JsonArray()
      item.removed.foreach(removed.add)
      i.add("removed", removed)
      list.add(i)
    }
    o.add("items", list)
    o

  /** What `json` wrote; an item it cannot read is left out rather than losing the whole list. */
  def read(o: JsonObject): SentContext =
    def str(of: JsonObject, key: String) = Option(of.get(key)).filterNot(_.isJsonNull).map(_.getAsString).getOrElse("")
    def num(of: JsonObject, key: String) = Option(of.get(key)).filterNot(_.isJsonNull).map(_.getAsLong).getOrElse(0L)
    val items = Option(o.getAsJsonArray("items")).toVector.flatMap(_.asScala.toVector).flatMap(element =>
      Try {
        val i = element.getAsJsonObject
        Item(
          Part.valueOf(str(i, "part")),
          str(i, "name"),
          str(i, "version"),
          num(i, "size").toInt,
          num(i, "sent").toInt,
          Fit.valueOf(str(i, "fit")),
          str(i, "why"),
          Option(i.getAsJsonArray("removed")).toVector.flatMap(_.asScala.toVector).map(_.getAsString)
        )
      }.toOption
    )
    SentContext(items, str(o, "model"), num(o, "time"))

/** Builds the text of a request part by part and, at the same time, the list of what it carried, so that the two never
  * differ. Every part goes through `SecretFilter` first. `room` is how many characters all parts may take together: a
  * part that does not fit any more is left out, and both the request and the list say so. Used on one thread.
  */
final class ContextPack(private var room: Int = Int.MaxValue):
  import SentContext.*
  private val items = Vector.newBuilder[Item]

  def left: Int = room

  /** The text of a part as it goes out, or "" when it is left out. `most` shortens a long part, keeping its beginning
    * and its end with a mark between them that the AI reads too.
    */
  def add(
    part: Part,
    name: String,
    text: String,
    most: Int = Int.MaxValue,
    version: String = "",
    why: String = ""
  ): String =
    val (clean, removed) = SecretFilter.clean(text)
    val limit = math.min(most, room)
    if clean.isEmpty then
      items += Item(part, name, version, 0, 0, Fit.Whole, why, removed)
      ""
    else if limit < ContextPack.least && clean.length > limit then
      items += Item(part, name, version, text.length, 0, Fit.LeftOut, "no room was left in the request", removed)
      ""
    else
      val (sent, reason) =
        if clean.length <= limit then (clean, "")
        else
          val shown = ContextPack.shorten(clean, limit, name)
          (shown, if most < room then s"longer than its limit of $most characters" else "the request was full")
      room -= sent.length
      items += Item(
        part,
        name,
        version,
        text.length,
        sent.length,
        if reason.isEmpty then Fit.Whole else Fit.Shortened,
        Seq(why, reason).filter(_.nonEmpty).mkString("; "),
        removed
      )
      sent

  /** A part that was not sent at all, with the reason: both the request and the Context view name it. */
  def leave(part: Part, name: String, why: String, version: String = "", size: Int = 0): Unit =
    items += Item(part, name, version, size, 0, Fit.LeftOut, why)

  /** A part whose text another part carries (a file read in the dialog), kept in the list with its own fit. */
  def note(item: Item): Unit = items += item

  def result(model: String = "", time: Long = System.currentTimeMillis()): SentContext =
    SentContext(items.result(), model, time)

object ContextPack:
  /** A part is never shortened to less than this: a few hundred characters of a file mislead more than they help. */
  val least = 400

  /** Git's id of a text as a blob (what `git hash-object` says), short: the version of a file that was sent. */
  def version(text: String): String = version(text.getBytes(UTF_8))

  def version(bytes: Array[Byte]): String =
    val digest = java.security.MessageDigest.getInstance("SHA-1")
    digest.update(s"blob ${bytes.length}\u0000".getBytes(UTF_8))
    java.util.HexFormat.of().formatHex(digest.digest(bytes)).take(10)

  /** The beginning and the end of a long text, with a mark that says how much of what was left out. */
  def shorten(text: String, most: Int, name: String): String =
    if text.length <= most then text
    else
      val mark =
        s"\n[… ${text.length - most} characters of $name left out here: it is longer than the request allows …]\n"
      val keep = math.max(0, most - mark.length)
      text.take(keep - keep / 3) + mark + text.takeRight(keep / 3)

/** Takes out of a text what looks like a password, a key or a token before it goes to an AI (the patterns of
  * aivrelon-105's `SecretLook` and of the Flight Recorder). Each removal is named by its kind and line, never by the
  * value.
  */
object SecretFilter:
  val mark = "[secret removed]"

  private val block =
    """-----BEGIN ([A-Z ]*)PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|\z)""".r
  private def quoted(quote: Char): scala.util.matching.Regex =
    val q = java.util.regex.Pattern.quote(quote.toString)
    // A character of the value: an escaped one (the quote itself included), or any but the quote and the line's end.
    val one = s"(?:\\\\.|[^$quote\\\\\\n])"
    ("""(?i)\b([\w.-]*(?:password|passwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key)[\w.-]*["']?""" +
      s"""\\s*[:=]\\s*)$q(?!\\$$)(?=$one*\\S)$one{4,}$q""").r

  private val rules: Vector[(scala.util.matching.Regex, String, String)] = Vector(
    (SecretLook.keys, "an access key", mark),
    ("""(?i)\b([a-z][a-z0-9+.-]*://[^/\s:@]+:)[^/\s@$]+@""".r, "a password in an address", "$1" + mark + "@"),
    ("""(?i)\b(bearer\s+)[A-Za-z0-9._~+/=-]{12,}""".r, "an authorization token", "$1" + mark),
    // One rule for each kind of quote: the other kind may stand inside the value.
    (quoted('"'), "a quoted password or key", "$1\"" + mark + "\""),
    (quoted('\''), "a quoted password or key", "$1'" + mark + "'"),
    (
      ("""\b((?:export\s+)?(?:[A-Z][A-Z0-9_]*)?(?:PASSWORD|PASSWD|SECRET|TOKEN|API_KEY|APIKEY|ACCESS_KEY|PRIVATE_KEY)""" +
        """[A-Z0-9_]*\s*[=:]\s*)(?![$"'])[^\s#]{4,}""").r,
      "a password or key of a variable",
      "$1" + mark
    ),
    (
      ("""(?im)^(\s*[\w.-]*(?:password|passwd|secret|token|api[_-]?key)[\w.-]*\s*[:=]\s*)""" +
        """(?=[^\s]*\d)[^\s$"'(){}\[\],;]{6,}\s*$""").r,
      "a password or key in a setting",
      "$1" + mark
    )
  )

  /** The text without the secrets, and what was removed: "an access key, line 3". */
  def clean(text: String): (String, Vector[String]) =
    if text.isEmpty then (text, Vector.empty)
    else
      val found = Vector.newBuilder[String]
      def line(in: String, at: Int): Int = in.substring(0, at).count(_ == '\n') + 1
      val keyless = block.replaceAllIn(
        text,
        m =>
          found += s"a private key, line ${line(text, m.start)}"
          scala.util.matching.Regex.quoteReplacement(mark)
      )
      def replaced(part: String, at: Int, rule: (scala.util.matching.Regex, String, String)): String =
        val (pattern, kind, replacement) = rule
        pattern.replaceAllIn(
          part,
          m =>
            found += s"$kind, line ${at + 1}"
            // The groups are filled in by hand and the result quoted: a value with `$` in it must not be read as a
            // reference to a group.
            scala.util.matching.Regex.quoteReplacement(
              "\\$(\\d)".r.replaceAllIn(
                replacement,
                g => scala.util.matching.Regex.quoteReplacement(Option(m.group(g.group(1).toInt)).getOrElse(""))
              )
            )
        )
      // A mark put in by an earlier rule is left alone: later rules see only the text between marks.
      val lines = keyless.split("\n", -1).zipWithIndex.map { (row, at) =>
        rules.foldLeft(row)((now, rule) =>
          now.split(java.util.regex.Pattern.quote(mark), -1).map(replaced(_, at, rule)).mkString(mark)
        )
      }
      (lines.mkString("\n"), found.result())

  /** `answered` with the secrets of `original` put back: a line the AI gave back as it saw it, mark included, gets its
    * value again. Lines that look the same once cleaned but held different values are given back in their order, and
    * only when the answer has as many of them as the original; otherwise they keep the mark, and the caller refuses the
    * answer rather than guess which value goes where.
    */
  def restore(original: String, answered: String): String =
    // A private key spans lines: it is given back whole, and its lines are not taken one by one.
    val spans = block.findAllMatchIn(original).map { m =>
      val start = original.lastIndexOf('\n', m.start - 1) + 1
      val end = Some(original.indexOf('\n', m.end)).filter(_ >= 0).getOrElse(original.length)
      (start, end)
    }.toVector
    val blocks = spans.map((start, end) =>
      val whole = original.substring(start, end)
      this.clean(whole)._1 -> whole
    )
    val starts = original.split("\n", -1).toVector.scanLeft(0)(_ + _.length + 1)
    val lines = original.split("\n", -1).toVector.zip(starts).flatMap { (line, at) =>
      val (clean, removed) = this.clean(line)
      Option.when(removed.nonEmpty && !spans.exists((start, end) => at >= start && at <= end))(clean -> line)
    }
    val known = (lines ++ blocks).groupMap(_._1)(_._2)
    val rows = answered.split("\n", -1).toVector
    val wanted = rows.filter(_.contains(mark)).groupMapReduce(identity)(_ => 1)(_ + _)
    val used = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    rows.map { line =>
      if !line.contains(mark) then line
      else
        known.get(line) match
          case Some(values) if values.distinct.size == 1   => values.head
          case Some(values) if wanted(line) == values.size =>
            val at = used(line)
            used(line) = at + 1
            values(at)
          case _ => line
    }.mkString("\n")

  /** Whether `text` still holds a mark that is not the file's own: a line with the mark that `original` does not have
    * as it is. Checked line by line, so a literal mark taken out elsewhere cannot cover a secret that was not put back.
    */
  def unresolved(original: String, text: String): Boolean =
    val own = original.split("\n", -1).filter(_.contains(mark)).toSet
    text.split("\n", -1).exists(line => line.contains(mark) && !own(line))

  /** Where an edit of the assistant applies in `text` when its `before` was written from what the AI saw, marks
    * included: each mark stands for the value on that line, found by the text around it. The place must be found once.
    * A line of `after` with marks gets the values of the line of `before` that reads the same, so a value never moves
    * to another setting. Gives the start, the end and `after` with the values; None when the place is not found once,
    * or a line of `after` with marks reads like no line of `before` (or like two with other values).
    */
  def locate(text: String, before: String, after: String): Option[(Int, Int, String)] =
    if before.isEmpty then None
    else
      val quoted = java.util.regex.Pattern.quote(mark)
      // A mark at the very end has nothing after it to stop at: its value runs to the end of the line.
      val parts = before.split(quoted, -1).toVector
      val pattern =
        (parts.map(java.util.regex.Pattern.quote).mkString("([^\n]+?)") +
          (if parts.size > 1 && parts.last.isEmpty then "(?=\\n|\\z)" else "")).r
      // Found once: no other match starts after the first one, overlapping ones included ("ana" in "banana").
      pattern.findFirstMatchIn(text).filterNot(first => pattern.pattern.matcher(text).find(first.start + 1)) match
        case Some(one) =>
          val values = (1 to one.groupCount).map(one.group).toVector
          // The values of each line of `before`, in their order on it.
          val perLine = before.split("\n", -1).toVector.foldLeft((Vector.empty[(String, Vector[String])], 0)) {
            case ((lines, used), line) =>
              val n = line.split(quoted, -1).length - 1
              (if n == 0 then lines else lines :+ (line -> values.slice(used, used + n)), used + n)
          }._1.groupMap(_._1)(_._2).view.mapValues(_.distinct).toMap
          val rows = after.split("\n", -1).toVector.map { line =>
            if !line.contains(mark) then Some(line)
            else
              perLine.get(line) match
                case Some(Vector(own)) =>
                  Some(line.split(quoted, -1).toVector.zipAll(own, "", "").map(_ + _).mkString)
                case _ => None
          }
          Option.when(rows.forall(_.nonEmpty))((one.start, one.end, rows.flatten.mkString("\n")))
        case _ => None

/** Facts and assumptions of a plan: the AI writes `Fact: … (path:line)` for what it found in the project and
  * `Assumption: …` for what it assumed. A fact is proved when its file is in the project and has that line.
  */
object PlanMarks:
  enum Kind:
    case Fact, Assumption

  final case class Mark(kind: Kind, text: String, place: Option[(String, Int)], proved: Boolean):
    def where: String = place.fold("")((file, line) => s"$file:$line")

  /** What the AI is told wherever it plans. */
  val instruction: String =
    "When you plan or explain how the project works, keep facts apart from assumptions: write each thing you found in " +
      "the project on its own line as \"Fact: what you found (path/from/the/root:line)\", and each thing you did not " +
      "check as \"Assumption: what you assume\". A fact without a file and a line counts as an assumption."

  private val row =
    """(?i)^\s*(?:[-*]\s+|\d+[.)]\s+)?(?:\*\*|__)?(facts?|assumptions?)(?:\*\*|__)?\s*:(?:\*\*|__)?\s*(.+)$""".r
  private val placed = """`?([\w./@+-]*[\w-]\.[\w]+|[\w.@+-]+(?:/[\w.@+-]+)+):(\d+)(?:[-–]\d+)?`?""".r

  def read(text: String, root: Option[Path]): Vector[Mark] =
    val base = root.flatMap(r => Try(r.toRealPath()).toOption)
    var lines = Map.empty[Path, Int]
    def count(file: Path): Int =
      lines.getOrElse(
        file, {
          val n = Try(scala.util.Using.resource(Files.lines(file, UTF_8))(_.count().toInt)).getOrElse(0)
          lines += file -> n
          n
        }
      )
    text.linesIterator.flatMap {
      case row(word, said) =>
        val kind = if word.toLowerCase.startsWith("fact") then Kind.Fact else Kind.Assumption
        val place = placed.findFirstMatchIn(said).map(m => m.group(1).stripPrefix("./") -> m.group(2).toInt)
        val proved = kind == Kind.Fact && place.exists((name, line) =>
          base.exists { top =>
            Try(top.resolve(name).normalize).toOption.filter(_.startsWith(top)).exists(file =>
              Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && line >= 1 && line <= count(file)
            )
          }
        )
        Some(Mark(kind, said.trim, place, proved))
      case _ => None
    }.toVector

  /** One line for a journal: how many facts were proved, how many were not, how many assumptions. */
  def summary(marks: Vector[Mark]): String =
    if marks.isEmpty then "no facts or assumptions are marked"
    else
      val facts = marks.filter(_.kind == Kind.Fact)
      val unproved = facts.filterNot(_.proved)
      s"${facts.count(_.proved)} facts with their place in the project" +
        (if unproved.isEmpty then ""
         else
           s", ${unproved.size} unproved (${unproved.take(3).map(m => if m.where.isEmpty then "no place" else m.where)
               .mkString(", ")})") +
        s", ${marks.count(_.kind == Kind.Assumption)} assumptions"
