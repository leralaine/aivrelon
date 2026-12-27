package forge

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

/** Runs a program under Node.js and holds it where the user wants. Speaks the protocol of the V8 inspector, only on this computer. */
final class NodeDebug(arguments: Vector[String], folder: Path, points: Map[Path, Set[Int]], atErrors: Boolean, event: DebugEvent => Unit, initial: Map[Path, Map[Int, String]] = Map.empty) extends Debugger:
  private val process =
    val node = PlatformTools.program("node").getOrElse(throw IllegalArgumentException("Node.js was not found"))
    val builder = ProcessBuilder((Vector(node, "--inspect-brk=127.0.0.1:0") ++ arguments)*).directory(folder.toFile)
    PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    builder.environment().put("NO_COLOR", "1")
    builder.start()
  process.getOutputStream.close()
  private val answers = Answers()
  private val scripts = ConcurrentHashMap[String, String]()
  /** Breakpoints that the program knows, by file and line. */
  private val known = ConcurrentHashMap[(Path, Int), String]()
  private val socket = CompletableFuture[WebSocket]()
  @volatile private var started = false
  @volatile private var closing = false
  private val sending = Object()
  private var last: CompletableFuture[?] = CompletableFuture.completedFuture(())

  private def read(stream: java.io.InputStream, error: Boolean): Thread = Thread.ofPlatform().daemon().name("node-debug").start(() =>
    scala.util.Using.resource(java.io.BufferedReader(java.io.InputStreamReader(stream, "UTF-8"))) { reader =>
      Lines.of(reader).foreach { line =>
        if error && line.startsWith("Debugger listening on ws://") then connect(line.stripPrefix("Debugger listening on ").trim)
        else if error && (line.startsWith("Debugger attached") || line.startsWith("For help, see: https://nodejs.org") || line.startsWith("Debugger ending on") || line.startsWith("Waiting for the debugger to disconnect")) then
          // It waits for us to leave before it ends.
          if line.startsWith("Waiting") then socket.thenAccept(_.abort())
        else event(DebugEvent.Output(line))
      }
    })
  private val readers = Vector(read(process.getInputStream, false), read(process.getErrorStream, true))
  Thread.ofPlatform().daemon().name("node-debug-end").start(() =>
    val exit = process.waitFor()
    readers.foreach(_.join(2000))
    answers.stop()
    client.close()
    event(DebugEvent.Ended(exit)))

  private lazy val client = HttpClient.newHttpClient()
  private def connect(address: String): Unit =
    client.newWebSocketBuilder().buildAsync(URI.create(address), new WebSocket.Listener:
      private val text = StringBuilder()
      override def onText(web: WebSocket, part: CharSequence, last: Boolean): CompletionStage[?] =
        text ++= part.toString
        if last then
          val whole = text.toString
          text.clear()
          Try(JsonParser.parseString(whole).getAsJsonObject).foreach(message => Try(receive(message)))
        web.request(1)
        null)
      .whenComplete((web, error) => if error != null then { event(DebugEvent.Output("The debugger cannot connect: " + error.getMessage)); stop() } else
        socket.complete(web)
        ask("Runtime.enable")
        ask("Debugger.enable")
        // A pause at every step inside of Node.js itself helps nobody.
        ask("Debugger.setBlackboxPatterns", obj("patterns" -> Vector("^node:")))
        stopAtErrors(atErrors)
        points.foreach((file, lines) => lines.foreach(point(file, _, on = true)))
        ask("Runtime.runIfWaitingForDebugger"))
  private def ask(method: String, params: JsonObject = JsonObject()): CompletableFuture[JsonObject] =
    val (id, answer) = answers.next()
    val message = obj("id" -> id, "method" -> method, "params" -> params).toString
    // The socket takes one message after the other.
    sending.synchronized { last = last.handle((_, _) => ()).thenCompose(_ => socket).thenCompose(web => web.sendText(message, true)) }
    answer.thenApply(found => found.child("result").getOrElse(JsonObject()))
  private def path(url: String): Option[Path] = if url.startsWith("file:") then Try(Path.of(URI.create(url))).toOption else None

  private def receive(message: JsonObject): Unit = message.count("id") match
    case Some(id) => answers.give(id, message)
    case None =>
      val params = message.child("params").getOrElse(JsonObject())
      message.word("method") match
        case Some("Debugger.scriptParsed") => for id <- params.word("scriptId"); url <- params.word("url") do scripts.put(id, url)
        case Some("Debugger.resumed") => event(DebugEvent.Running)
        case Some("Debugger.paused") =>
          val reason = params.word("reason").getOrElse("")
          // The first stop is only there to set the breakpoints in time.
          if !started && reason == "Break on start" && params.items("hitBreakpoints").isEmpty then
            started = true
            ask("Debugger.resume")
          else
            started = true
            val frames = params.items("callFrames").flatMap(_.objects).map { frame =>
              val at = frame.child("location")
              val url = at.flatMap(_.word("scriptId")).flatMap(id => Option(scripts.get(id))).orElse(frame.word("url")).getOrElse("")
              val scopes = frame.items("scopeChain").flatMap(_.objects).filter(scope => Set("local", "block", "closure", "catch", "module", "script")(scope.word("type").getOrElse(""))).flatMap(scope =>
                scope.child("object").flatMap(_.word("objectId")).map(id => scope.word("type").getOrElse("").capitalize + scope.word("name").filter(_.nonEmpty).fold("")(" · " + _) -> id))
              DebugFrame(frame.word("callFrameId").getOrElse(""), frame.word("functionName").filter(_.nonEmpty).getOrElse("(top level)"), path(url), at.flatMap(_.count("lineNumber")).getOrElse(0), scopes)
            }
            val failure = reason == "exception" || reason == "promiseRejection"
            val own = frames.headOption.flatMap(_.file).exists(file => !file.toString.replace('\\', '/').contains("/node_modules/"))
            val why = if failure then params.child("data").flatMap(_.word("description")).getOrElse("").linesIterator.nextOption().filter(_.nonEmpty).getOrElse("Error") else ""
            if failure && !own && !params.child("data").flatMap(_.word("uncaught")).contains("true") then ask("Debugger.resume")
            else event(DebugEvent.Paused(frames.filter(_.file.nonEmpty) match { case Vector() => frames; case known => known }, why))
        case _ => ()

  private val conditions = java.util.concurrent.ConcurrentHashMap[(Path, Int), String]()
  initial.foreach((file, lines) => lines.foreach((line, text) => conditions.put((file, line), text)))
  def point(file: Path, line: Int, on: Boolean): Unit =
    if on then
      val params = obj("lineNumber" -> line, "urlRegex" -> NodeDebug.address(file))
      Option(conditions.get((file, line))).foreach(params.addProperty("condition", _))
      ask("Debugger.setBreakpointByUrl", params).thenAccept(found => found.word("breakpointId").foreach(known.put((file, line), _)))
    else Option(known.remove((file, line))).foreach(id => ask("Debugger.removeBreakpoint", obj("breakpointId" -> id)))
  def condition(file: Path, line: Int, text: Option[String]): Unit =
    text.fold(conditions.remove((file, line)))(conditions.put((file, line), _))
    // A breakpoint of V8 keeps its condition, so it is set anew.
    point(file, line, on = false)
    point(file, line, on = true)
  /** Node.js itself catches what a module throws, so "uncaught" alone would miss it. Errors inside of packages are let through. */
  def stopAtErrors(on: Boolean): Unit = ask("Debugger.setPauseOnExceptions", obj("state" -> (if on then "all" else "none")))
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
    CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() => all.filter(_.isAlive).foreach(_.destroyForcibly()))

  private def show(name: String, value: JsonObject): DebugValue =
    val kind = value.word("type").getOrElse("")
    val text = kind match
      case "string" => "\"" + value.word("value").getOrElse("") + "\""
      case "undefined" => "undefined"
      case "function" => "ƒ " + value.word("description").getOrElse("").linesIterator.take(1).mkString.replaceAll("\\s+", " ").replaceAll("\\s+([,)])", "$1").stripPrefix("function ").stripSuffix("{").trim.take(80)
      case _ => value.word("description").orElse(value.word("value")).getOrElse(value.word("subtype").getOrElse(kind))
    DebugValue(name, text.take(2000), value.word("objectId").filter(_ => kind == "object"))
  def values(id: String): CompletableFuture[Vector[DebugValue]] = ask("Runtime.getProperties", obj("objectId" -> id, "ownProperties" -> true)).thenApply { found =>
    found.items("result").flatMap(_.objects).filter(_.word("enumerable").contains("true")).flatMap(item => item.child("value").map(show(item.word("name").getOrElse(""), _))).take(300)
  }.exceptionally(_ => Vector.empty)
  def evaluate(frame: Option[String], text: String): CompletableFuture[DebugValue] =
    val params = obj("expression" -> text)
    frame.foreach(params.addProperty("callFrameId", _))
    ask(if frame.isEmpty then "Runtime.evaluate" else "Debugger.evaluateOnCallFrame", params).thenApply { found =>
      found.child("exceptionDetails").flatMap(_.child("exception")) match
        case Some(error) => DebugValue(text, error.word("description").getOrElse("Error").linesIterator.take(1).mkString, None)
        case None => found.child("result").fold(DebugValue(text, "", None))(show(text, _))
    }.exceptionally(error => DebugValue(text, "No answer", None))

