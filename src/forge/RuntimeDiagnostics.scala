package forge

import java.lang.management.ManagementFactory
import java.nio.file.{Files, Path}
import java.time.Instant
import scala.util.Try

case class MemorySample(
  at: Instant,
  usedBytes: Long,
  committedBytes: Long,
  maxBytes: Long,
  liveThreads: Int,
  loadedClasses: Int
):
  def usedMegabytes: Long = usedBytes / 1024 / 1024
  def committedMegabytes: Long = committedBytes / 1024 / 1024
  def maxMegabytes: Long = maxBytes / 1024 / 1024

object RuntimeDiagnostics:
  def sample(): MemorySample =
    val runtime = Runtime.getRuntime
    MemorySample(
      Instant.now(),
      runtime.totalMemory() - runtime.freeMemory(),
      runtime.totalMemory(),
      runtime.maxMemory(),
      ManagementFactory.getThreadMXBean.getThreadCount,
      ManagementFactory.getClassLoadingMXBean.getLoadedClassCount
    )

final class MemoryHistory:
  private var samples = Vector.empty[MemorySample]

  def record(): MemorySample = synchronized {
    val sample = RuntimeDiagnostics.sample()
    samples = (samples :+ sample).takeRight(120)
    sample
  }

  def latest: MemorySample = synchronized {
    samples.lastOption.getOrElse(record())
  }

  def summary: String = synchronized {
    val current = samples.lastOption.getOrElse(RuntimeDiagnostics.sample())
    val recent = samples.takeRight(30)
    val base = Seq(
      "Scope: aivrelon JVM (not the debug target)",
      s"Used heap: ${current.usedMegabytes} MB",
      s"Committed heap: ${current.committedMegabytes} MB",
      s"Maximum heap: ${current.maxMegabytes} MB",
      s"Live threads: ${current.liveThreads}",
      s"Loaded classes: ${current.loadedClasses}"
    )
    val trend =
      if recent.size < 10 then "Heap trend: collecting samples"
      else
        val delta = recent.last.usedBytes - recent.head.usedBytes
        val increases = recent.sliding(2).count(pair => pair.last.usedBytes > pair.head.usedBytes)
        val ratio = increases.toDouble / (recent.size - 1)
        if delta > 16L * 1024 * 1024 && ratio >= 0.65 then
          f"Heap trend: +${delta / 1024.0 / 1024.0}%.1f MB over ${recent.size} samples; sustained growth is a leak hint, not proof"
        else
          f"Heap trend: ${delta / 1024.0 / 1024.0}%+.1f MB over ${recent.size} samples; no sustained-growth conclusion"
    (base :+ trend).mkString("\n")
  }

enum DebugAgentAction:
  case SetBreakpoint(line: Int)
  case RemoveBreakpoint(line: Int)
  case Pause, Resume, Step, Stop, Inspect

object AiDebugAgent:
  private val action = """"action"\s*:\s*"([a-z_]+)"""".r
  private val line = """"line"\s*:\s*(\d+)""".r

  def parse(response: String): Either[String, DebugAgentAction] =
    val cleaned = JsonContracts.lastObject(response) match
      case Left(reason) => return Left(reason)
      case Right(value) => value
    action.findFirstMatchIn(cleaned).map(_.group(1)) match
      case None                                                  => Left("Missing debug action")
      case Some("inspect")                                       => Right(DebugAgentAction.Inspect)
      case Some("pause")                                         => Right(DebugAgentAction.Pause)
      case Some("resume")                                        => Right(DebugAgentAction.Resume)
      case Some("step")                                          => Right(DebugAgentAction.Step)
      case Some("stop")                                          => Right(DebugAgentAction.Stop)
      case Some(name @ ("set_breakpoint" | "remove_breakpoint")) =>
        line.findFirstMatchIn(cleaned).map(_.group(1)).flatMap(value => Try(value.toInt).toOption) match
          case Some(number) if number > 0 && number <= 100000 =>
            Right(if name == "set_breakpoint" then DebugAgentAction.SetBreakpoint(number)
            else DebugAgentAction.RemoveBreakpoint(number))
          case _ => Left("A breakpoint action requires a positive line number")
      case Some(other) => Left("Unsupported debug action: " + other)

  def prompt(debugSnapshot: String, memory: String, terminal: String, jvmOutput: String, inspectOnly: Boolean): String =
    val actions =
      if inspectOnly then "inspect" else "inspect, set_breakpoint, remove_breakpoint, pause, resume, step, stop"
    s"""You are aivrelon's AI Debug Agent. Inspect the evidence and return ONLY one JSON object.
       |Allowed actions: $actions.
       |Schema: {"action":"inspect","reason":"concise findings"} or {"action":"set_breakpoint","line":9,"reason":"why"}.
       |Use inspect when evidence is insufficient. Never invent variable values. Memory growth alone does not prove a leak.
       |Breakpoints, stepping and variables belong to the clearly marked demo debug session. JVM probe output belongs to a real target JVM.
       |
       |DEMO DEBUGGER SNAPSHOT:
       |$debugSnapshot
       |
       |FORGE IDE MEMORY:
       |$memory
       |
       |RECENT TERMINAL (read-only):
       |${terminal.takeRight(8000)}
       |
       |REAL JVM PROBE OUTPUT (read-only):
       |${jvmOutput.takeRight(16000)}
       |""".stripMargin

