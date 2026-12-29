package forge

import com.google.gson.{GsonBuilder, JsonParser}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Requests written in a `.http` file, the way IntelliJ IDEA writes them: `###` divides them, `@name = value` is a
  * variable and `{{name}}` puts it in.
  */
object HttpRequests:
  final case class Request(method: String, url: String, headers: Vector[(String, String)], body: String)

  private val methods = Set("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE")
  private val limit = 1024 * 1024

  def isFile(name: String): Boolean = name.endsWith(".http") || name.endsWith(".rest")

  /** The request around the line of the cursor. `line` starts at 0. */
  def at(text: String, line: Int): Either[String, Request] =
    val lines = text.split("\n", -1).toVector.map(_.stripSuffix("\r"))
    val variables = lines.collect { case s"@$name=$value" => name.trim -> value.trim }.toMap
    def filled(value: String): String =
      variables.foldLeft(value)((text, pair) => text.replace("{{" + pair._1 + "}}", pair._2))
    val from = lines.take(line.min(lines.size - 1) + 1).lastIndexWhere(_.startsWith("###")).max(0)
    val block =
      lines.drop(from).zipWithIndex.takeWhile((text, index) => index == 0 || !text.startsWith("###")).map(_._1)
    val rest =
      block.dropWhile(text => text.isBlank || text.startsWith("#") || text.startsWith("//") || text.startsWith("@"))
    if rest.isEmpty then Left("There is no request here. Write for example: GET http://localhost:8080/")
    else
      val words = filled(rest.head).trim.split("\\s+").toVector
      val (method, after) = if methods(words.head) then words.head -> words.tail else "GET" -> words
      val address = after.headOption.getOrElse("")
      val url =
        if address.startsWith("localhost") || address.startsWith("127.0.0.1") then "http://" + address else address
      // Lines that start with a space and ? or & go on with the address.
      val (more, remaining) =
        rest.tail.span(text => text.startsWith(" ") && (text.trim.startsWith("?") || text.trim.startsWith("&")))
      val (head, tail) = remaining.span(!_.isBlank)
      val headers =
        head.filterNot(text => text.startsWith("#") || text.startsWith("//")).map(filled).map(_.split(":", 2))
      val body = filled(tail.drop(1).takeWhile(!_.startsWith("> ")).mkString("\n")).stripTrailing
      val full = url + more.map(text => filled(text.trim)).mkString
      if !full.startsWith("http://") && !full.startsWith("https://") then
        Left("The address must start with http:// or https://: " + full)
      else if full.contains("{{") || body.contains("{{") then Left("A variable has no value. Add a line: @name = value")
      else if headers.exists(_.length != 2) then
        Left("A header is written as Name: value. The body comes after an empty line.")
      else Right(Request(method, full, headers.map(pair => pair(0).trim -> pair(1).trim), body))

  /** The answer as text. Never call it on the window's thread. */
  def send(request: Request, wait: Duration = Duration.ofSeconds(60)): String =
    val builder = HttpRequest.newBuilder(URI.create(request.url)).timeout(Duration.ofSeconds(30))
    request.headers.foreach(builder.header(_, _))
    val body = if request.body.isEmpty then HttpRequest.BodyPublishers.noBody()
    else HttpRequest.BodyPublishers.ofString(request.body, UTF_8)
    builder.method(request.method, body)
    Using.resource(
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build()
    ) { client =>
      val started = System.nanoTime()
      val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
      val (bytes, cut) = Using.resource(response.body())(read(_, wait))
      val took = (System.nanoTime() - started) / 1000000
      val headers = response.headers().map().asScala.toVector.filterNot(_._1.startsWith(":")).sortBy(_._1)
        .flatMap((name, values) => values.asScala.map(name + ": " + _))
      val text = String(bytes.take(limit), UTF_8)
      val shown =
        if response.headers().firstValue("content-type").orElse("").contains("json") then pretty(text) else text
      (Vector(s"${request.method} ${request.url}", s"${response.statusCode()} · $took ms", "") ++ headers ++
        Vector("", shown) ++
        (if cut then Vector(s"… the answer did not end within ${wait.toSeconds} s") else Vector.empty) ++
        (if bytes.length > limit then Vector("… only the first 1 MiB is shown") else Vector.empty)).mkString("\n")
    }

  /** The body up to the limit, and whether it had to be left unfinished. */
  private def read(body: java.io.InputStream, wait: Duration): (Array[Byte], Boolean) =
    val late = java.util.concurrent.atomic.AtomicBoolean(false)
    val alarm = java.util.concurrent.CompletableFuture.runAsync(
      () => { late.set(true); body.close() },
      java.util.concurrent.CompletableFuture.delayedExecutor(wait.toMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
    )
    val result = java.io.ByteArrayOutputStream()
    val piece = new Array[Byte](1 << 14)
    try
      var got = body.read(piece)
      while got >= 0 && result.size <= limit do
        result.write(piece, 0, got.min(limit + 1 - result.size))
        got = if result.size > limit then -1 else body.read(piece)
    catch case error: java.io.IOException => if !late.get then throw error
    finally alarm.cancel(false)
    (result.toByteArray, late.get)

  private def pretty(json: String): String =
    Try(GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create().toJson(JsonParser.parseString(
      json
    ))).getOrElse(json)
