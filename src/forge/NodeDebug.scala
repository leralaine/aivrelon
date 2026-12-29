package forge

import scala.concurrent.duration.*
import com.google.gson.{JsonObject, JsonParser}
import java.net.URI
import java.net.http.{HttpClient, WebSocket}
import java.nio.file.Path
import java.util.concurrent.{CompletableFuture, CompletionStage, ConcurrentHashMap, TimeUnit}
import scala.jdk.CollectionConverters.*
import scala.util.Try
import CodeServer.{child, count, items, obj, objects, word}

/** Where the program stands. Lines count from 0. */
case class DebugFrame(id: String, name: String, file: Option[Path], line: Int, scopes: Vector[(String, String)])

/** `more` names what can be opened further. */
case class DebugValue(name: String, value: String, more: Option[String])
enum DebugEvent:
  case Output(text: String)
  case Paused(frames: Vector[DebugFrame], reason: String)
  case Running
  case Ended(exit: Int)

/** A page to debug: Chrome or a relative of it, started with a profile of its own that is thrown away afterwards. */
final case class BrowserPage(url: String, browser: String, headless: Boolean = false)

/** Runs a program under Node.js, or a page in a browser, and holds it where the user wants. Speaks the protocol of the
  * V8 inspector, only on this computer.
  */