enum JvmProbe(val title: String):
  case HeapInfo extends JvmProbe("Heap info")
  case ClassHistogram extends JvmProbe("Class histogram")
  case JfrStart extends JvmProbe("Start 60-second JFR")
  case JfrStop extends JvmProbe("Stop JFR")
  case JfrSummary extends JvmProbe("JFR summary")

/** A Java program that runs on this computer. */
case class JvmProgram(pid: String, start: String):
  /** `app.Main`, `tool.jar` or a long path are shown by their last part. */
  def name: String =
    val words = start.split(" ")
    // `java File.java` names the launcher of the JDK first and the file after it.
    val main = if words.head.endsWith(".SourceLauncher") && words.length > 1 then words(1) else words.head
    if main.isEmpty || main == "Unknown" then "Java"
    else if main.endsWith(".jar") || main.endsWith(".java") then
      main.substring(main.lastIndexOf('/').max(main.lastIndexOf('\\')) + 1)
    else main.substring(main.lastIndexOf('.') + 1)

object JvmDiagnostics:
  def jcmdIn(javaHome: Path): Path = javaHome.resolve(if PlatformTools.windows then "bin/jcmd.exe" else "bin/jcmd")

  /** The answer of `jcmd -l`, without the asking program and aivrelon itself. */
  def programs(listed: String, own: Long): Vector[JvmProgram] =
    listed.linesIterator.map(_.trim.split(" ", 2)).collect {
      case Array(pid, rest @ _*) if pid.matches("[1-9][0-9]*") => JvmProgram(pid, rest.mkString(" "))
    }
      .filterNot(program =>
        program.pid == own.toString || program.start.startsWith("jdk.jcmd/") ||
          program.start.startsWith("sun.tools.jcmd")
      ).toVector

  def command(javaHome: Path, pid: String, probe: JvmProbe, recording: Path): Either[String, Seq[String]] =
    if pid == null || !pid.trim.matches("[1-9][0-9]*") then Left("Enter a positive numeric JVM PID")
    else
      val jcmd = javaHome.resolve(if PlatformTools.windows then "bin/jcmd.exe" else "bin/jcmd")
      val jfr = javaHome.resolve(if PlatformTools.windows then "bin/jfr.exe" else "bin/jfr")
      if !Files.isExecutable(jcmd) then Left("jcmd was not found in the current JDK: " + jcmd)
      else
        probe match
          case JvmProbe.HeapInfo       => Right(Seq(jcmd.toString, pid.trim, "GC.heap_info"))
          case JvmProbe.ClassHistogram => Right(Seq(jcmd.toString, pid.trim, "GC.class_histogram"))
          case JvmProbe.JfrStart       => Right(Seq(
              jcmd.toString,
              pid.trim,
              "JFR.start",
              "name=ForgeAnalysis",
              "settings=profile",
              "duration=60s",
              "filename=" + recording.toAbsolutePath.normalize()
            ))
          case JvmProbe.JfrStop    => Right(Seq(jcmd.toString, pid.trim, "JFR.stop", "name=ForgeAnalysis"))
          case JvmProbe.JfrSummary =>
            if !Files.isExecutable(jfr) then Left("jfr was not found in the current JDK: " + jfr)
            else Right(Seq(jfr.toString, "summary", recording.toAbsolutePath.normalize().toString))
