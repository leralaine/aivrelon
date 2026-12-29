package forge

import com.google.gson.{JsonObject, JsonParser}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.channels.{FileChannel, OverlappingFileLockException}
import java.nio.file.{Files, Path, StandardCopyOption, StandardOpenOption}
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** A file of a release that can be fetched. */
final case class ReleaseFile(name: String, address: String, size: Long, sha256: Option[String])
final case class Update(release: Release, file: ReleaseFile)

/** The releases of aivrelon on GitHub. A saved login is used when there is one, an empty token means none. The token
  * goes to the service itself only, never to the server that holds the file.
  */
final class UpdateSource(token: String, api: String = UpdateSource.api):
  private val client =
    HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(15)).build()
  private def request(address: String, accept: String) =
    require(address.startsWith(api + "/"), "This file does not belong to the releases of aivrelon")
    val built = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofMinutes(10)).header(
      "Accept",
      accept
    ).header("User-Agent", "aivrelon")
    if token.nonEmpty then built.header("Authorization", "Bearer " + token)
    built.build()

  private def explain(status: Int): Nothing = throw IllegalStateException(status match
    case 401   => "GitHub did not accept the saved login. Sign in again."
    case 403   => "GitHub refused for now. Try again later."
    case 404   => "The releases of aivrelon cannot be read. Sign in to GitHub in Source control."
    case other => "GitHub answered " + other)

  def releases(): String =
    val answer = client.send(
      request(api + "/releases?per_page=100", "application/vnd.github+json"),
      HttpResponse.BodyHandlers.ofString()
    )
    if answer.statusCode != 200 then explain(answer.statusCode)
    answer.body

  /** Fetches into `folder` without touching a file that is there. The speed of one connection to the file server may be
    * a hundred times less than of the next one, so a slow or broken connection is dropped for another, which goes on
    * from where this one stopped. What has arrived is kept for the next time too; a changed file is not.
    *
    * A connection that brings less than `slow` bytes a second over `patience` is slow. The last one of `attempts` is
    * kept however slow it is, as long as something comes.
    */
  def download(
    file: ReleaseFile,
    folder: Path,
    progress: Double => Unit,
    patience: Duration = Duration.ofSeconds(20),
    slow: Long = 100_000,
    attempts: Int = 15
  ): Path =
    require(file.sha256.nonEmpty, "GitHub gave no checksum for this file. Download it from the releases page.")
    // An address outside the releases is refused before anything is made.
    request(file.address, "application/octet-stream")
    Files.createDirectories(folder)
    val part = folder.resolve(UpdateSource.partName(file))
    scala.util.Using.resource(FileChannel.open(
      part,
      StandardOpenOption.CREATE,
      StandardOpenOption.WRITE,
      StandardOpenOption.READ
    )) { out =>
      val mine = try Option(out.tryLock())
      catch case _: OverlappingFileLockException => None
      require(mine.nonEmpty, "Another window of aivrelon is downloading this file")
      if out.size > file.size then out.truncate(0)
      var address = Option.empty[URI]
      var attempt = 0
      while out.size < file.size do
        attempt += 1
        try
          address = Some(fetch(
            file,
            address,
            out,
            progress,
            patience,
            if attempt < attempts then slow * patience.toMillis / 1000 else 1
          ))
        catch
          case problem: java.io.IOException =>
            address = None
            if attempt >= attempts then throw problem
        require(
          attempt < attempts || out.size == file.size,
          "The download stopped early. It goes on from there next time."
        )
    }
    val digest = MessageDigest.getInstance("SHA-256")
    scala.util.Using.resource(Files.newInputStream(part)) { in =>
      val buffer = new Array[Byte](65536)
      Iterator.continually(in.read(buffer)).takeWhile(_ >= 0).foreach(count => digest.update(buffer, 0, count))
    }
    if !file.sha256.exists(_.equalsIgnoreCase(UpdateSource.hex(digest.digest()))) then
      Files.delete(part)
      throw IllegalArgumentException("The file is not the published one")
    Files.move(part, UpdateSource.free(folder, file.name), StandardCopyOption.ATOMIC_MOVE)

  /** One connection: adds to `out` until the file is complete, the connection ends or it is slower than `least` bytes
    * in `patience`. Returns the address of the file server, to ask it again without asking GitHub.
    */
  private def fetch(
    file: ReleaseFile,
    known: Option[URI],
    out: FileChannel,
    progress: Double => Unit,
    patience: Duration,
    least: Long
  ): URI =
    // A client of its own makes a connection of its own.
    val server = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER)
      .connectTimeout(Duration.ofSeconds(15)).build()
    def ranged(builder: HttpRequest.Builder) =
      if out.size > 0 then builder.header("Range", s"bytes=${out.size}-")
      builder.build()
    def get(target: URI) = server.send(
      ranged(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(60)).header("User-Agent", "aivrelon")),
      HttpResponse.BodyHandlers.ofInputStream()
    )
    val (target, answer) = known match
      case Some(target) => target -> get(target)
      case None         =>
        val first =
          client.send(request(file.address, "application/octet-stream"), HttpResponse.BodyHandlers.ofInputStream())
        if first.statusCode / 100 != 3 then URI.create(file.address) -> first
        else
          first.body.close()
          val target = URI.create(first.headers.firstValue("location").orElseThrow())
          require(
            target.getScheme == "https" || api.startsWith("http://") && target.getScheme == "http",
            "GitHub sent the file to an unsafe address"
          )
          target -> get(target)
    scala.util.Using.resource(answer.body) { body =>
      val status = answer.statusCode
      // The address of the file server is good for a while only.
      if known.nonEmpty && status != 200 && status != 206 then
        throw java.io.IOException("The file server answered " + status)
      if status != 200 && status != 206 then explain(status)
      // A server that does not go on from the middle starts again.
      if status == 200 then out.truncate(0)
      val received = AtomicLong(out.size)
      val watch = Thread.ofVirtual().start(() =>
        try
          var before = received.get
          var slow = false
          while !slow do
            Thread.sleep(patience)
            val now = received.get
            slow = now - before < least
            before = now
          body.close()
        catch case _: InterruptedException => ()
      )
      try
        val buffer = new Array[Byte](65536)
        Iterator.continually(body.read(buffer)).takeWhile(_ >= 0).foreach { count =>
          if out.size + count > file.size then
            out.truncate(0)
            throw IllegalArgumentException("The file is longer than the release says")
          val piece = java.nio.ByteBuffer.wrap(buffer, 0, count)
          while piece.hasRemaining do out.write(piece, out.size)
          received.set(out.size)
          progress(out.size.toDouble / file.size)
        }
      finally watch.interrupt()
    }
    target