final class NodeDebug(
  arguments: Vector[String],
  folder: Path,
  points: Map[Path, Set[Int]],
  atErrors: Boolean,
  event: DebugEvent => Unit,
  initial: Map[Path, Map[Int, String]] = Map.empty,
  page: Option[BrowserPage] = None
) extends Debugger:
  private val profile = page.map(_ => java.nio.file.Files.createTempDirectory("aivrelon-browser-"))
  private val process =
    val command = page match
      case Some(open) =>
        Vector(
          open.browser,
          "--remote-debugging-port=0",
          "--user-data-dir=" + profile.get,
          "--no-first-run",
          "--no-default-browser-check"
        ) ++
          Option.when(open.headless)("--headless=new") :+ "about:blank"
      case None =>
        val node = PlatformTools.program("node").getOrElse(throw IllegalArgumentException("Node.js was not found"))
        Vector(node, "--inspect-brk=127.0.0.1:0") ++ arguments
    val builder = ProcessBuilder(command*).directory(folder.toFile)
    PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    builder.environment().put("NO_COLOR", "1")
    builder.start()
  process.getOutputStream.close()
  private val answers = Answers()
  private val scripts = ConcurrentHashMap[String, String]()

  /** Breakpoints that the program knows, by file and line. */
  private val known = ConcurrentHashMap[(Path, Int), Vector[String]]()

  /** Where the breakpoints are wanted, to be set again in every built script that comes. */
  private val wanted = ConcurrentHashMap.newKeySet[(Path, Int)]()

  /** Source maps of the scripts that have one, being read or read. */
  private val maps = ConcurrentHashMap[String, CompletableFuture[Option[SourceMap]]]()
  private val socket = CompletableFuture[WebSocket]()
  @volatile private var started = false
  @volatile private var closing = false
  private val sending = Object()
  private var last: CompletableFuture[?] = CompletableFuture.completedFuture(())

  private def read(
    stream: java.io.InputStream,
    error: Boolean
  ): Thread = Thread.ofPlatform().daemon().name("node-debug").start(() =>
    scala.util.Using.resource(java.io.BufferedReader(java.io.InputStreamReader(stream, "UTF-8"))) { reader =>
      Lines.of(reader).foreach { line =>
        if page.nonEmpty then
          // A browser talks about itself a lot; only where it listens is needed.
          if error && line.startsWith("DevTools listening on ws://") then
            attach(URI.create(line.stripPrefix("DevTools listening on ").trim).getPort)
        else if error && line.startsWith("Debugger listening on ws://") then
          connect(line.stripPrefix("Debugger listening on ").trim)
        else if error &&
          (line.startsWith("Debugger attached") || line.startsWith("For help, see: https://nodejs.org") ||
            line.startsWith("Debugger ending on") || line.startsWith("Waiting for the debugger to disconnect"))
        then
          // It waits for us to leave before it ends.
          if line.startsWith("Waiting") then socket.thenAccept(_.abort())
        else event(DebugEvent.Output(line))
      }
    }
  )
  private val readers = Vector(read(process.getInputStream, false), read(process.getErrorStream, true))
  Thread.ofPlatform().daemon().name("node-debug-end").start(() =>
    val exit = process.waitFor()
    readers.foreach(_.join(2000))
    answers.stop()
    client.close()
    profile.foreach(dir =>
      Try(scala.util.Using.resource(
        java.nio.file.Files.walk(dir)
      )(_.iterator.asScala.toVector.reverse.foreach(java.nio.file.Files.deleteIfExists)))
    )
    // A browser that was closed by hand or stopped is not a failure of the program.
    event(DebugEvent.Ended(if page.nonEmpty then 0 else exit))
  )

  /** The browser says where its pages are. */
  private def attach(port: Int): Unit =
    def find(): Option[String] =
      Try {
        val request = java.net.http.HttpRequest.newBuilder(URI.create(s"http://127.0.0.1:$port/json/list")).build()
        val answer = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).body()
        JsonParser.parseString(answer).getAsJsonArray.asScala.map(
          _.getAsJsonObject
        ).find(_.word("type").contains("page")).flatMap(_.word("webSocketDebuggerUrl"))
      }.toOption.flatten
    var page = Option.empty[String]
    Waiting.until(10.seconds, 100) { page = find(); page.nonEmpty }
    page match
      case Some(address) => connect(address)
      case None          =>
        event(DebugEvent.Output("The browser shows no page"))
        stop()

  private lazy val client = HttpClient.newHttpClient()
  private def connect(address: String): Unit =
    client.newWebSocketBuilder().buildAsync(
      URI.create(address),
      new WebSocket.Listener:
        private val text = StringBuilder()
        override def onText(web: WebSocket, part: CharSequence, last: Boolean): CompletionStage[?] =
          text ++= part.toString
          if last then
            val whole = text.toString
            text.clear()
            Try(JsonParser.parseString(whole).getAsJsonObject).foreach(message => Try(receive(message)))
          web.request(1)
          null
        override def onClose(web: WebSocket, code: Int, reason: String): CompletionStage[?] =
          // The tab was closed; the browser of the debugger goes with it.
          if page.nonEmpty then NodeDebug.this.stop()
          null
    )
      .whenComplete((web, error) =>
        if error != null then { event(DebugEvent.Output("The debugger cannot connect: " + error.getMessage)); stop() }
        else
          socket.complete(web)
          ask("Runtime.enable")
          ask("Debugger.enable")
          // A built script stops before its first line, so that breakpoints of the written files are set in time.
          ask("Debugger.setInstrumentationBreakpoint", obj("instrumentation" -> "beforeScriptWithSourceMapExecution"))
          // A pause at every step inside of Node.js itself helps nobody.
          ask("Debugger.setBlackboxPatterns", obj("patterns" -> Vector("^node:")))
          stopAtErrors(atErrors)
          points.foreach((file, lines) => lines.foreach(point(file, _, on = true)))
          page match
            case Some(open) =>
              started = true
              ask("Page.navigate", obj("url" -> open.url))
            case None => ask("Runtime.runIfWaitingForDebugger")
      )
  private def ask(method: String, params: JsonObject = JsonObject()): CompletableFuture[JsonObject] =
    val (id, answer) = answers.next()
    val message = obj("id" -> id, "method" -> method, "params" -> params).toString
    // The socket takes one message after the other.
    sending.synchronized {
      last = last.handle((_, _) => ()).thenCompose(_ => socket).thenCompose(web => web.sendText(message, true))
    }
    answer.thenApply(found => found.child("result").getOrElse(JsonObject()))
  private def path(url: String): Option[Path] =
    if url.startsWith("file:") then Try(Path.of(URI.create(url))).toOption
    else if page.nonEmpty && url.startsWith("http") then NodeDebug.served(folder, url)
    else None

  private def receive(message: JsonObject): Unit = message.count("id") match
    case Some(id) => answers.give(id, message)
    case None     =>
      val params = message.child("params").getOrElse(JsonObject())
      message.word("method") match
        case Some("Debugger.scriptParsed") =>
          for id <- params.word("scriptId"); url <- params.word("url") do
            scripts.put(id, url)
            params.word("sourceMapURL").filter(_.nonEmpty).foreach { address =>
              maps.put(
                id,
                CompletableFuture.supplyAsync(() => sourceMap(url, address), task => Thread.ofVirtual().start(task))
              )
            }
        case Some("Debugger.paused") if params.word("reason").contains("instrumentation") => settle()
        case Some("Debugger.resumed")                                                     => event(DebugEvent.Running)
        case Some("Runtime.consoleAPICalled") if page.nonEmpty                            =>
          event(DebugEvent.Output(params.items("args").flatMap(_.objects).map(item =>
            item.word("value").orElse(item.word("description")).getOrElse("")
          ).mkString(" ")))
        case Some("Debugger.paused") =>
          val reason = params.word("reason").getOrElse("")
          // The first stop is only there to set the breakpoints in time.
          if !started && reason == "Break on start" && params.items("hitBreakpoints").isEmpty then
            started = true
            settle()
          else
            started = true
            val frames = params.items("callFrames").flatMap(_.objects).map { frame =>
              val at = frame.child("location")
              val url = at.flatMap(
                _.word("scriptId")
              ).flatMap(id => Option(scripts.get(id))).orElse(frame.word("url")).getOrElse("")
              val scopes = frame.items("scopeChain").flatMap(_.objects).filter(scope =>
                Set("local", "block", "closure", "catch", "module", "script")(scope.word("type").getOrElse(""))
              ).flatMap(scope =>
                scope.child("object").flatMap(_.word("objectId")).map(id =>
                  scope.word("type").getOrElse("").capitalize +
                    scope.word("name").filter(_.nonEmpty).fold("")(" · " + _) -> id
                )
              )
              val line = at.flatMap(_.count("lineNumber")).getOrElse(0)
              val written = at.flatMap(_.word("scriptId")).flatMap(id => ready(id)).flatMap(_.original(
                line,
                at.flatMap(_.count("columnNumber")).getOrElse(0)
              ))
              DebugFrame(
                frame.word("callFrameId").getOrElse(""),
                frame.word("functionName").filter(_.nonEmpty).getOrElse("(top level)"),
                written.map(_._1).orElse(path(url)),
                written.fold(line)(_._2),
                scopes
              )
            }
            val failure = reason == "exception" || reason == "promiseRejection"
            val own = frames.headOption.flatMap(_.file).exists(file =>
              !file.toString.replace('\\', '/').contains("/node_modules/")
            )
            val why = if failure then
              params.child("data").flatMap(
                _.word("description")
              ).getOrElse("").linesIterator.nextOption().filter(_.nonEmpty).getOrElse("Error")
            else ""
            val kinds = params.child("data").flatMap(_.word("className")).toSet + why.takeWhile(_ != ':')
            if failure &&
              (kinds.exists(ignored) || !own && !params.child("data").flatMap(_.word("uncaught")).contains("true"))
            then ask("Debugger.resume")
            else
              event(DebugEvent.Paused(
                frames.filter(_.file.nonEmpty) match { case Vector() => frames; case known => known },
                why
              ))
        case _ => ()

  @volatile private var ignored = Set.empty[String]
  override def ignoreErrors(names: Set[String]): Unit = ignored = names
  private val conditions = java.util.concurrent.ConcurrentHashMap[(Path, Int), String]()
  initial.foreach((file, lines) => lines.foreach((line, text) => conditions.put((file, line), text)))

  /** Waits for the maps that are being read, sets the breakpoints in the built scripts and lets the program go on. */
  private def settle(): Unit =
    CompletableFuture.allOf(maps.values.asScala.toVector*).orTimeout(10, TimeUnit.SECONDS).whenComplete { (_, _) =>
      val set = wanted.asScala.toVector.flatMap((file, line) => mapped(file, line))
      CompletableFuture.allOf(set*).orTimeout(10, TimeUnit.SECONDS).whenComplete((_, _) => resume())
    }
  private def ready(script: String): Option[SourceMap] =
    Option(maps.get(script)).flatMap(found => Option(found.getNow(None)).flatten)
  private def sourceMap(script: String, address: String): Option[SourceMap] = Try {
    val (at, json) =
      if address.startsWith("data:") then
        val (kind, body) = address.splitAt(address.indexOf(',') + 1)
        URI.create(script) ->
          (if kind.contains(";base64") then String(java.util.Base64.getDecoder.decode(body), "UTF-8")
           else java.net.URLDecoder.decode(body.replace("+", "%2B"), "UTF-8"))
      else
        val whole = URI.create(script).resolve(address)
        whole ->
          (if whole.getScheme == "file" then java.nio.file.Files.readString(Path.of(whole))
           // Only the server of the page itself is asked.
           else if page.nonEmpty && whole.getAuthority == URI.create(script).getAuthority then
             client.send(
               java.net.http.HttpRequest.newBuilder(whole).timeout(java.time.Duration.ofSeconds(5)).build(),
               java.net.http.HttpResponse.BodyHandlers.ofString()
             ).body()
           else "")
    SourceMap.parse(json, name => SourceMap.source(folder, at, name, NodeDebug.served(folder, _)))
  }.toOption.flatten

  private def remember(key: (Path, Int), found: JsonObject): Unit =
    found.word("breakpointId").foreach(id => known.merge(key, Vector(id), _ ++ _))

  /** The breakpoint in every built script that holds this line. */
  private def mapped(file: Path, line: Int): Vector[CompletableFuture[?]] =
    maps.keySet.asScala.toVector.flatMap(script =>
      ready(script).flatMap(_.generated(file, line)).map { (built, column) =>
        // One set by the address of the file would stand at the wrong line of the built text.
        forget(file -> line)
        val params = obj("location" -> obj("scriptId" -> script, "lineNumber" -> built, "columnNumber" -> column))
        Option(conditions.get((file, line))).foreach(params.addProperty("condition", _))
        ask("Debugger.setBreakpoint", params).handle((found, _) => Option(found).foreach(remember(file -> line, _)))
      }
    )
  private def forget(key: (Path, Int)): Unit =
    Option(known.remove(key)).foreach(_.foreach(id => ask("Debugger.removeBreakpoint", obj("breakpointId" -> id))))

  def point(file: Path, line: Int, on: Boolean): Unit =
    if on then
      wanted.add(file -> line)
      if mapped(file, line).isEmpty then
        val address = if page.isEmpty then NodeDebug.address(file)
        else NodeDebug.address(file) + "|" + NodeDebug.pageAddress(folder, file)
        val params = obj("lineNumber" -> line, "urlRegex" -> address)
        Option(conditions.get((file, line))).foreach(params.addProperty("condition", _))
        ask("Debugger.setBreakpointByUrl", params).thenAccept(remember(file -> line, _))
    else
      wanted.remove(file -> line)
      forget(file -> line)
  def condition(file: Path, line: Int, text: Option[String]): Unit =
    text.fold(conditions.remove((file, line)))(conditions.put((file, line), _))
    // A breakpoint of V8 keeps its condition, so it is set anew.
    point(file, line, on = false)
    point(file, line, on = true)

  /** Node.js itself catches what a module throws, so "uncaught" alone would miss it. Errors inside of packages are let
    * through.
    */
  def stopAtErrors(on: Boolean): Unit =
    ask("Debugger.setPauseOnExceptions", obj("state" -> (if on then "all" else "none")))
  def resume(): Unit = ask("Debugger.resume")
  def pause(): Unit = ask("Debugger.pause")
  def over(): Unit = ask("Debugger.stepOver")
  def into(): Unit = ask("Debugger.stepInto")
  def out(): Unit = ask("Debugger.stepOut")
  def alive: Boolean = process.isAlive
  def stop(): Unit =
    closing = true
    val all = process.descendants().iterator.asScala.toVector :+ process.toHandle
    all.foreach(_.destroy())
    CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() =>
      all.filter(_.isAlive).foreach(_.destroyForcibly())
    )

  private def show(name: String, value: JsonObject): DebugValue =
    val kind = value.word("type").getOrElse("")
    val text = kind match
      case "string"    => "\"" + value.word("value").getOrElse("") + "\""
      case "undefined" => "undefined"
      case "function"  => "ƒ " + value.word("description").getOrElse("").linesIterator.take(1).mkString.replaceAll(
          "\\s+",
          " "
        ).replaceAll("\\s+([,)])", "$1").stripPrefix("function ").stripSuffix("{").trim.take(80)
      case _ => value.word("description").orElse(value.word("value")).getOrElse(value.word("subtype").getOrElse(kind))
    DebugValue(name, text.take(2000), value.word("objectId").filter(_ => kind == "object"))
  def values(id: String): CompletableFuture[Vector[DebugValue]] =
    ask("Runtime.getProperties", obj("objectId" -> id, "ownProperties" -> true)).thenApply { found =>
      found.items("result").flatMap(_.objects).filter(_.word("enumerable").contains("true")).flatMap(item =>
        item.child("value").map(show(item.word("name").getOrElse(""), _))
      ).take(300)
    }.exceptionally(_ => Vector.empty)
  def evaluate(frame: Option[String], text: String): CompletableFuture[DebugValue] =
    val params = obj("expression" -> text)
    frame.foreach(params.addProperty("callFrameId", _))
    ask(if frame.isEmpty then "Runtime.evaluate" else "Debugger.evaluateOnCallFrame", params).thenApply { found =>
      found.child("exceptionDetails").flatMap(_.child("exception")) match
        case Some(error) =>
          DebugValue(text, error.word("description").getOrElse("Error").linesIterator.take(1).mkString, None)
        case None => found.child("result").fold(DebugValue(text, "", None))(show(text, _))
    }.exceptionally(error => DebugValue(text, "No answer", None))

