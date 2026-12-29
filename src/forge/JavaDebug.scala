package forge

import com.sun.jdi.*
import com.sun.jdi.event.*
import com.sun.jdi.request.{ClassPrepareRequest, EventRequest, ExceptionRequest, StepRequest}
import java.nio.file.{Files, Path}
import java.util.concurrent.{CompletableFuture, Executors, TimeUnit}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Builds a program of Java or Kotlin, starts it on this computer and holds it where the user wants. Speaks JDWP
  * through the debugging library of the JDK. `sources` are the files of the project: they give the places of the calls.
  */
final class JavaDebug(
  program: JavaProgram,
  sources: Vector[Path],
  points: Map[Path, Set[Int]],
  atErrors: Boolean,
  event: DebugEvent => Unit,
  initial: Map[Path, Map[Int, String]] = Map.empty
) extends Debugger:
  @volatile private var process = Option.empty[Process]
  @volatile private var machine = Option.empty[VirtualMachine]
  @volatile private var stopped = false
  // Everything below is touched by this one thread only.
  private val work = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("java-debug-work").factory())
  private val wanted = mutable.Map.from(points)
  private val requests = mutable.Map.empty[(Path, Int), Vector[EventRequest]]
  private val watched = mutable.Set.empty[String]
  private var errors = atErrors
  private var exceptions = Option.empty[ExceptionRequest]
  private var held = Option.empty[ThreadReference]
  private val opened = mutable.Map.empty[String, () => Vector[DebugValue]]

  private val packages = mutable.Map.empty[Path, String]
  private def packageOf(file: Path): String = packages.getOrElseUpdate(
    file,
    Try("(?m)^\\s*package\\s+([\\w.]+)".r.findFirstMatchIn(Files.readString(file)).fold("")(_.group(1))).getOrElse("")
  )

  private def fileOf(location: Location): Option[Path] = Try {
    val (name, kind) = (location.sourceName(), location.declaringType().name())
    val inside = kind.substring(0, kind.lastIndexOf('.').max(0))
    val named = sources.filter(_.getFileName.toString == name)
    named.find(packageOf(_) == inside).orElse(Option.when(named.size == 1)(named.head))
  }.getOrElse(None)

  Thread.ofPlatform().daemon().name("java-debug").start(() => run())

  private def say(text: String): Unit = event(DebugEvent.Output(text))

  private def read(stream: java.io.InputStream): Thread = Thread.ofPlatform().daemon().start(() =>
    scala.util.Using.resource(java.io.BufferedReader(java.io.InputStreamReader(stream, "UTF-8"))) { reader =>
      Lines.of(reader).filterNot(line => line.startsWith("Listening for transport")).foreach(say)
    }
  )

  private def start(command: Vector[String]): Process =
    val tool = if command.head.contains('/') || command.head.contains('\\') then command.head
    else PlatformTools.program(command.head).getOrElse(throw IllegalArgumentException(command.head + " was not found"))
    val builder = ProcessBuilder((tool +: command.tail)*).directory(program.folder.toFile).redirectErrorStream(true)
    PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    val started = builder.start()
    process = Some(started)
    if stopped then started.destroy()
    started

  private def run(): Unit =
    var exit = 1
    try
      val failed = program.build.iterator.map { command =>
        say("› " + command.head.split("[/\\\\]").last + " …")
        val build = start(command)
        val output = read(build.getInputStream)
        val code = build.waitFor()
        output.join(2000)
        code
      }.find(_ != 0)
      failed match
        case Some(code)      => exit = code; say("The program did not build")
        case None if stopped => ()
        case None            => exit = debug()
    catch case error: Exception => say("The debugger cannot start: " + Problems.text(error))
    finally
      machine = None
      work.shutdown()
      event(DebugEvent.Ended(exit))

  private def debug(): Int =
    val connector =
      Bootstrap.virtualMachineManager().listeningConnectors().asScala.find(_.transport().name() == "dt_socket")
        .getOrElse(throw IllegalStateException("This Java has no debugger"))
    val arguments = connector.defaultArguments()
    // Only this computer may connect.
    arguments.get("localAddress").setValue("127.0.0.1")
    arguments.get("timeout").setValue("30000")
    val address = connector.startListening(arguments)
    try
      val port = address.substring(address.lastIndexOf(':') + 1)
      val running = start(Vector(
        "java",
        s"-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:$port",
        "-Dstdout.encoding=UTF-8",
        "-Dstderr.encoding=UTF-8",
        "-cp",
        program.classpath(),
        program.main
      ))
      running.getOutputStream.close()
      val output = read(running.getInputStream)
      // A program that dies before it connects must not leave us waiting.
      val accepted =
        CompletableFuture.supplyAsync(() => connector.accept(arguments), r => Thread.ofPlatform().daemon().start(r))
      // Whichever comes first; a failure to accept is read below.
      Problems.ignore("The program ended before the debugger came")(CompletableFuture.anyOf(
        accepted,
        running.onExit()
      ).join())
      val vm = Try(accepted.get(if running.isAlive then 30 else 2, TimeUnit.SECONDS)).getOrElse {
        running.waitFor(5, TimeUnit.SECONDS)
        output.join(2000)
        throw IllegalStateException("The program ended before the debugger reached it")
      }
      machine = Some(vm)
      listen(vm)
      val exit = running.waitFor()
      output.join(2000)
      exit
    finally
      Problems.ignore("The listener of a debugger that ended is closed with it")(connector.stopListening(arguments))

  private def listen(vm: VirtualMachine): Unit =
    var alive = true
    while alive do
      try
        val set = vm.eventQueue().remove()
        // One thread decides, so a question of the window never meets an event half done.
        alive = work.submit(() => handle(vm, set)).get()
      catch
        case _: VMDisconnectedException | _: InterruptedException => alive = false
        case error: java.util.concurrent.ExecutionException if error.getCause.isInstanceOf[VMDisconnectedException] =>
          alive = false

  /** False when the program is gone. */
  private def handle(vm: VirtualMachine, set: EventSet): Boolean =
    var stay = false
    var alive = true
    set.asScala.foreach {
      case _: VMStartEvent =>
        wanted.keys.foreach(watch(vm, _))
        watchErrors(vm)
      case prepared: ClassPrepareEvent =>
        wanted.foreach((file, lines) => lines.foreach(put(vm, prepared.referenceType(), file, _)))
      case hit: BreakpointEvent =>
        if !stay then whether(hit).foreach(reason => stay = paused(vm, hit.thread(), reason))
      case step: StepEvent =>
        vm.eventRequestManager().deleteEventRequest(step.request())
        if !stay then stay = paused(vm, step.thread(), "")
      case thrown: ExceptionEvent =>
        // Libraries throw and catch errors all the time; only those of the project's own lines are worth a stop.
        if !stay && fileOf(thrown.location()).nonEmpty && !passed(thrown.exception().referenceType()) then
          val message = Try(thrown.exception().referenceType().fieldByName("detailMessage")).toOption.flatMap(field =>
            Option(thrown.exception().getValue(field))
          )
            .collect { case text: StringReference => ": " + text.value() }.getOrElse("")
          stay = paused(vm, thrown.thread(), thrown.exception().referenceType().name() + message)
      case _: VMDeathEvent | _: VMDisconnectEvent => alive = false
      case _                                      => ()
    }
    if alive && !stay then set.resume()
    alive

  @volatile private var ignored = Set.empty[String]
  override def ignoreErrors(names: Set[String]): Unit = ignored = names

  /** Named by the user, or a kind of one that is: a short name or a full one. */
  private def passed(kind: ReferenceType): Boolean =
    ignored.nonEmpty && Iterator.iterate(Option(kind)) {
      case Some(found: ClassType) => Option(found.superclass())
      case _                      => None
    }.takeWhile(_.nonEmpty).flatten.map(_.name()).exists(name =>
      ignored(name) || ignored(name.substring(name.lastIndexOf('.') + 1))
    )

  private val conditions = scala.collection.mutable.Map.from(initial)

  /** Why a breakpoint stops here: empty when it does, None when its condition does not hold. */
  private def whether(hit: BreakpointEvent): Option[String] =
    val text = fileOf(hit.location()).flatMap(conditions.get).flatMap(_.get(hit.location().lineNumber() - 1))
    text match
      case None            => Some("")
      case Some(condition) =>
        Condition.holds(
          condition,
          path => Try(read(hit.thread().frame(0), path)).toOption.map(show(path, _).value)
        ) match
          case Right(true)  => Some("")
          case Right(false) => None
          case Left(why)    => Some("Condition failed: " + why)

  def condition(file: Path, line: Int, text: Option[String]): Unit =
    ask(()) {
      val now = conditions.getOrElse(file, Map.empty)
      conditions(file) = text.fold(now - line)(now.updated(line, _))
    }

  private def watch(vm: VirtualMachine, file: Path): Unit =
    val name = file.getFileName.toString
    if !watched(name) then
      watched += name
      val request: ClassPrepareRequest = vm.eventRequestManager().createClassPrepareRequest()
      request.addSourceNameFilter(name)
      request.setSuspendPolicy(EventRequest.SUSPEND_ALL)
      request.enable()

  private def put(vm: VirtualMachine, kind: ReferenceType, file: Path, line: Int): Unit =
    Try(
      kind.locationsOfLine(line + 1).asScala.filter(location => fileOf(location).contains(file))
    ).foreach(_.headOption.foreach { location =>
      val request = vm.eventRequestManager().createBreakpointRequest(location)
      request.setSuspendPolicy(EventRequest.SUSPEND_ALL)
      request.enable()
      requests((file, line)) = requests.getOrElse((file, line), Vector.empty) :+ request
    })

  private def watchErrors(vm: VirtualMachine): Unit =
    exceptions.foreach(vm.eventRequestManager().deleteEventRequest)
    exceptions = None
    val request = vm.eventRequestManager().createExceptionRequest(null, errors, true)
    Vector("java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*").foreach(request.addClassExclusionFilter)
    request.setSuspendPolicy(EventRequest.SUSPEND_ALL)
    request.enable()
    exceptions = Some(request)

  private def paused(vm: VirtualMachine, thread: ThreadReference, reason: String): Boolean =
    val manager = vm.eventRequestManager()
    manager.deleteEventRequests(manager.stepRequests())
    held = Some(thread)
    opened.clear()
    val found = thread.frames().asScala.toVector.take(60)
    val calls = found.zipWithIndex.map { (frame, index) =>
      val location = frame.location()
      val kind = location.declaringType().name()
      val id = index.toString
      val locals = s"locals:$id"
      opened(locals) = () => variables(thread, index)
      val self = Option(frame.thisObject()).map { value =>
        opened(s"this:$id") = () => fields(value)
        "Object · this" -> s"this:$id"
      }
      DebugFrame(
        id,
        kind.substring(kind.lastIndexOf('.') + 1) + "." + location.method().name(),
        fileOf(location),
        location.lineNumber() - 1,
        Vector("Local" -> locals) ++ self
      )
    }
    // The calls of the project are what one looks for; without any, show all.
    event(DebugEvent.Paused(calls.filter(_.file.nonEmpty) match { case Vector() => calls; case own => own }, reason))
    true

  /** The frame is asked anew each time: its values are only good while the thread stands. */
  private def variables(thread: ThreadReference, index: Int): Vector[DebugValue] =
    val frame = thread.frame(index)
    Try(frame.visibleVariables().asScala.toVector).getOrElse(Vector.empty).map(variable =>
      show(variable.name(), frame.getValue(variable))
    )

  private val boxes =
    Set("Integer", "Long", "Double", "Float", "Boolean", "Character", "Short", "Byte").map("java.lang." + _)

  private def show(name: String, value: Value): DebugValue = value match
    case null                   => DebugValue(name, "null", None)
    case text: StringReference  => DebugValue(name, "\"" + text.value().take(2000) + "\"", None)
    case simple: PrimitiveValue => DebugValue(name, simple.toString, None)
    case array: ArrayReference  =>
      DebugValue(name, short(array) + s" · ${array.length()}", Some(keep(array, () => elements(array, array.length()))))
    case found: ObjectReference =>
      val kind = found.referenceType()
      def field(of: String) = found.getValue(kind.fieldByName(of))
      if boxes(kind.name()) then DebugValue(name, field("value").toString, None)
      else if kind.name() == "java.util.ArrayList" then
        val size = field("size").asInstanceOf[IntegerValue].value()
        DebugValue(
          name,
          s"ArrayList · $size",
          Some(keep(found, () => elements(field("elementData").asInstanceOf[ArrayReference], size)))
        )
      else DebugValue(name, short(found), Some(keep(found, () => fields(found))))
    case other => DebugValue(name, other.toString, None)

  private def short(value: ObjectReference): String =
    val name = value.referenceType().name()
    name.substring(name.lastIndexOf('.') + 1)

  private def keep(value: ObjectReference, open: () => Vector[DebugValue]): String =
    val id = "object:" + value.uniqueID()
    opened(id) = open
    id

  private def elements(array: ArrayReference, size: Int): Vector[DebugValue] =
    if size == 0 then Vector.empty
    else array.getValues(0, size.min(100)).asScala.toVector.zipWithIndex.map((value, index) => show(s"[$index]", value))

  private def fields(value: ObjectReference): Vector[DebugValue] =
    value.referenceType().allFields().asScala.toVector.filterNot(_.isStatic).take(200).map(field =>
      show(field.name(), value.getValue(field))
    )

  private def ask[A](otherwise: A)(body: => A): CompletableFuture[A] =
    if work.isShutdown then CompletableFuture.completedFuture(otherwise)
    else CompletableFuture.supplyAsync(() => Try(body).getOrElse(otherwise), work)
  private def later(body: VirtualMachine => Unit): Unit = machine.foreach(vm => ask(())(body(vm)))

  def values(id: String): CompletableFuture[Vector[DebugValue]] =
    ask(Vector.empty[DebugValue])(opened.get(id).fold(Vector.empty)(_()))

  private def read(at: StackFrame, text: String): Value =
    val parts = "[\\w$]+|\\[\\d+\\]".r.findAllIn(text).toVector
    require(parts.nonEmpty && parts.mkString(".").replace(".[", "[") == text.replace(" ", ""))
    def member(of: ObjectReference, name: String): Value = of match
      case array: ArrayReference if name == "length" => of.virtualMachine().mirrorOf(array.length())
      case _                                         => of.getValue(Option(of.referenceType().fieldByName(name)).get)
    val first = parts.head match
      case "this" => at.thisObject()
      case name   => Option(Try(at.visibleVariableByName(name)).getOrElse(null)).map(at.getValue(_)).getOrElse {
          Option(at.thisObject()).filter(_.referenceType().fieldByName(name) != null).map(member(_, name))
            .getOrElse { val kind = at.location().declaringType(); kind.getValue(Option(kind.fieldByName(name)).get) }
        }
    parts.tail.foldLeft(first: Value) { (value, part) =>
      if part.startsWith("[") then
        val index = part.drop(1).dropRight(1).toInt
        value match
          case array: ArrayReference => array.getValue(index)
          case list: ObjectReference => member(list, "elementData").asInstanceOf[ArrayReference].getValue(index)
      else member(value.asInstanceOf[ObjectReference], part)
    }

  private val assignment = "(?s)\\s*([\\w$.\\[\\]]+)\\s*=(?!=)\\s*(.+?)\\s*;?\\s*".r

  /** The value that a text stands for, to be put where `wanted` is declared. */
  private def made(vm: VirtualMachine, at: StackFrame, wanted: String, text: String): Value =
    def number = text.replace("_", "")
    if text == "null" then null
    else
      wanted match
        case "boolean" if text == "true" || text == "false" => vm.mirrorOf(text == "true")
        case "byte"                                         => vm.mirrorOf(number.toByte)
        case "short"                                        => vm.mirrorOf(number.toShort)
        case "int"                                          => vm.mirrorOf(number.toInt)
        case "long"   => vm.mirrorOf(number.stripSuffix("L").stripSuffix("l").toLong)
        case "float"  => vm.mirrorOf(number.toFloat)
        case "double" => vm.mirrorOf(number.toDouble)
        case "char" if text.length == 3 && text.startsWith("'") && text.endsWith("'") => vm.mirrorOf(text.charAt(1))
        case _ if text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")    =>
          vm.mirrorOf(text.substring(1, text.length - 1))
        // Another value of the program.
        case _ => read(at, text)

  /** Puts a value into a local, a field or a place of an array, and shows what is there now. */
  private def assign(at: () => StackFrame, target: String, text: String): DebugValue =
    val vm = at().virtualMachine()
    val cut = target.lastIndexWhere(sign => sign == '.' || sign == '[')
    def value(wanted: String) = made(vm, at(), wanted, text)
    if target.endsWith("]") then
      read(at(), target.take(cut)) match
        case array: ArrayReference =>
          val index = target.drop(cut + 1).dropRight(1).toInt
          array.setValue(index, value(array.referenceType().asInstanceOf[ArrayType].componentTypeName()))
    else
      val (owner, name) = if cut < 0 then ("", target) else (target.take(cut), target.drop(cut + 1))
      val local = Option.when(owner.isEmpty)(at().visibleVariableByName(name)).flatMap(Option(_))
      local match
        case Some(variable) => at().setValue(variable, value(variable.typeName()))
        case None           =>
          val self =
            if owner.nonEmpty then Some(read(at(), owner).asInstanceOf[ObjectReference]) else Option(at().thisObject())
          val kind = self.fold(at().location().declaringType())(_.referenceType())
          val field = Option(kind.fieldByName(name)).get
          if field.isStatic then kind.asInstanceOf[ClassType].setValue(field, value(field.typeName()))
          else self.get.setValue(field, value(field.typeName()))
    show(target, read(at(), target))

  /** Not every expression: a name, then fields and places of arrays and lists, as in `order.items[0].price`, or one of
    * these with `=` and a new value.
    */
  def evaluate(frame: Option[String], text: String): CompletableFuture[DebugValue] =
    val refused = if assignment.matches(text) then
      "Cannot be changed. Write a name, a field or a place, then = and a value"
    else "Cannot be read here. Write a name, a field or a place, like order.items[0]"
    ask(DebugValue(text, refused, None)) {
      def at = held.get.frame(frame.get.toInt)
      text match
        case assignment(target, value) => assign(() => at, target, value)
        case _                         => show(text, read(at, text))
    }

  def point(file: Path, line: Int, on: Boolean): Unit =
    ask(()) {
      val lines = wanted.getOrElse(file, Set.empty)
      wanted(file) = if on then lines + line else lines - line
      machine.foreach { vm =>
        if on then
          watch(vm, file)
          vm.allClasses().asScala.filter(kind =>
            Try(kind.sourceName()).toOption.contains(file.getFileName.toString)
          ).foreach(put(vm, _, file, line))
        else requests.remove((file, line)).foreach(_.foreach(vm.eventRequestManager().deleteEventRequest))
      }
    }

  def stopAtErrors(on: Boolean): Unit =
    ask(()) { errors = on; machine.foreach(watchErrors) }

  private def go(vm: VirtualMachine): Unit =
    held = None
    opened.clear()
    event(DebugEvent.Running)
    vm.resume()

  def resume(): Unit = later(vm => if held.nonEmpty then go(vm))

  def pause(): Unit = later { vm =>
    if held.isEmpty then
      vm.suspend()
      val threads = vm.allThreads().asScala.toVector
      val chosen = threads.find(thread =>
        Try(thread.frames().asScala.exists(frame => fileOf(frame.location()).nonEmpty)).getOrElse(false)
      )
        .orElse(threads.find(_.name() == "main")).filter(thread => Try(thread.frameCount() > 0).getOrElse(false))
      chosen match
        case Some(thread) => paused(vm, thread, "")
        case None         => vm.resume()
  }

  private def step(depth: Int): Unit = later { vm =>
    held.foreach { thread =>
      val manager = vm.eventRequestManager()
      manager.deleteEventRequests(manager.stepRequests())
      val request = manager.createStepRequest(thread, StepRequest.STEP_LINE, depth)
      if depth == StepRequest.STEP_INTO then
        Vector("java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*", "kotlin.*").foreach(request.addClassExclusionFilter)
      request.addCountFilter(1)
      request.setSuspendPolicy(EventRequest.SUSPEND_ALL)
      request.enable()
      go(vm)
    }
  }
  def over(): Unit = step(StepRequest.STEP_OVER)
  def into(): Unit = step(StepRequest.STEP_INTO)
  def out(): Unit = step(StepRequest.STEP_OUT)

  def stop(): Unit =
    stopped = true
    machine.foreach(vm => Try(vm.exit(1)))
    process.foreach { running =>
      val all = running.descendants().iterator.asScala.toVector :+ running.toHandle
      all.foreach(_.destroy())
      CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() =>
        all.filter(_.isAlive).foreach(_.destroyForcibly())
      )
    }
