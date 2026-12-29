package forge

import com.google.gson.{JsonObject, JsonParser}
import java.net.{InetAddress, ServerSocket}
import java.nio.file.{Files, Path}
import java.util.concurrent.{CompletableFuture, TimeUnit}
import scala.jdk.CollectionConverters.*
import scala.util.Try
import CodeServer.{count, items, obj, objects, word}

/** What Python is asked to run: a file as a script, or a module of a package by its name. */
case class PythonProgram(
  python: String,
  folder: Path,
  mode: String,
  target: String,
  arguments: Vector[String] = Vector.empty
):
  def title: String = if mode == "module" then
    (if target == "uvicorn" then arguments.headOption.getOrElse(target) else target
  )
  else Path.of(target).getFileName.toString

object PythonProgram:
  /** A file inside a package runs as a module from the folder above the package, so that its imports are found. A
    * FastAPI application that does not start itself is started by uvicorn.
    */
  def of(file: Path, code: String, root: Path): PythonProgram =
    val home = Iterator.iterate(file.getParent)(_.getParent).takeWhile(at => at != null && at.startsWith(root)).find(
      at => Files.isDirectory(at.resolve(".venv"))
    ).getOrElse(root)
    var top = file.getParent
    var parts = Vector(file.getFileName.toString.stripSuffix(".py"))
    while top != home && top.startsWith(home) && Files.isRegularFile(top.resolve("__init__.py")) do
      parts = top.getFileName.toString +: parts
      top = top.getParent
    val module = parts.filterNot(_ == "__init__").mkString(".")
    val python = PythonHome.of(home)
    // Also `app: FastAPI = FastAPI(` and `app = fastapi.FastAPI(`.
    val application =
      "(?m)^(\\w+)\\s*(?::\\s*[\\w.]+\\s*)?=\\s*(?:fastapi\\.)?FastAPI\\(".r.findFirstMatchIn(code).map(_.group(1))
    // Only the usual condition counts, not the word in a comment or a text.
    val startsItself = "(?m)^if\\s+__name__\\s*==\\s*[\"']__main__[\"']".r.findFirstIn(code).nonEmpty
    val test = file.getFileName.toString.matches("test_.*\\.py|.*_test\\.py") && !startsItself
    if test then PythonProgram(python, home, "module", "pytest", Vector(file.toString, "-s"))
    else if application.nonEmpty && !startsItself then
      PythonProgram(
        python,
        top,
        "module",
        "uvicorn",
        Vector(module + ":" + application.get, "--host", "127.0.0.1", "--port", "8000")
      )
    else if parts.size > 1 then PythonProgram(python, top, "module", module)
    else PythonProgram(python, home, "script", file.toString)