object NodeDebug:
  /** The browsers that speak this protocol, where each system installs them. */
  def browser: Option[String] =
    val places =
      if PlatformTools.mac then
        Vector("Google Chrome", "Microsoft Edge", "Chromium", "Brave Browser").map(name =>
          s"/Applications/$name.app/Contents/MacOS/$name"
        )
      else if PlatformTools.windows then
        Vector("ProgramFiles", "ProgramFiles(x86)", "LocalAppData").flatMap(sys.env.get).flatMap(at =>
          Vector(at + "\\Google\\Chrome\\Application\\chrome.exe", at + "\\Microsoft\\Edge\\Application\\msedge.exe")
        )
      else Vector.empty
    places.find(path => java.nio.file.Files.isExecutable(java.nio.file.Paths.get(path)))
      .orElse(Vector(
        "google-chrome",
        "chromium",
        "chromium-browser",
        "microsoft-edge"
      ).iterator.flatMap(PlatformTools.locate).nextOption())

  /** Which file of the project a server gives out at this address: the folder itself or its usual folders for pages. */
  def served(root: Path, url: String): Option[Path] =
    Try(URI.create(url).getPath).toOption.flatMap(Option(_)).map(_.stripPrefix("/")).filter(_.nonEmpty).flatMap {
      local =>
        Vector("", "public", "static", "dist", "src", "www").iterator.map(folder =>
          root.resolve(folder).resolve(local).normalize
        )
          .find(file => file.startsWith(root) && java.nio.file.Files.isRegularFile(file))
    }

  /** The addresses under which a server may give out this file. */
  def pageAddress(root: Path, file: Path): String =
    val parts = Try(
      root.relativize(file)
    ).toOption.fold(Vector(file.getFileName.toString))(_.iterator.asScala.map(_.toString).toVector)
    val names = if parts.size > 1 && Set("public", "static", "dist", "src", "www")(parts.head) then
      Vector(parts.tail, parts)
    else Vector(parts)
    "^https?://[^/]+/(?:" + names.map(name =>
      java.util.regex.Pattern.compile("[.*+?^${}()|\\[\\]\\\\]").matcher(name.mkString("/")).replaceAll("\\\\$0")
    ).mkString("|") + ")(?:[?#].*)?$"

  /** A pattern for the address of a file. Versions of Node.js differ in which signs they write as %5B and which as they
    * are.
    */
  def address(file: Path): String =
    val path = file.toString.replace('\\', '/')
    val signs = path.codePoints.toArray.toVector.map(code => String(Character.toChars(code))).zipWithIndex.map {
      (sign, index) =>
        if sign.matches("[A-Za-z]") && index == 0 && path.startsWith(":", 1) then
          s"[${sign.toLowerCase}${sign.toUpperCase}]"
        else if sign.matches("[A-Za-z0-9/_:-]") then sign
        else
          val coded = sign.getBytes("UTF-8").map(byte => f"%%${byte & 0xff}%02X").mkString
          if sign.head > 127 then coded else s"(?:\\x${f"${sign.head.toInt}%02x"}|$coded)"
    }
    "^file://" + (if path.startsWith("/") then "" else "/") +
      signs.mkString.stripPrefix(if path.startsWith("//") then "//" else "") + "$"

  /** `node --watch src/index.js --port 1` can be debugged; its own switches for watching and tests are left out. */
  def script(command: String): Option[Vector[String]] =
    Try(Service.arguments(command)).toOption.map(_.toVector).collect {
      case "node" +: rest if rest.nonEmpty && !rest.exists(part => Set("&&", "||", "|", ";", "&", "--test")(part)) =>
        rest.filterNot(part => part.startsWith("--watch") || part.startsWith("--inspect"))
    }.filter(_.exists(!_.startsWith("-")))