object UpdateSource:
  val api = "https://api.github.com/repos/leralaine/aivrelon"

  private def hex(bytes: Array[Byte]) = bytes.map(byte => f"${byte & 0xff}%02x").mkString

  /** Where an unfinished download of this very file waits. */
  def partName(file: ReleaseFile): String = "aivrelon-" + file.sha256.getOrElse("").filter(_.isLetterOrDigit).take(16) +
    ".part"

  /** The file of `folder` that has arrived already, whole and unchanged. */
  def ready(file: ReleaseFile, folder: Path): Option[Path] =
    Some(folder.resolve(file.name)).filter(found =>
      Files.isRegularFile(found) && Files.size(found) == file.size
    ).filter { found =>
      val digest = MessageDigest.getInstance("SHA-256")
      scala.util.Using.resource(Files.newInputStream(found)) { in =>
        val buffer = new Array[Byte](65536)
        Iterator.continually(in.read(buffer)).takeWhile(_ >= 0).foreach(count => digest.update(buffer, 0, count))
      }
      file.sha256.exists(_.equalsIgnoreCase(hex(digest.digest())))
    }

  private def free(folder: Path, name: String): Path =
    val dot = name.indexOf('.', name.lastIndexOf('-').max(0))
    val (base, end) = if dot < 0 then (name, "") else name.splitAt(dot)
    Iterator.from(
      1
    ).map(number => folder.resolve(if number == 1 then name else s"$base ($number)$end")).find(!Files.exists(_)).get

  /** The file of a release that this computer can use. */
  def fits(name: String, mac: Boolean, windows: Boolean, pacman: Boolean): Boolean =
    if mac then name == "aivrelon-mac.dmg"
    else if windows then name == "aivrelon-setup.exe"
    else if pacman then name.endsWith(".pkg.tar.zst")
    else name.endsWith("-linux-x86_64.tar.gz")

  /** The newest release of the channel that is newer than `current` and has a file for this computer. */
  def find(releases: String, channel: UpdateChannel, current: String, fits: String => Boolean): Option[Update] =
    val now = Release.of("v" + current).map(_.version)
    def text(found: JsonObject, name: String) = Option(found.get(name)).filterNot(_.isJsonNull).map(_.getAsString)
    val offered = JsonParser.parseString(releases).getAsJsonArray.asScala.toVector.map(_.getAsJsonObject)
      .filterNot(found => found.has("draft") && found.get("draft").getAsBoolean)
      .flatMap { found =>
        for
          release <- text(found, "tag_name").flatMap(Release.of) if channel.takes(release.channel)
          if now.exists(Ordering[(Int, Int, Int)].lt(_, release.version))
          file <- Try(found.getAsJsonArray("assets").asScala.map(_.getAsJsonObject).find(asset =>
            text(asset, "name").exists(fits)
          )).toOption.flatten
          // A name with a folder in it would land somewhere else.
          name <- text(file, "name") if !name.contains('/') && !name.contains('\\')
          address <- text(file, "url")
        yield Update(
          release,
          ReleaseFile(
            name,
            address,
            file.get("size").getAsLong,
            text(file, "digest").filter(_.startsWith("sha256:")).map(_.drop(7))
          )
        )
      }
    offered.maxByOption(_.release.version)
