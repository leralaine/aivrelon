package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonNull, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path, StandardCopyOption}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Changes of several files that are proposed first and then made as one, or not at all. They wait in
  * `.aivrelon/proposals` of the project; what was made is kept in `.aivrelon/journal`, so that it can be taken back. A
  * file that is not as it was when the change was written is never overwritten.
  */
object ChangeSets:
  /** `before` is the checksum of the file the change was written for, None for a new file; `after` is None to delete.
    */
  case class Change(file: String, before: Option[String], after: Option[String])
  case class Proposal(id: String, title: String, changes: Vector[Change])

  private val most = 8 * 1024 * 1024

  def hash(text: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(text).map(byte => f"${byte & 0xff}%02x").mkString

  /** Saves a proposal. `wanted` has each file with its new text, None to delete it. */
  def propose(root: Path, title: String, wanted: Vector[(String, Option[String])]): Either[String, Proposal] = attempt {
    keep(root, title, prepared(root, wanted), None)
  }

  /** The changes of `wanted` against the files as they are now, checked as `propose` checks them. */
  private[forge] def prepared(root: Path, wanted: Vector[(String, Option[String])]): Vector[Change] =
    require(wanted.nonEmpty, "No changes")
    require(wanted.map(_._1).distinct.size == wanted.size, "A file is named twice")
    apart(root, wanted.map(_._1))
    val changes = wanted.map { (file, after) =>
      val path = inside(root, file)
      val now = read(path)
      require(now.nonEmpty || after.nonEmpty, "There is no file to delete: " + file)
      // A file that ends its lines the Windows way keeps doing so.
      val windows = now.exists(bytes => String(bytes, UTF_8).contains("\r\n"))
      Change(
        file,
        now.map(hash),
        after.map(text => if windows && !text.contains("\r\n") then text.replace("\n", "\r\n") else text)
      )
    }
    // Measured as it will lie on the disk, or it could not be read back to be undone.
    require(
      changes.flatMap(_.after).map(_.getBytes(UTF_8).length.toLong).sum <= most,
      "The changes are larger than 8 MiB"
    )
    changes

  /** Saves a proposal, a new one when `id` is None. `grouped` is what `ChangeGroups` keeps of it beside the changes. */
  private[forge] def keep(
    root: Path,
    title: String,
    changes: Vector[Change],
    grouped: Option[JsonObject],
    id: Option[String] = None
  ): Proposal =
    val named = id.getOrElse(
      java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + java.util.UUID.randomUUID.toString.take(4)
    )
    val proposal = Proposal(named, title.trim.take(200), changes)
    val content = json(proposal)
    grouped.foreach(content.add("grouped", _))
    save(folder(root, "proposals").resolve(named + ".json"), content)
    if id.isEmpty then FlightRecorder.record(root, "proposed", told(proposal))
    proposal

  /** The stored JSON of a waiting proposal, only one that aivrelon wrote on this computer. */
  private[forge] def raw(root: Path, id: String): Option[JsonObject] =
    Option.when(proposals(root).exists(_.id == id))(
      Try(JsonParser.parseString(Files.readString(folder(root, "proposals").resolve(id + ".json"))).getAsJsonObject)
        .toOption
    ).flatten

  /** Removes a waiting proposal without a word in the journal: its groups were all decided. */
  private[forge] def drop(root: Path, id: String): Unit =
    Files.deleteIfExists(folder(root, "proposals").resolve(id + ".json"))
    ()

  /** Makes exactly these changes, each only while its file is as `before` says, as one entry of the journal. */
  private[forge] def make(root: Path, title: String, changes: Vector[Change], unsaved: Set[String])
    : Either[String, Proposal] =
    attempt(keep(root, title, changes, None)).flatMap(proposal =>
      apply(root, proposal.id, unsaved).map(_ => proposal).left.map { problem =>
        drop(root, proposal.id)
        problem
      }
    )

  /** The files of a made change: the text before and after it, None where there was no file. */
  private[forge] def journal(root: Path, id: String): Option[Vector[(String, Option[String], Option[String])]] =
    made(root).find(_.id == id).flatMap(_ =>
      Try(JsonParser.parseString(Files.readString(root.resolve(".aivrelon").resolve("journal").resolve(id +
        ".json"))).getAsJsonObject.getAsJsonArray("changes").asScala.toVector.map(_.getAsJsonObject).map(one =>
        (one.get("file").getAsString, text(one, "old"), text(one, "after"))
      )).toOption
    )

  def proposals(root: Path): Vector[Proposal] = stored(root, "proposals").filterNot(done(root, _))

  /** What was made and can be taken back, the one applied last at the end. */
  def made(root: Path): Vector[Proposal] = stored(root, "journal").sortBy(one => applied(root, one.id))

  /** The place of an entry of the journal in the order of applying. */
  private def applied(root: Path, id: String): Long =
    Try(JsonParser.parseString(Files.readString(root.resolve(".aivrelon").resolve("journal").resolve(id +
      ".json"))).getAsJsonObject.get("applied").getAsLong).getOrElse(0L)

  def find(root: Path, id: String): Either[String, Proposal] =
    proposals(root).find(_.id == id).toRight("No proposal " + id)

  def reject(root: Path, id: String): Either[String, Unit] = find(root, id).map { proposal =>
    Files.delete(folder(root, "proposals").resolve(id + ".json"))
    FlightRecorder.record(root, "rejected", told(proposal))
  }

  private def told(proposal: Proposal) = proposal.changes.map(_.file).mkString(", ")

  /** The lines that go and the lines that come, for each file. */
  def diff(root: Path, proposal: Proposal): String =
    differences(proposal, change => Try(read(inside(root, change.file))).toOption.flatten)

  /** What a change that was made did, from the old texts the journal kept, whatever the files hold now. */
  def madeDiff(root: Path, id: String, shown: String => Boolean): Option[String] =
    made(root).find(_.id == id).map { change =>
      val stored = JsonParser.parseString(Files.readString(root.resolve(".aivrelon").resolve("journal").resolve(id +
        ".json"))).getAsJsonObject
      val old = stored.getAsJsonArray("changes").asScala.map(_.getAsJsonObject).map(one =>
        one.get("file").getAsString -> text(one, "old")
      ).toMap
      differences(
        change.copy(changes = change.changes.filter(one => shown(one.file))),
        one => old.get(one.file).flatten.map(_.getBytes(UTF_8))
      )
    }

  private def differences(proposal: Proposal, before: Change => Option[Array[Byte]]): String =
    proposal.changes.map { change =>
      val old = before(change).fold(Vector.empty[String])(lines)
      val fresh = change.after.fold(Vector.empty[String])(text => lines(text.getBytes(UTF_8)))
      val head = old.zip(fresh).takeWhile(_ == _).size
      val tail = old.drop(head).reverse.zip(fresh.drop(head).reverse).takeWhile(_ == _).size
      // An ending that differs from the usual one of the old file is written out, or the change could not be seen.
      val usual = old.headOption.orElse(fresh.headOption).fold("")(ending)
      def told(line: String) =
        val end = ending(line)
        line.stripSuffix(end) +
          (if end == usual then ""
           else if end == "\r\n" then " [CRLF]" else if end == "\n" then " [LF]" else " [no newline at end]")
      val kind = if change.before.isEmpty then " (new)" else if change.after.isEmpty then " (deleted)" else ""
      val start = (head - 3).max(0)
      (Vector(s"--- ${change.file}$kind", s"@@ line ${start + 1} @@") ++ old.slice(start, head).map(" " + told(_)) ++
        old.slice(head, old.size - tail).map("-" + told(_)) ++
        fresh.slice(head, fresh.size - tail).map("+" + told(_)) ++
        old.slice(old.size - tail, old.size - tail + 3).map(" " + told(_))).mkString("\n")
    }.mkString("\n\n")

  /** Makes every change of the proposal, or none. `unsaved` are files with edits that are not on the disk yet.
    * `reviewed` is what a person read before saying yes: nothing else is made under that yes.
    */
  def apply(
    root: Path,
    id: String,
    unsaved: Set[String] = Set.empty,
    reviewed: Option[Proposal] = None
  ): Either[String, Unit] = find(root, id).flatMap { proposal =>
    attempt {
      require(reviewed.forall(_ == proposal), "The proposal was changed after it was shown. Read it again")
      val busy = proposal.changes.map(_.file).filter(unsaved)
      require(busy.isEmpty, "Save or close first, there are unsaved edits in: " + busy.mkString(", "))
      apart(root, proposal.changes.map(_.file))
      val before = proposal.changes.map { change =>
        val path = inside(root, change.file)
        val now = read(path)
        require(now.map(hash) == change.before, "Changed since the proposal was written: " + change.file)
        (path, now, rights(path))
      }
      // The old texts are written down before anything is touched.
      val entry = folder(root, "journal").resolve(id + ".json")
      val old = json(proposal)
      old.addProperty(
        "applied",
        java.lang.Long.valueOf(made(root).lastOption.fold(1L)(last => applied(root, last.id) + 1))
      )
      old.getAsJsonArray("changes").asScala.zip(before).foreach { case (one, (_, now, mode)) =>
        now.foreach(bytes => one.getAsJsonObject.addProperty("old", String(bytes, UTF_8)))
        mode.foreach(one.getAsJsonObject.addProperty("mode", _))
      }
      require(
        before.flatMap(_._2).forall(bytes => String(bytes, UTF_8).getBytes(UTF_8).sameElements(bytes)),
        "Only text in UTF-8 can be changed"
      )
      // The folders that are not there yet are written down too: taking the change back removes them.
      val folders = proposal.changes.zip(before).filter(_._1.after.nonEmpty)
        .flatMap((_, now) =>
          Iterator.iterate(now._1.getParent)(_.getParent).takeWhile(!Files.exists(_, LinkOption.NOFOLLOW_LINKS))
        ).distinct
      val created = JsonArray()
      folders.foreach(one => created.add(root.toRealPath().relativize(one).toString.replace('\\', '/')))
      old.add("folders", created)
      save(entry, old)
      var done = Vector.empty[(Path, Option[Array[Byte]], Option[String])]
      var whole = false
      try
        proposal.changes.zip(before).foreach { case (change, (path, now, mode)) =>
          require(read(path).map(hash) == change.before, "Changed while the others were written: " + change.file)
          done :+= ((path, now, mode))
          put(path, change.after.map(_.getBytes(UTF_8)), mode)
        }
        whole = true
      // Whatever stopped the writing, also running out of memory, the files go back.
      finally
        if !whole then
          val stuck = done.reverse.flatMap((path, now, mode) =>
            Try(put(path, now, mode)).failed.toOption.map(error => path -> error)
          )
          stuck.foreach((path, error) => Problems.note("A file could not be put back: " + path, error))
          prune(folders)
          // When a file stayed changed, the journal entry stays too: Take back can still bring the old text.
          if stuck.isEmpty then Files.deleteIfExists(entry)
          ()
      // The changes are made: a proposal that cannot be removed must not turn that into a failure.
      Problems.ignore("The changes are made; a proposal that stays is listed again and can be removed by hand")(
        Files.delete(folder(root, "proposals").resolve(id + ".json"))
      )
      FlightRecorder.record(root, "applied", told(proposal), Some(id))
    }
  }

  /** Removes those of the folders that are empty, the deepest first. */
  private def prune(folders: Vector[Path]): Unit =
    folders.sortBy(-_.getNameCount).foreach(one => Try(Files.delete(one)))

  /** A file cannot become a folder in the same change: taking it back would not be possible. */
  private def apart(root: Path, files: Vector[String]): Unit =
    val paths = files.map(inside(root, _))
    require(
      !paths.exists(one => paths.exists(other => one != other && other.startsWith(one))),
      "A file is named both as a file and as a folder"
    )

  /** Whether the proposal was already made and only its file could not be removed. */
  private def done(root: Path, proposal: Proposal): Boolean =
    Files.exists(root.resolve(".aivrelon").resolve("journal").resolve(proposal.id + ".json")) &&
      Try(proposal.changes.forall(change =>
        read(inside(root, change.file)).map(hash) == change.after.map(text => hash(text.getBytes(UTF_8)))
      )).getOrElse(false)

  /** Takes a made change back, only if every file is still as the change left it. */
  def undo(root: Path, id: String): Either[String, Unit] = attempt {
    val entry = folder(root, "journal").resolve(id + ".json")
    require(made(root).exists(_.id == id), "Nothing to take back for " + id)
    val stored = JsonParser.parseString(Files.readString(entry)).getAsJsonObject
    val files = stored.getAsJsonArray("changes").asScala.toVector.map(_.getAsJsonObject).map { one =>
      val path = inside(root, one.get("file").getAsString)
      val after = text(one, "after").map(value => hash(value.getBytes(UTF_8)))
      require(read(path).map(hash) == after, "Changed since, so it stays: " + one.get("file").getAsString)
      (path, text(one, "old").map(_.getBytes(UTF_8)), text(one, "mode"), after)
    }
    // All back or none: a half undone change could not be undone again.
    var done = Vector.empty[(Path, Option[Array[Byte]], Option[String])]
    var whole = false
    try
      files.foreach { (path, old, mode, after) =>
        val now = read(path)
        // Somebody may have written while the other files were restored: their text is not overwritten.
        require(now.map(hash) == after, "Changed while the others were restored: " + path.getFileName)
        done :+= ((path, now, rights(path)))
        put(path, old, mode)
      }
      // An entry that stays means the change stays: the files go back to what it says.
      Files.delete(entry)
      FlightRecorder.record(
        root,
        "taken back",
        stored.getAsJsonArray("changes").asScala.map(_.getAsJsonObject.get("file").getAsString).mkString(", ")
      )
      // Only folders above the files of this change are removed, whatever else the entry names.
      val named = Option(stored.getAsJsonArray("folders")).fold(Set.empty[String])(_.asScala.map(_.getAsString).toSet)
      prune(files.flatMap((path, _, _, _) =>
        Iterator.iterate(path.getParent)(_.getParent).takeWhile(_ != root.toRealPath())
      )
        .distinct.filter(one => named(root.toRealPath().relativize(one).toString.replace('\\', '/'))))
      whole = true
    finally
      if !whole then done.reverse.foreach((path, now, mode) => Try(put(path, now, mode)))
  }

  private[forge] def attempt[A](work: => A): Either[String, A] =
    Try(work).toEither.left.map(problem => Problems.text(problem).stripPrefix("requirement failed: "))
  private def lines(bytes: Array[Byte]) = String(bytes, UTF_8).linesWithSeparators.toVector

  private def ending(line: String) = if line.endsWith("\r\n") then "\r\n" else if line.endsWith("\n") then "\n" else ""

  /** A file of the project by its name in it. Nothing outside, nothing hidden and no link. */
  private[forge] def inside(root: Path, name: String): Path =
    val parts = name.split("/", -1).toVector
    require(
      name.nonEmpty && !name.contains('\\') && !name.contains(':') &&
        parts.forall(part => part.nonEmpty && !part.startsWith(".")),
      "Not a file of the project: " + name
    )
    val path = parts.foldLeft(root.toRealPath())(_.resolve(_))
    val existing = Iterator.iterate(path)(_.getParent).find(Files.exists(_, LinkOption.NOFOLLOW_LINKS)).get
    require(
      existing.toRealPath() == existing && existing.startsWith(root.toRealPath()) && !Files.isDirectory(path),
      "Not a file of the project: " + name
    )
    path

  private[forge] def read(path: Path): Option[Array[Byte]] =
    Option.when(Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
      require(Files.size(path) <= most, "The file is larger than 8 MiB: " + path.getFileName)
      Files.readAllBytes(path)
    }

  private def rights(path: Path): Option[String] =
    Option.when(!PlatformTools.windows && Files.exists(path, LinkOption.NOFOLLOW_LINKS))(
      java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(
        path,
        LinkOption.NOFOLLOW_LINKS
      ))
    )

  /** `mode` are the rights a file gets when it has to be made again. */
  private def put(path: Path, bytes: Option[Array[Byte]], mode: Option[String]): Unit = bytes match
    case None          => Files.deleteIfExists(path)
    case Some(content) =>
      Files.createDirectories(path.getParent)
      val temp = Files.createTempFile(path.getParent, ".aivrelon-", ".tmp")
      try
        if Files.exists(path) && !PlatformTools.windows then
          Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(path))
        else if !PlatformTools.windows then
          Files.setPosixFilePermissions(
            temp,
            java.nio.file.attribute.PosixFilePermissions.fromString(mode.getOrElse("rw-r--r--"))
          )
        Files.write(temp, content)
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      finally Files.deleteIfExists(temp)

  private def folder(root: Path, name: String): Path =
    val own = root.toRealPath().resolve(".aivrelon")
    val wanted = own.resolve(name)
    Vector(own, wanted).foreach(path =>
      require(!Files.isSymbolicLink(path), "A link stands where aivrelon keeps its files: " + path)
    )
    Files.createDirectories(wanted)
    val ignore = own.resolve(".gitignore")
    if !Files.exists(ignore, LinkOption.NOFOLLOW_LINKS) then Files.writeString(ignore, OwnFiles.ignored)
    wanted

  /** The marks of what aivrelon wrote on this computer. A folder can bring proposals and a journal of its own along,
    * made by whoever made the folder; those are not listed, or their texts could be taken for an agent's or your own.
    */
  private[forge] var ledger: Path = Path.of(System.getProperty("user.home"), ".aivrelon", "changes-made")
  private def mark(bytes: Array[Byte]) = hash(bytes)
  private def vouch(content: String): Unit =
    Files.createDirectories(ledger.getParent)
    Files.writeString(
      ledger,
      mark(content.getBytes(UTF_8)) + "\n",
      UTF_8,
      java.nio.file.StandardOpenOption.CREATE,
      java.nio.file.StandardOpenOption.APPEND
    )
  private def vouched: Set[String] = Try(Files.readString(ledger).linesIterator.toSet).getOrElse(Set.empty)

  private def stored(root: Path, name: String): Vector[Proposal] =
    val wanted = root.resolve(".aivrelon").resolve(name)
    if !Files.isDirectory(wanted) then Vector.empty
    else
      val own = vouched
      Using.resource(Files.list(wanted))(_.iterator.asScala.toVector).filter(_.toString.endsWith(".json")).filter(
        file => Try(own(mark(Files.readAllBytes(file)))).getOrElse(false)
      )
        .sortBy(_.getFileName.toString).flatMap { file =>
          Try {
            val one = JsonParser.parseString(Files.readString(file)).getAsJsonObject
            Proposal(
              file.getFileName.toString.stripSuffix(".json"),
              one.get("title").getAsString,
              one.getAsJsonArray("changes").asScala.toVector.map(_.getAsJsonObject).map(change =>
                Change(change.get("file").getAsString, text(change, "before"), text(change, "after"))
              )
            )
          }.toOption
        }

  private def text(of: JsonObject, name: String): Option[String] =
    Option(of.get(name)).filterNot(_.isJsonNull).map(_.getAsString)

  private def json(proposal: Proposal): JsonObject =
    val all = JsonObject()
    all.addProperty("title", proposal.title)
    val list = JsonArray()
    proposal.changes.foreach { change =>
      val one = JsonObject()
      one.addProperty("file", change.file)
      Vector("before" -> change.before, "after" -> change.after).foreach((name, value) =>
        value.fold(one.add(name, JsonNull.INSTANCE))(one.addProperty(name, _))
      )
      list.add(one)
    }
    all.add("changes", list)
    all

  private def save(file: Path, content: JsonObject): Unit =
    require(!Files.isSymbolicLink(file), "A link stands where aivrelon keeps its files: " + file)
    // Written beside and moved over, so that nothing is ever written through a link.
    val temp = Files.createTempFile(file.getParent, ".aivrelon-", ".tmp")
    try
      val written = GsonBuilder().serializeNulls().disableHtmlEscaping().create().toJson(content)
      Files.writeString(temp, written)
      vouch(written)
      Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    finally Files.deleteIfExists(temp)
    ()
