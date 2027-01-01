package forge

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}

/** The update check against the real releases on GitHub: read-only, nothing is downloaded or installed. Runs only when
  * AIVRELON_REAL_RELEASE is set, because it needs the network and the releases change every day.
  */
class UpdateRealReleaseTest extends munit.FunSuite:
  private val enabled = sys.env.contains("AIVRELON_REAL_RELEASE")
  private def mac(name: String) = UpdateSource.fits(name, mac = true, windows = false, pacman = false)

  test("the newest rolling release on GitHub is found, carries a checked Mac file and is not offered to itself") {
    assume(enabled, "set AIVRELON_REAL_RELEASE to ask GitHub")
    val releases = UpdateSource("").releases()
    val update = UpdateSource.find(releases, UpdateChannel.Rolling, "1.6.0", mac)
    assert(update.nonEmpty, "no rolling release newer than 1.6.0 with a Mac file")
    val found = update.get
    println(s"REAL newest rolling: ${found.release.tag}, ${found.file.name}, ${found.file.size} bytes")
    assert(Ordering[(Int, Int, Int)].gteq(found.release.version, (1, 6, 6)), found.release.tag)
    assertEquals(found.release.channel, UpdateChannel.Rolling)
    assertEquals(found.file.name, "aivrelon-mac.dmg")
    assert(found.file.size > 10_000_000L, s"${found.file.size} bytes is too small for the app")
    // download() refuses a file without a checksum and an address outside the releases.
    assert(found.file.sha256.exists(_.matches("[0-9a-f]{64}")), found.file.sha256.toString)
    assert(found.file.address.startsWith(UpdateSource.api + "/releases/assets/"), found.file.address)
    val (major, minor, patch) = found.release.version
    assertEquals(UpdateSource.find(releases, UpdateChannel.Rolling, s"$major.$minor.$patch", mac), None)
    // Tags that are not versions ("plugins", the packages of the catalog) never become updates.
    assert(Release.of("plugins").isEmpty)
    // Stable and LTS take no rolling release.
    UpdateSource.find(releases, UpdateChannel.Stable, "1.6.0", mac).foreach(other =>
      assertNotEquals(other.release.channel, UpdateChannel.Rolling)
    )
  }

  test("GitHub sends the file to an https address, as download() demands; only the headers are read") {
    assume(enabled, "set AIVRELON_REAL_RELEASE to ask GitHub")
    val found = UpdateSource.find(UpdateSource("").releases(), UpdateChannel.Rolling, "1.6.0", mac).get
    val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    val answer = client.send(
      HttpRequest.newBuilder(URI.create(found.file.address)).header("Accept", "application/octet-stream")
        .header("User-Agent", "aivrelon").build(),
      HttpResponse.BodyHandlers.discarding()
    )
    assertEquals(answer.statusCode / 100, 3)
    assertEquals(URI.create(answer.headers.firstValue("location").orElseThrow()).getScheme, "https")
  }
