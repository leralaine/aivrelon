package forge

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files

class UpdateSourceTest extends munit.FunSuite:
  private def release(tag: String, name: String, draft: Boolean = false) =
    s"""{"tag_name":"$tag","draft":$draft,"assets":[{"name":"$name","url":"u/$tag","size":3,"digest":null}]}"""

  test("only a newer release of the channel with a file for this computer is offered") {
    val list = Vector(
      release("v1.3.0", "aivrelon-mac.dmg"),
      release("v1.4.0", "aivrelon-mac.dmg"),
      release("v1.5.0", "aivrelon-setup.exe"),
      release("v1.6.0-rolling", "aivrelon-mac.dmg"),
      release("v1.7.0", "aivrelon-mac.dmg", draft = true)
    ).mkString("[", ",", "]")
    def found(channel: UpdateChannel, current: String) =
      UpdateSource.find(list, channel, current, UpdateSource.fits(_, true, false, false)).map(_.release.tag)
    assertEquals(found(UpdateChannel.Stable, "1.3.0"), Some("v1.4.0"))
    assertEquals(found(UpdateChannel.Rolling, "1.3.0"), Some("v1.6.0-rolling"))
    assertEquals(found(UpdateChannel.Lts, "1.3.0"), None)
    assertEquals(found(UpdateChannel.Stable, "1.4.0"), None)
    assert(UpdateSource.fits("aivrelon-1.4.0-1-x86_64.pkg.tar.zst", false, false, true))
    assert(UpdateSource.fits("aivrelon-1.4.0-linux-x86_64.tar.gz", false, false, false))
  }

  test("a file is downloaded, the login does not go to the file server, and a wrong file is not kept") {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    var seen = Vector.empty[(String, Boolean)]
    server.createContext(
      "/",
      exchange =>
        val path = exchange.getRequestURI.getPath
        seen :+= (path -> exchange.getRequestHeaders.containsKey("Authorization"))
        if path == "/api/assets/1" then
          exchange.getResponseHeaders.add("Location", s"http://127.0.0.1:${server.getAddress.getPort}/store")
          exchange.sendResponseHeaders(302, -1)
        else
          exchange.sendResponseHeaders(200, 3)
          exchange.getResponseBody.write("app".getBytes("UTF-8"))
        exchange.close()
    )
    server.start()
    try
      val base = s"http://127.0.0.1:${server.getAddress.getPort}/api"
      val source = UpdateSource("secret", base)
      val folder = Files.createTempDirectory("aivrelon-update")
      val file = ReleaseFile(
        "aivrelon-mac.dmg",
        base + "/assets/1",
        3,
        Some("a172cedcae47474b615c54d510a5d84a8dea3032e958587430b413538be3f333")
      )
      val first = source.download(file, folder, _ => ())
      assertEquals(Files.readString(first), "app")
      assertEquals(seen, Vector("/api/assets/1" -> true, "/store" -> false))
      assertEquals(source.download(file, folder, _ => ()).getFileName.toString, "aivrelon-mac (2).dmg")
      intercept[IllegalArgumentException](source.download(file.copy(sha256 = Some("00")), folder, _ => ()))
      intercept[IllegalArgumentException](source.download(file.copy(size = 9), folder, _ => ()))
      // Without a checksum nothing is fetched.
      intercept[IllegalArgumentException](source.download(file.copy(sha256 = None), folder, _ => ()))
      intercept[IllegalArgumentException](source.download(
        file.copy(address = "http://example.invalid/x"),
        folder,
        _ => ()
      ))
      // Two whole files, and what arrived of the one that stopped early.
      assertEquals(Files.list(folder).count(), 3L)
      assertEquals(UpdateSource.ready(file, folder).map(_.getFileName.toString), Some("aivrelon-mac.dmg"))
      assertEquals(UpdateSource.ready(file.copy(sha256 = Some("00")), folder), None)
    finally server.stop(0)
  }

  test("a slow or broken connection is changed for one that goes on from the same place") {
    val whole = Array.tabulate(300_000)(i => (i % 251).toByte)
    val sha =
      java.security.MessageDigest.getInstance("SHA-256").digest(whole).map(byte => f"${byte & 0xff}%02x").mkString
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor())
    var ranges = Vector.empty[Option[String]]
    server.createContext(
      "/api",
      exchange =>
        exchange.getResponseHeaders.add("Location", s"http://127.0.0.1:${server.getAddress.getPort}/store")
        exchange.sendResponseHeaders(302, -1)
        exchange.close()
    )
    server.createContext(
      "/store",
      exchange =>
        val range = Option(exchange.getRequestHeaders.getFirst("Range"))
        val turn = synchronized { ranges :+= range; ranges.size }
        val from = range.map(_.stripPrefix("bytes=").stripSuffix("-").toInt).getOrElse(0)
        exchange.sendResponseHeaders(if range.isEmpty then 200 else 206, whole.length - from)
        val out = exchange.getResponseBody
        try
          if turn == 1 then
            // Gives a part and then nothing.
            out.write(whole, from, 100_000)
            out.flush()
            Thread.sleep(3000)
          else if turn == 2 then
            // Ends in the middle.
            out.write(whole, from, 100_000)
          else out.write(whole, from, whole.length - from)
          exchange.close()
        catch case _: java.io.IOException => ()
    )
    server.start()
    try
      val base = s"http://127.0.0.1:${server.getAddress.getPort}/api"
      val folder = Files.createTempDirectory("aivrelon-update")
      val file = ReleaseFile("aivrelon-mac.dmg", base + "/assets/1", whole.length, Some(sha))
      val got = UpdateSource("", base).download(file, folder, _ => (), java.time.Duration.ofMillis(500), 100_000)
      assert(java.util.Arrays.equals(Files.readAllBytes(got), whole))
      assertEquals(ranges, Vector(None, Some("bytes=100000-"), Some("bytes=200000-")))
      assertEquals(Files.list(folder).count(), 1L)
    finally server.stop(0)
  }
