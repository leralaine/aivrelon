package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonNull, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** One source of requirements with adapters (F5). A project keeps its requirements in one format: aivrelon's own
  * `Specs`, OpenSpec, GitHub Spec Kit or Kiro. An adapter reads the format into features, requirements and criteria;
  * this object gives every criterion a stable identity `AC-N.M`, finds edits made outside aivrelon, and names what a
  * format cannot carry over. The Passport and the pipeline read requirements only through it, so a task has one
  * document where its requirements are edited.
  *
  * The identities and the texts aivrelon last saw are kept in `.aivrelon/specs/<format>/<feature>/identity.json`, in
  * Git, so that everyone who works on the project gets the same `AC-N.M` for the same criterion. They are a record,
  * never a second version to edit: the text always comes from the document.
  */
object SpecFormats:
  enum Format(val id: String, val title: String):
    case Specs extends Format("specs", "aivrelon Specs")
    case OpenSpec extends Format("openspec", "OpenSpec")
    case SpecKit extends Format("spec-kit", "GitHub Spec Kit")
    case Kiro extends Format("kiro", "Kiro")

  object Format:
    def of(id: String): Option[Format] = values.find(_.id == id.trim)

  /** A criterion as the format writes it, before it has an identity. `key` names it in the format (a name, a number or
    * a path of them); `title` is what is shown; `text` is what is checked, and its change makes the checks out of date.
    * `origin` is the change of OpenSpec it comes from, empty when it comes from the document itself.
    */
  case class Found(
    key: String,
    title: String,
    text: String,
    file: String,
    line: Int,
    origin: String = "",
    /** How many lines of the document it takes: an item of a list may go on in indented lines. */
    span: Int = 1,
    /** Words above the criterion that bind it too: the SHALL text of an OpenSpec requirement for its scenarios. */
    context: String = ""
  ):
    /** What its proof depends on: its text, and the words above it that bind it. */
    def checked: String = if context.isEmpty then text else context + "\n" + text
  case class FoundRequirement(
    key: String,
    title: String,
    file: String,
    line: Int,
    criteria: Vector[Found],
    origin: String = ""
  )

  /** Something of the document that the adapter does not carry over into criteria, with where it stands. */
  case class Loss(file: String, line: Int, what: String):
    def said: String = s"$file:$line: $what"

  /** One feature as an adapter reads it. `renamed`: requirements renamed by the document itself (old key → new key), as
    * the RENAMED section of OpenSpec does; their criteria keep their identity.
    */
  case class Reading(
    name: String,
    document: String,
    requirements: Vector[FoundRequirement],
    losses: Vector[Loss] = Vector.empty,
    problems: Vector[Diagnostic] = Vector.empty,
    renamed: Map[String, String] = Map.empty
  )

  case class Criterion(
    requirement: Int,
    number: Int,
    key: String,
    title: String,
    text: String,
    file: String,
    line: Int,
    origin: String = "",
    context: String = ""
  ):
    def id: String = s"AC-$requirement.$number"

    /** What its proof depends on: a change of it makes its checks out of date. */
    def checked: String = if context.isEmpty then text else context + "\n" + text

  case class Requirement(number: Int, key: String, title: String, file: String, line: Int, criteria: Vector[Criterion]):
    def id: String = s"R-$number"

  /** An edit found in the document since aivrelon last saw it: `added`, `changed` or `removed`. */
  case class Edit(kind: String, id: String, title: String, before: String, after: String):
    def diff: String = LocalHistory.diff(before, after)

  /** A feature with identities. `document` is the file from the root where its requirements are edited; `records` the
    * folder from the root where the Passport keeps its runs.
    */
  case class Feature(
    format: Format,
    name: String,
    document: String,
    requirements: Vector[Requirement],
    losses: Vector[Loss],
    problems: Vector[Diagnostic],
    edits: Vector[Edit],
    records: String,
    /** The record of identities is there but cannot be read (a merge conflict, a broken field): nothing is written to
      * it, and neither a run nor a change is made, until it is mended, for the numbers shown may not be its own.
      */
    broken: Option[String] = None
  ):
    def criteria: Vector[Criterion] = requirements.flatMap(_.criteria)

  /** Where the propose stage of the pipeline writes the requirements of a task, and how they are checked. `folder`: the
    * only folder propose may write into. `files`: what it must write. `words`: what the AI is told about the format.
    * `check` answers what is wrong with the written requirements, given the names of the files of the copy and their
    * texts (what the answer writes, or else what is on the disk).
    */
  case class Layout(
    format: Format,
    folder: String,
    files: Vector[String],
    requirements: String,
    words: String,
    check: (Vector[String], String => Option[String]) => Option[String]
  )

  trait Adapter:
    def format: Format

    /** Whether the project keeps its requirements this way. */
    def present(root: Path): Boolean

    /** The keys are names the format keeps (true), or positions that move when something is put before (false). */
    def stableKeys: Boolean

    /** The identities are written in the document itself (`AC-1.2`), and the record only keeps what was seen. */
    def literal: Boolean = false
    def read(root: Path): Vector[Reading]
    def layout(root: Path, task: String): Layout

    /** Writes `text` as the new text of the criterion `found`; `task` is the change that carries it, where the format
      * keeps changes apart (OpenSpec).
      */
    def rewrite(root: Path, reading: Reading, found: Found, text: String, task: Option[String]): Either[String, Unit]

    /** The rules of the project that the format keeps (the constitution of Spec Kit, the steering of Kiro). */
    def rules(root: Path): Vector[(String, String)] = Vector.empty

    /** Where the Passport keeps the runs of a feature. */
    def records(name: String): String = s".aivrelon/specs/${format.id}/$name"

  def adapters: Vector[Adapter] = Vector(SpecsAdapter, OpenSpec, SpecKit, Kiro)
  def adapter(format: Format): Adapter = adapters.find(_.format == format).get

  /** The formats the project uses now, by what is on its disk. */
  def detected(root: Path): Vector[Format] =
    adapters.filter(one => Try(one.present(root)).getOrElse(false)).map(_.format)

  private def choice(root: Path): Path = root.resolve(".aivrelon").resolve("specs").resolve("format")

  /** The format the person chose for the project, if any. */
  def chosen(root: Path): Option[Format] =
    Try(Files.readString(choice(root))).toOption.flatMap(Format.of)

  def choose(root: Path, format: Format): Either[String, Unit] =
    keep(root)
    OwnFiles.write(root, ".aivrelon/specs/format", format.id + "\n").map(_ => ())

  /** The format of the project: the chosen one, else the only one it uses, else `Specs` when it uses none. Left with
    * the formats found when there are several and nobody chose: the person must choose (R-5.3).
    */
  def active(root: Path): Either[Vector[Format], Format] =
    chosen(root) match
      case Some(format) => Right(format)
      case None         =>
        detected(root) match
          case Vector()    => Right(Format.Specs)
          case Vector(one) => Right(one)
          case several     => Left(several)

  /** What the project is offered: the format it uses, or the choice between the ones it uses. None when it is chosen
    * already or the project uses none.
    */
  def offer(root: Path): Option[String] =
    if chosen(root).nonEmpty then None
    else
      detected(root) match
        case Vector()    => None
        case Vector(one) => Some(s"This project keeps its requirements in ${one.title}; aivrelon works there")
        case several     =>
          Some("This project has requirements in " + several.map(_.title).mkString(" and ") + ": choose the one to use")

  /** The features of the project in its format; with several formats and no choice, those of each of them. */
  def read(root: Path): Vector[Feature] =
    val formats = active(root).fold(identity, Vector(_))
    formats.flatMap(format => read(root, format))

  /** `persist`: the features whose record is written even when they have none yet. Without it, a feature of `Specs`
    * that has no record gets none: its identities are in the document, and reading a project leaves no files behind.
    * The record is made when the identities start to matter: a run of the Passport, a change through aivrelon, the
    * requirements a task proposed, or any reading of a format whose identities are only in the record.
    */
  def read(root: Path, format: Format, persist: Reading => Boolean = _ => false): Vector[Feature] =
    val one = adapter(format)
    Try(one.read(root)).fold(
      problem =>
        Problems.note("Requirements in " + format.title, problem)
        Vector.empty
      ,
      _.map(reading => identify(root, one, reading, persist(reading)))
    )

  /** The feature `name` of the project's format. */
  def feature(root: Path, name: String): Option[Feature] = read(root).find(_.name == name)

  /** The name of a task as one folder: a branch `feature/login` is `feature-login`. */
  def folderName(task: String): String =
    task.replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^[.-]+", "").take(100) match
      case ""   => "task"
      case name => name

  /** The layout of a task's requirements in the project's format; Left when the person must choose the format first. */
  def layout(root: Path, task: String): Either[String, Layout] =
    active(root) match
      case Right(format) => Right(adapter(format).layout(root, task))
      case Left(several) =>
        Left(
          "This project has requirements in " + several.map(_.title).mkString(" and ") +
            ": choose one in the Spec Workbench (Tools) first"
        )

  /** The rules the project's format keeps, for the AI. */
  def rules(root: Path): Vector[(String, String)] =
    active(root).toOption.toVector.flatMap(format => Try(adapter(format).rules(root)).getOrElse(Vector.empty))

  /** Changes the text of a criterion through aivrelon: written into the one document, and the record takes it as seen,
    * so it is not shown as an outside edit. Other edits not yet seen stay shown.
    */
  def change(root: Path, name: String, id: String, text: String, task: Option[String] = None)
    : Either[String, Feature] =
    val found = active(root).left.map(several =>
      "Choose the format first: " + several.map(_.title).mkString(", ")
    ).flatMap { format =>
      val one = adapter(format)
      for
        // The record keeps the text before the change, so that only this change is taken as seen.
        feature <- read(root, format, persist = _.name == name).find(_.name == name).toRight("No feature " + name)
        _ <- feature.broken.toLeft(())
        criterion <- feature.criteria.find(_.id == id).toRight(s"No criterion $id in $name")
        reading <- one.read(root).find(_.name == name).toRight("No feature " + name)
        native <- reading.requirements.flatMap(_.criteria).find(c =>
          c.key == criterion.key && c.file == criterion.file && c.line == criterion.line
        ).toRight(s"$id is not where it was: read the feature again")
        _ <- if text.isBlank then Left("A criterion needs a text") else Right(())
        _ <- one.rewrite(root, reading, native, text.trim, task)
        after <- read(root, format).find(_.name == name).toRight("The feature is gone after the change")
      yield format -> after
    }
    found.map((format, _) => acknowledge(root, format, name, Some(Set(id))))

  /** Writes the records of the features `wanted` picks and answers their files from the root: the identities of what a
    * task proposed go into its commit with the requirements.
    */
  def remember(root: Path, format: Format, wanted: Reading => Boolean): Vector[String] =
    val picked = scala.collection.mutable.Set.empty[String]
    read(root, format, persist = reading => wanted(reading) && picked.add(reading.name)).filter(f =>
      picked(f.name)
    ).filter(_.broken.isEmpty).map(feature =>
      relative(root.toRealPath(), identityFile(root.toRealPath(), format, feature.name))
    ).filter(name => Files.isRegularFile(root.resolve(name)))

  // ---- Identity ----------------------------------------------------------------------------------------------------

  /** One criterion of the record: `text` as last read, `seen` as aivrelon last wrote it or the person took it (None:
    * added outside and not taken yet), `gone`: not in the document any more.
    */
  private case class Kept(number: Int, key: String, title: String, text: String, seen: Option[String], gone: Boolean)
  private case class KeptRequirement(number: Int, key: String, title: String, gone: Boolean, criteria: Vector[Kept])

  private def identityFile(root: Path, format: Format, name: String): Path =
    root.resolve(".aivrelon").resolve("specs").resolve(format.id).resolve(name).resolve("identity.json")

  /** The record of a feature is in Git: `.aivrelon` keeps the rest of its files to this computer. */
  private def keep(root: Path): Unit =
    Problems.ignore("the record of requirements still works, it is only not kept in Git") {
      val ignore = root.resolve(".aivrelon").resolve(".gitignore")
      val wanted = Vector("!specs/", "!specs/**")
      if !Files.exists(ignore, LinkOption.NOFOLLOW_LINKS) then
        OwnFiles.write(root, ".aivrelon/.gitignore", ("*" +: wanted).mkString("", "\n", "\n"))
      else if !Files.isSymbolicLink(ignore) then
        val now = Files.readString(ignore)
        val missing = wanted.filterNot(line => now.linesIterator.map(_.trim).contains(line))
        if missing.nonEmpty then
          OwnFiles.write(
            root,
            ".aivrelon/.gitignore",
            now + (if now.isEmpty || now.endsWith("\n") then "" else "\n") + missing.mkString("", "\n", "\n")
          )
    }

  /** None: no record yet. Left: a record that cannot be read, which is kept as it is. */
  private def load(file: Path): Either[Throwable, Option[Vector[KeptRequirement]]] =
    if !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) then Right(None)
    else
      Try {
        JsonParser.parseString(Files.readString(file)).getAsJsonObject.getAsJsonArray("requirements").asScala.toVector
          .map(_.getAsJsonObject).map { r =>
            def word(o: JsonObject, name: String) = Option(o.get(name)).filterNot(_.isJsonNull).fold("")(_.getAsString)
            KeptRequirement(
              r.get("number").getAsInt,
              word(r, "key"),
              word(r, "title"),
              Option(r.get("gone")).exists(_.getAsBoolean),
              r.getAsJsonArray("criteria").asScala.toVector.map(_.getAsJsonObject).map(c =>
                Kept(
                  c.get("number").getAsInt,
                  word(c, "key"),
                  word(c, "title"),
                  word(c, "text"),
                  Option(c.get("seen")).filterNot(_.isJsonNull).map(_.getAsString),
                  Option(c.get("gone")).exists(_.getAsBoolean)
                )
              )
            )
          }
      }.toEither.map(Some(_))

  private def store(root: Path, file: Path, kept: Vector[KeptRequirement]): Unit =
    val all = JsonArray()
    kept.foreach { r =>
      val o = JsonObject()
      o.addProperty("number", Integer.valueOf(r.number))
      o.addProperty("key", r.key)
      o.addProperty("title", r.title)
      if r.gone then o.addProperty("gone", true)
      val list = JsonArray()
      r.criteria.foreach { c =>
        val one = JsonObject()
        one.addProperty("number", Integer.valueOf(c.number))
        one.addProperty("key", c.key)
        one.addProperty("title", c.title)
        one.addProperty("text", c.text)
        c.seen.fold(one.add("seen", JsonNull.INSTANCE))(one.addProperty("seen", _))
        if c.gone then one.addProperty("gone", true)
        list.add(one)
      }
      o.add("criteria", list)
      all.add(o)
    }
    val top = JsonObject()
    top.add("requirements", all)
    keep(root)
    val name = root.toRealPath().relativize(file.toAbsolutePath.normalize).toString.replace('\\', '/')
    OwnFiles.write(root, name, GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(top) + "\n")
      .left.foreach(problem => Problems.note("Record of requirements", IllegalStateException(problem)))

  private def words(text: String): Set[String] =
    text.toLowerCase.split("[^\\p{L}\\p{N}]+").filter(_.nonEmpty).toSet

  /** How alike two texts are, from 0 to 1, by the words they share. */
  private[forge] def likeness(a: String, b: String): Double =
    val (x, y) = (words(a), words(b))
    if x.isEmpty && y.isEmpty then 1.0 else (x & y).size.toDouble / (x | y).size

  private def normal(key: String) = exact(key).toLowerCase

  /** A key as written, but for spaces: OpenSpec tells `Admin` from `admin`, so the same case counts first. */
  private def exact(key: String) = key.trim.replaceAll("\\s+", " ")

  /** Pairs old and new items: by each rule in turn, then by likeness above `least`, then, with `last`, the one left on
    * each side.
    */
  private def pair[A, B](
    olds: Vector[A],
    news: Vector[B],
    rules: Vector[(A, B) => Boolean],
    like: (A, B) => Double,
    least: Double,
    last: Boolean
  ): (Vector[(A, B)], Vector[A], Vector[B]) =
    var (left, right, pairs) = (olds, news, Vector.empty[(A, B)])
    rules.foreach { rule =>
      right.foreach(b =>
        left.find(rule(_, b)).foreach { a =>
          pairs :+= a -> b
          left = left.filterNot(_ == a)
          right = right.filterNot(_ == b)
        }
      )
    }
    val scored = (for a <- left; b <- right yield (a, b, like(a, b))).filter(_._3 >= least).sortBy(-_._3)
    scored.foreach((a, b, _) =>
      if left.contains(a) && right.contains(b) then
        pairs :+= a -> b
        left = left.filterNot(_ == a)
        right = right.filterNot(_ == b)
    )
    if last && left.size == 1 && right.size == 1 then
      pairs :+= left.head -> right.head
      left = Vector.empty
      right = Vector.empty
    (pairs, left, right)

  /** The identities of a reading: matched with the record, new ones numbered after the highest ever given, and the
    * record written again when something in it changed.
    */
  private def identify(root: Path, adapter: Adapter, reading: Reading, persist: Boolean): Feature = synchronized {
    val file = identityFile(root, adapter.format, reading.name)
    val loaded = load(file)
    val broken = loaded.left.toOption.map { problem =>
      Problems.noteOnce("The record of requirements " + file, problem)
      s"${relative(root, file)} cannot be read (${Problems.text(problem)}): mend it, a merge conflict perhaps; " +
        "until then nothing is written to it and the numbers shown may not be its own"
    }
    val before = loaded.toOption.flatten
    val first = before.isEmpty
    val old = before.getOrElse(Vector.empty)
    val stable = adapter.stableKeys
    val literal = adapter.literal
    def number(key: String, prefix: String) =
      Try(key.stripPrefix(prefix).takeWhile(c => c.isDigit || c == '.').split('.').last.toInt).getOrElse(0)
    // Requirements first.
    def all(r: FoundRequirement) = r.title + "\n" + r.criteria.map(_.checked).mkString("\n")
    def keptAll(r: KeptRequirement) = r.title + "\n" + r.criteria.filterNot(_.gone).map(_.text).mkString("\n")
    // A rename counts only while the record still has the old name and not yet the new one: once taken, a new
    // requirement under the old name is a new requirement.
    val renamedTo = reading.renamed.map((from, to) => exact(from) -> exact(to)).filterNot((_, to) =>
      old.exists(r => !r.gone && exact(r.key) == to)
    )
    val (reqPairs, reqGone, _) =
      if literal then
        val byNumber = old.map(r => r.number -> r).toMap
        val matched = reading.requirements.flatMap(r => byNumber.get(number(r.key, "R-")).map(_ -> r))
        (
          matched,
          old.filterNot(o => matched.exists(_._1 == o)),
          reading.requirements.filterNot(r =>
            matched.exists(_._2 == r)
          )
        )
      else
        val (named, left, fresh) = pair[KeptRequirement, FoundRequirement](
          old,
          reading.requirements,
          Vector[(KeptRequirement, FoundRequirement) => Boolean](
            (a, b) => renamedTo.get(exact(a.key)).contains(exact(b.key)),
            (a, b) => stable && exact(a.key) == exact(b.key) && !renamedTo.contains(exact(a.key)),
            (a, b) => stable && normal(a.key) == normal(b.key) && !renamedTo.contains(exact(a.key)),
            (a, b) => keptAll(a) == all(b)
          ),
          (a, b) => likeness(keptAll(a), all(b)),
          0.3,
          last = false
        )
        // Where keys are positions, they count only after the texts and the likeness found nothing better: a
        // requirement put before another must not take its identity.
        if stable then (named, left, fresh)
        else
          val (byPlace, gone, rest) = pair[KeptRequirement, FoundRequirement](
            left.filterNot(_.gone),
            fresh,
            Vector((a, b) => normal(a.key) == normal(b.key)),
            (_, _) => 0,
            2,
            last = false
          )
          (named ++ byPlace, gone ++ left.filter(_.gone), rest)
    var highest = old.map(_.number).maxOption.getOrElse(0)
    val numbered: Vector[(Int, Option[KeptRequirement], FoundRequirement)] = reading.requirements.map { r =>
      reqPairs.find(_._2 == r) match
        case Some((kept, _)) => (kept.number, Some(kept), r)
        case None            =>
          val n =
            if literal then number(r.key, "R-")
            else
              highest += 1
              highest
          (n, None, r)
    }
    var edits = Vector.empty[Edit]
    var record = Vector.empty[KeptRequirement]
    val requirements = numbered.map { (n, kept, r) =>
      val keptCriteria = kept.fold(Vector.empty[Kept])(_.criteria)
      val (pairs, gone, _) =
        if literal then
          val byNumber = keptCriteria.map(c => c.number -> c).toMap
          val matched = r.criteria.flatMap(c => byNumber.get(number(c.key, s"AC-$n.")).map(_ -> c))
          (
            matched,
            keptCriteria.filterNot(k => matched.exists(_._1 == k)),
            r.criteria.filterNot(c =>
              matched.exists(_._2 == c)
            )
          )
        else criteriaPairs(keptCriteria, r.criteria, stable)
      var top = keptCriteria.map(_.number).maxOption.getOrElse(0)
      val criteria = r.criteria.map { c =>
        val (number2, seen) = pairs.find(_._2 == c) match
          case Some((k, _)) => (k.number, k.seen)
          case None         =>
            val m =
              if literal then number(c.key, s"AC-$n.")
              else
                top += 1
                top
            (m, if first then Some(c.checked) else None)
        Criterion(n, number2, c.key, c.title, c.text, c.file, c.line, c.origin, c.context) -> seen
      }
      criteria.foreach { (c, seen) =>
        seen match
          case None                          => edits :+= Edit("added", c.id, c.title, "", c.checked)
          case Some(was) if was != c.checked => edits :+= Edit("changed", c.id, c.title, was, c.checked)
          case _                             => ()
      }
      // Gone now, or earlier and still not found again.
      val stillGone = gone.map(_.copy(gone = true))
      stillGone.filter(_.seen.nonEmpty).foreach(k =>
        edits :+= Edit("removed", s"AC-$n.${k.number}", k.title, k.seen.get, "")
      )
      record :+= KeptRequirement(
        n,
        r.key,
        r.title,
        gone = false,
        (criteria.map((c, seen) => Kept(c.number, c.key, c.title, c.checked, seen, gone = false)) ++
          stillGone).sortBy(_.number)
      )
      Requirement(n, r.key, r.title, r.file, r.line, criteria.map(_._1))
    }
    reqGone.foreach { r =>
      r.criteria.filter(k => k.seen.nonEmpty).foreach(k =>
        edits :+= Edit("removed", s"AC-${r.number}.${k.number}", k.title, k.seen.get, "")
      )
      record :+= r.copy(gone = true, criteria = r.criteria.map(_.copy(gone = true)))
    }
    val sorted = record.sortBy(_.number)
    if broken.isEmpty && before.forall(_ != sorted) && (before.nonEmpty || !literal || persist) then
      store(root, file, sorted)
    Feature(
      adapter.format,
      reading.name,
      reading.document,
      requirements,
      reading.losses ++ requirements.filter(_.criteria.isEmpty).map(r =>
        Loss(r.file, r.line, s"${r.title}: no criterion under it, so nothing of it is checked")
      ),
      reading.problems,
      edits.distinct.sortBy(e => (order(e.id), e.kind)),
      adapter.records(reading.name),
      broken
    )
  }

  /** Pairs the criteria of a requirement with those of the record: the same text (also of one gone earlier, which then
    * comes back with its number), the same name where names are kept, likeness, the one left on each side, and last the
    * same position where keys are positions. Returns the pairs, the kept ones not found and the new ones.
    */
  private def criteriaPairs(kept: Vector[Kept], found: Vector[Found], stable: Boolean)
    : (Vector[(Kept, Found)], Vector[Kept], Vector[Found]) =
    val live = kept.filterNot(_.gone)
    // The criteria still there come first: one gone earlier may only take what none of them took.
    val (pairs, gone, fresh) = pair[Kept, Found](
      live,
      found,
      // Where names are kept, the same name counts before the same text: two scenarios may have the same steps.
      (if stable then
         Vector[(Kept, Found) => Boolean](
           (a, b) => exact(a.key) == exact(b.key) && a.text == b.checked,
           (a, b) => exact(a.key) == exact(b.key),
           (a, b) => normal(a.key) == normal(b.key) && a.text == b.checked,
           (a, b) => normal(a.key) == normal(b.key)
         )
       else Vector.empty) :+ ((a: Kept, b: Found) => a.text == b.checked),
      (a, b) => likeness(a.title + " " + a.text, b.title + " " + b.checked),
      0.5,
      last = false
    )
    val (back, _, rest) =
      pair[Kept, Found](kept.filter(_.gone), fresh, Vector((a, b) => a.text == b.checked), (_, _) => 0, 2, last = false)
    val (byPlace, gone2, fresh2) = pair[Kept, Found](
      gone,
      rest,
      Option.when(!stable)((a: Kept, b: Found) => normal(a.key) == normal(b.key)).toVector,
      (_, _) => 0,
      2,
      last = true
    )
    val earlier = kept.filter(_.gone).filterNot(k => back.exists(_._1 == k))
    (pairs ++ back ++ byPlace, gone2 ++ earlier, fresh2)

  /** `AC-2.10` after `AC-2.9`. */
  private def order(id: String): (Int, Int) =
    id.stripPrefix("AC-").split('.').map(n => Try(n.toInt).getOrElse(0)) match
      case Array(a, b) => (a, b)
      case _           => (0, 0)

  /** Takes the document as it is now as seen: the edits of the given criteria (or all of them) are not shown again.
    * Their checks stay out of date until they run again.
    */
  def acknowledge(root: Path, format: Format, name: String, ids: Option[Set[String]] = None): Feature = synchronized {
    val file = identityFile(root, format, name)
    val wanted = (id: String) => ids.forall(_(id))
    load(file).toOption.flatten.foreach { kept =>
      val now = kept.map(r =>
        r.copy(criteria =
          r.criteria.map(c =>
            if !wanted(s"AC-${r.number}.${c.number}") then c
            else if c.gone then c.copy(seen = None)
            else c.copy(seen = Some(c.text))
          )
        )
      )
      if now != kept then store(root, file, now)
    }
    read(root, format).find(_.name == name).getOrElse(
      Feature(format, name, "", Vector.empty, Vector.empty, Vector.empty, Vector.empty, adapter(format).records(name))
    )
  }

  // ---- Helpers for the adapters --------------------------------------------------------------------------------------

  /** The folders right under `folder`, by name. */
  private[forge] def folders(folder: Path): Vector[Path] =
    if !Files.isDirectory(folder) then Vector.empty
    else
      scala.util.Using.resource(Files.list(folder))(_.iterator.asScala.toVector).filter(Files.isDirectory(_))
        .sortBy(_.getFileName.toString)

  /** The text of a file of requirements. None: there is no such file. Left: it is there but cannot be read (not UTF-8,
    * no permission), which is not the same as missing when something is to be written over it.
    */
  private[forge] def contents(file: Path): Either[Throwable, Option[String]] =
    if !Files.isRegularFile(file) then Right(None) else Try(Files.readString(file, UTF_8)).toEither.map(Some(_))

  /** The text of a file of requirements, for reading only: one that cannot be read is written down and skipped. */
  private[forge] def text(file: Path): Option[String] =
    contents(file).fold(
      problem =>
        Problems.noteOnce("Requirements in " + file, problem)
        None
      ,
      identity
    )

  private[forge] def relative(root: Path, file: Path): String = root.relativize(file).toString.replace('\\', '/')

  /** Writes a file of the project by its name, the way aivrelon writes its own files. */
  private[forge] def write(root: Path, name: String, text: String): Either[String, Unit] =
    OwnFiles.write(root, name, text).map(_ => ())

  /** A warning about the document at `line`, as the editor shows it. */
  private[forge] def warning(file: String, line: Int, message: String): Diagnostic =
    Diagnostic(line, 1, message, "Fix the requirements", None, "spec", warning = true, file = Some(file))

  /** The built-in format: `specs/<feature>/requirements.md` with `R-N` and `AC-N.M`. */
  object SpecsAdapter extends Adapter:
    val format: Format = Format.Specs
    def present(root: Path): Boolean = Specs.read(root).nonEmpty
    val stableKeys = true
    override val literal = true
    override def records(name: String): String = s"specs/$name"

    def read(root: Path): Vector[Reading] =
      Specs.read(root).map { feature =>
        val document = s"specs/${feature.name}/requirements.md"
        Reading(
          feature.name,
          document,
          feature.requirements.map(r =>
            FoundRequirement(
              r.id,
              r.title,
              document,
              r.line,
              r.criteria.filter(_.requirement == r.number).map(c => Found(c.id, c.text, c.text, document, c.line))
            )
          ),
          problems = feature.problems
        )
      }

    def layout(root: Path, task: String): Layout =
      val folder = s"specs/${folderName(task)}"
      val file = s"$folder/requirements.md"
      Layout(
        format,
        folder,
        Vector(file, s"$folder/tasks.md"),
        file,
        s"""$file is the one requirements document of the task: each requirement is a heading "## R-1 Title" with its
           |acceptance criteria under it as "- AC-1.1 what is checked", numbered from 1 without gaps. $folder/tasks.md
           |lists the steps, a short list.""".stripMargin,
        (_, texts) => texts(file).flatMap(problem(file, _))
      )

    /** What is wrong with a requirements document, in the words the AI gets back; None when `Specs` reads it whole: at
      * least one requirement, each with a criterion, numbered without gaps.
      */
    def problem(file: String, text: String): Option[String] =
      val (found, problems) = Specs.parse(file, text)
      val bare = found.filter(_.criteria.isEmpty).map(_.id)
      if found.isEmpty then
        Some(
          s"$file has no requirement: write each as a heading \"## R-1 Title\" with criteria \"- AC-1.1 ...\" under it"
        )
      else if problems.nonEmpty then
        Some(s"$file has wrong numbers: " +
          problems.take(5).map(one => s"line ${one.line}: ${one.message}").mkString("; "))
      else if bare.nonEmpty then
        Some(s"$file: every requirement needs at least one criterion \"- AC-N.1 ...\"; none under " +
          bare.mkString(", "))
      else None

    def rewrite(root: Path, reading: Reading, found: Found, text: String, task: Option[String]): Either[String, Unit] =
      replaceLine(
        root,
        found.file,
        found.line,
        line =>
          val at = line.indexOf(found.key)
          if at < 0 then None
          else
            val rest = line.substring(at + found.key.length)
            val mark = rest.takeWhile(c => c == '.' || c == ':').length
            Some(line.substring(0, at + found.key.length) + rest.take(mark) + " " + oneLine(text))
      )

  /** Puts one line of a file in place of another, when `edit` can make it. */
  /** Puts one line in place of the `span` lines of a criterion from `line`, when `edit` can make it of the first. */
  private[forge] def replaceLine(root: Path, file: String, line: Int, edit: String => Option[String], span: Int = 1)
    : Either[String, Unit] =
    for
      now <- text(root.resolve(file)).toRight("Cannot read " + file)
      lines = now.split("\n", -1).toVector
      _ <- if line < 1 || line + span - 1 > lines.size then Left(s"$file has no line $line") else Right(())
      changed <- edit(lines(line - 1)).toRight(s"$file:$line is not the criterion any more: read it again")
      _ <- write(root, file, (lines.take(line - 1) ++ Vector(changed) ++ lines.drop(line - 1 + span)).mkString("\n"))
    yield ()

  /** An indented line right under the last criterion goes on with it: its words are part of what is checked. */
  private[forge] def goesOn(requirements: Vector[FoundRequirement], row: String, line: Int)
    : Option[Vector[FoundRequirement]] =
    for
      last <- requirements.lastOption
      criterion <- last.criteria.lastOption
      if row.nonEmpty && row.head.isWhitespace && !row.isBlank && criterion.line + criterion.span == line
    yield
      val words = criterion.text + " " + row.trim
      requirements.init :+ last.copy(criteria =
        last.criteria.init :+ criterion.copy(title = words, text = words, span = criterion.span + 1)
      )

  private[forge] def oneLine(text: String): String = text.trim.replaceAll("\\s*\n\\s*", " ")