/** Runs a Python program under the debugger of `pydebug.py` and holds it where the user wants. */
final class PythonDebug(
  program: PythonProgram,
  root: Path,
  points: Map[Path, Set[Int]],
  atErrors: Boolean,
  event: DebugEvent => Unit,
  initial: Map[Path, Map[Int, String]] = Map.empty
) extends Debugger:
  private val script =
    val file = Files.createTempFile("aivrelon-pydebug-", ".py")
    file.toFile.deleteOnExit()
    scala.util.Using.resource(getClass.getResourceAsStream("/pydebug.py"))(Files.copy(
      _,
      file,
      java.nio.file.StandardCopyOption.REPLACE_EXISTING
    ))
    file
  private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
  private val token = java.util.UUID.randomUUID().toString
  private val answers = Answers()
  private val wanted = scala.collection.mutable.Map.from(points)
  private val conditions = scala.collection.mutable.Map.from(initial)

  /** Python says real paths; the editor knows the files by these. */
  private val known = java.util.concurrent.ConcurrentHashMap[String, Path]()
  @volatile private var errors = atErrors
  @volatile private var ignored = Set.empty[String]

  /** One line of talk for each process of the program. */
  private var processes = Vector.empty[java.io.Writer]

  /** The process that stands, and those that stopped while it did. Guarded by `this`. */
  private var standing = Option.empty[java.io.Writer]
  private var waiting = Vector.empty[(java.io.Writer, DebugEvent.Paused)]
  private val process =
    val tool = if program.python.contains('/') || program.python.contains('\\') then program.python
    else PlatformTools.program(program.python).getOrElse(throw IllegalArgumentException("Python was not found"))
    val builder = ProcessBuilder((Vector(
      tool,
      "-u",
      script.toString,
      server.getLocalPort.toString,
      root.toString,
      program.mode,
      program.target
    ) ++ program.arguments)*)
      .directory(program.folder.toFile).redirectErrorStream(true)
    PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    builder.environment().put("PYTHONIOENCODING", "utf-8")
    builder.environment().put("AIVRELON_DEBUG", token)
    try builder.start()
    catch
      case error: Exception =>
        server.close()
        throw error
  process.getOutputStream.close()

  private val reader = Thread.ofPlatform().daemon().name("python-debug-output").start(() =>
    scala.util.Using.resource(java.io.BufferedReader(java.io.InputStreamReader(process.getInputStream, "UTF-8"))) {
      lines =>
        Lines.of(lines).foreach(line => event(DebugEvent.Output(line)))
    }
  )

  Thread.ofPlatform().daemon().name("python-debug").start(() =>
    try
      server.setSoTimeout(30000)
      while true do
        val socket = server.accept()
        // The first one has to come soon; children may start at any time.
        server.setSoTimeout(0)
        Thread.ofVirtual().start(() =>
          Problems.ignore("A program that closes its connection ends its session")(talk(socket))
        )
    catch
      case _: java.net.SocketTimeoutException =>
        event(DebugEvent.Output("The program did not connect to the debugger within 30 seconds"))
      // The server is closed when the session ends, and waiting for the next process stops this way.
      case error: java.io.IOException => if !server.isClosed then Problems.note("Python debugger", error)
    finally Problems.ignore("The listener of a debugger that ended is closed with it")(server.close())
  )

  private def talk(socket: java.net.Socket): Unit =
    val lines = java.io.BufferedReader(java.io.InputStreamReader(socket.getInputStream, "UTF-8"))
    // The messages of the script are bounded too: a value of the program may be huge.
    val messages = Lines.of(lines, 4 * 1024 * 1024)
    val hello = JsonParser.parseString(messages.nextOption().getOrElse("{}")).getAsJsonObject
    if !hello.word("token").contains(token) then socket.close()
    else
      val out = java.io.OutputStreamWriter(socket.getOutputStream, "UTF-8")
      synchronized {
        processes :+= out
        send(out, stopping)
        wanted.toVector.foreach((file, lines) => send(out, pointsOf(file, lines)))
        send(out, obj("cmd" -> "run"))
      }
      try messages.foreach(line => Try(receive(out, JsonParser.parseString(line).getAsJsonObject)))
      finally
        socket.close()
        gone(out)

  /** A process ended, or went on: the next one that stands is shown. */
  private def gone(out: java.io.Writer): Unit = synchronized {
    processes = processes.filterNot(_ eq out)
    waiting = waiting.filterNot(_._1 eq out)
    if standing.exists(_ eq out) then released()
  }
  private def released(): Unit =
    standing = None
    event(DebugEvent.Running)
    waiting.headOption.foreach { (out, paused) =>
      waiting = waiting.tail
      standing = Some(out)
      event(paused)
    }

  Thread.ofPlatform().daemon().name("python-debug-end").start(() =>
    val exit = process.waitFor()
    reader.join(2000)
    answers.stop()
    Problems.ignore("The listener of a debugger that ended is closed with it")(server.close())
    Problems.ignore("A temporary file that stays is emptied by the system")(Files.deleteIfExists(script))
    event(DebugEvent.Ended(exit))
  )

  private def send(out: java.io.Writer, message: JsonObject): Unit = synchronized {
    Problems.ignore("A message to a program that has ended is not needed") {
      out.write(message.toString + "\n"); out.flush()
    }
    ()
  }
  private def everyone(message: JsonObject): Unit = synchronized(processes.foreach(send(_, message)))

  /** To the process that stands. */
  private def send(message: JsonObject): Unit = synchronized(standing.foreach(send(_, message)))
  private def stopping: JsonObject =
    val message = obj("cmd" -> "errors", "on" -> errors)
    message.add("ignore", com.google.gson.Gson().toJsonTree(ignored.asJava))
    message

  private def real(file: Path): String =
    val path = Try(file.toRealPath()).getOrElse(file).toString
    known.put(path, file)
    path

  private def sendPoints(file: Path, lines: Set[Int]): Unit = everyone(pointsOf(file, lines))
  private def pointsOf(file: Path, lines: Set[Int]): JsonObject =
    val texts = JsonObject()
    synchronized(conditions.getOrElse(file, Map.empty)).foreach((line, text) =>
      texts.addProperty((line + 1).toString, text)
    )
    obj(
      "cmd" -> "points",
      "file" -> real(file),
      "lines" -> com.google.gson.Gson().toJsonTree(lines.map(line => Integer.valueOf(line + 1)).asJava),
      "conditions" -> texts
    )

  private def value(found: JsonObject): DebugValue =
    DebugValue(found.word("name").getOrElse(""), found.word("value").getOrElse(""), found.word("more"))

  private def receive(from: java.io.Writer, message: JsonObject): Unit = message.word("event") match
    case Some("running") => synchronized(if standing.exists(_ eq from) then released())
    case Some("answer")  => message.count("req").foreach(answers.give(_, message))
    case Some("paused")  =>
      val frames = message.items("frames").flatMap(_.objects).map { frame =>
        val scopes = Option(frame.getAsJsonArray("scopes")).toVector.flatMap(_.asScala.map(_.getAsJsonArray).map(pair =>
          pair.get(0).getAsString -> pair.get(1).getAsString
        ))
        val file = frame.word("file").map(path => Option(known.get(path)).getOrElse(Path.of(path)))
        DebugFrame(
          frame.word("id").getOrElse(""),
          frame.word("name").getOrElse(""),
          file,
          frame.count("line").getOrElse(1) - 1,
          scopes
        )
      }
      val paused: DebugEvent.Paused = DebugEvent.Paused(frames, message.word("reason").getOrElse(""))
      synchronized {
        if standing.isEmpty then
          standing = Some(from)
          event(paused)
        else waiting :+= ((from, paused))
      }
    case _ => ()

  private def ask(message: JsonObject): CompletableFuture[Vector[DebugValue]] =
    val (id, answer) = answers.next()
    message.addProperty("req", id)
    send(message)
    answer.thenApply(found => found.items("values").flatMap(_.objects).map(value))

  def point(file: Path, line: Int, on: Boolean): Unit =
    val lines = synchronized {
      val before = wanted.getOrElse(file, Set.empty)
      val now = if on then before + line else before - line
      wanted(file) = now
      now
    }
    sendPoints(file, lines)
  def condition(file: Path, line: Int, text: Option[String]): Unit =
    val lines = synchronized {
      val now = conditions.getOrElse(file, Map.empty)
      conditions(file) = text.fold(now - line)(now.updated(line, _))
      wanted.getOrElse(file, Set.empty)
    }
    sendPoints(file, lines)
  def stopAtErrors(on: Boolean): Unit =
    errors = on
    everyone(stopping)
  override def ignoreErrors(names: Set[String]): Unit =
    ignored = names
    everyone(stopping)
  def resume(): Unit = send(obj("cmd" -> "resume"))
  def pause(): Unit = everyone(obj("cmd" -> "pause"))
  def over(): Unit = send(obj("cmd" -> "over"))
  def into(): Unit = send(obj("cmd" -> "into"))
  def out(): Unit = send(obj("cmd" -> "out"))
  def values(id: String): CompletableFuture[Vector[DebugValue]] =
    ask(obj("cmd" -> "values", "id" -> id)).exceptionally(_ => Vector.empty)
  def evaluate(frame: Option[String], text: String): CompletableFuture[DebugValue] =
    val message = obj("cmd" -> "evaluate", "text" -> text)
    frame.foreach(message.addProperty("frame", _))
    // While the program runs there is nothing to ask.
    if frame.isEmpty then CompletableFuture.completedFuture(DebugValue(text, "Stop at a line first", None))
    else
      ask(message).thenApply(_.headOption.getOrElse(DebugValue(text, "No answer", None))).exceptionally(_ =>
        DebugValue(text, "No answer", None)
      )
  def stop(): Unit =
    val all = process.descendants().iterator.asScala.toVector :+ process.toHandle
    all.foreach(_.destroy())
    CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() =>
      all.filter(_.isAlive).foreach(_.destroyForcibly())
    )