object NodeDebug:
  /** A pattern for the address of a file. Versions of Node.js differ in which signs they write as %5B and which as they are. */
  def address(file: Path): String =
    val path = file.toString.replace('\\', '/')
    val signs = path.codePoints.toArray.toVector.map(code => String(Character.toChars(code))).zipWithIndex.map { (sign, index) =>
      if sign.matches("[A-Za-z]") && index == 0 && path.startsWith(":", 1) then s"[${sign.toLowerCase}${sign.toUpperCase}]"
      else if sign.matches("[A-Za-z0-9/_:-]") then sign
      else
        val coded = sign.getBytes("UTF-8").map(byte => f"%%${byte & 0xff}%02X").mkString
        if sign.head > 127 then coded else s"(?:\\x${f"${sign.head.toInt}%02x"}|$coded)"
    }
    "^file://" + (if path.startsWith("/") then "" else "/") + signs.mkString.stripPrefix(if path.startsWith("//") then "//" else "") + "$"
  /** `node --watch src/index.js --port 1` can be debugged; its own switches for watching and tests are left out. */
  def script(command: String): Option[Vector[String]] = Try(Service.arguments(command)).toOption.map(_.toVector).collect {
    case "node" +: rest if rest.nonEmpty && !rest.exists(part => Set("&&", "||", "|", ";", "&", "--test")(part)) => rest.filterNot(part => part.startsWith("--watch") || part.startsWith("--inspect"))
  }.filter(_.exists(!_.startsWith("-")))
