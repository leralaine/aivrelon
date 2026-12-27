package forge

import com.google.gson.{JsonObject, JsonParser}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** A file of a release that can be fetched. */
final case class ReleaseFile(name: String, address: String, size: Long, sha256: Option[String])
final case class Update(release: Release, file: ReleaseFile)

/** The releases of aivrelon on GitHub. A saved login is used when there is one, an empty token means none. The token goes
  * to the service itself only, never to the server that holds the file.
  */
final class UpdateSource(token: String, api: String = UpdateSource.api):
  private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(15)).build()
  private def request(address: String, accept: String) =
    require(address.startsWith(api + "/"), "This file does not belong to the releases of aivrelon")
    val built = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofMinutes(10)).header("Accept", accept).header("User-Agent", "aivrelon")
    if token.nonEmpty then built.header("Authorization", "Bearer " + token)
    built.build()

  private def explain(status: Int): Nothing = throw IllegalStateException(status match
    case 401 => "GitHub did not accept the saved login. Sign in again."
    case 403 => "GitHub refused for now. Try again later."
    case 404 => "The releases of aivrelon cannot be read. Sign in to GitHub in Source control."
    case other => "GitHub answered " + other)

  def releases(): String =
    val answer = client.send(request(api + "/releases?per_page=100", "application/vnd.github+json"), HttpResponse.BodyHandlers.ofString())
    if answer.statusCode != 200 then explain(answer.statusCode)
    answer.body

  /** Fetches into `folder` without touching a file that is there. Nothing incomplete or changed is left behind. */
  def download(file: ReleaseFile, folder: Path, progress: Double => Unit): Path =
    require(file.sha256.nonEmpty, "GitHub gave no checksum for this file. Download it from the releases page.")
    val first = client.send(request(file.address, "application/octet-stream"), HttpResponse.BodyHandlers.ofInputStream())
    val answer = if first.statusCode / 100 != 3 then first else
      first.body.close()
      val target = URI.create(first.headers.firstValue("location").orElseThrow())
      require(target.getScheme == "https" || api.startsWith("http://") && target.getScheme == "http", "GitHub sent the file to an unsafe address")
      client.send(HttpRequest.newBuilder(target).timeout(Duration.ofMinutes(10)).header("User-Agent", "aivrelon").build(), HttpResponse.BodyHandlers.ofInputStream())
    scala.util.Using.resource(answer.body) { body =>
      if answer.statusCode != 200 then explain(answer.statusCode)
      Files.createDirectories(folder)
      val part = Files.createTempFile(folder, "aivrelon-", ".part")
      try
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        scala.util.Using.resource(Files.newOutputStream(part)) { out =>
          val buffer = new Array[Byte](65536)
          Iterator.continually(body.read(buffer)).takeWhile(_ >= 0).foreach { count =>
            done += count
            require(done <= file.size, "The file is longer than the release says")
            out.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            progress(done.toDouble / file.size)
          }
        }
        require(done == file.size, "The download stopped early")
        require(file.sha256.exists(_.equalsIgnoreCase(digest.digest().map(byte => f"${byte & 0xff}%02x").mkString)), "The file is not the published one")
        Files.move(part, UpdateSource.free(folder, file.name), StandardCopyOption.ATOMIC_MOVE)
      finally
        Files.deleteIfExists(part)
        ()
    }

object UpdateSource:
  val api = "https://api.github.com/repos/leralaine/aivrelon"

  private def free(folder: Path, name: String): Path =
    val dot = name.indexOf('.', name.lastIndexOf('-').max(0))
    val (base, end) = if dot < 0 then (name, "") else name.splitAt(dot)
    Iterator.from(1).map(number => folder.resolve(if number == 1 then name else s"$base ($number)$end")).find(!Files.exists(_)).get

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
          file <- Try(found.getAsJsonArray("assets").asScala.map(_.getAsJsonObject).find(asset => text(asset, "name").exists(fits))).toOption.flatten
          // A name with a folder in it would land somewhere else.
          name <- text(file, "name") if !name.contains('/') && !name.contains('\\')
          address <- text(file, "url")
        yield Update(release, ReleaseFile(name, address, file.get("size").getAsLong, text(file, "digest").filter(_.startsWith("sha256:")).map(_.drop(7))))
      }
    offered.maxByOption(_.release.version)
