package forge

import scala.annotation.nowarn
import aivrelon.plugin.{EditorState as PluginEditorState, Plugin, PluginContext as FullContext}
import java.nio.file.{Files, Path}
import java.util.function.Consumer
import scala.concurrent.duration.*
import scala.util.Try

/** A plugin with full access runs on the thread of the window, so while it works the window does not answer. It cannot
  * be taken off that thread (it builds parts of the window there) or stopped from outside. So it is watched: a slow
  * call is told about, and one that hangs is written down at once, to switch the plugin off at the next start.
  */
final class PluginWatch(
  slow: (PluginManifest, Long) => Unit,
  hung: (PluginManifest, Boolean) => Unit,
  noticed: Long = 1000,
  endless: Long = 15000
):
  private val clock = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
    Thread.ofPlatform().daemon().name("plugin-watch").factory()
  )
  private var inside = false
  def apply[A](plugin: PluginManifest)(work: => A): A =
    // A call inside a call is part of the outer one.
    if inside then work
    else
      inside = true
      @volatile var marked = false
      val alarm = clock.schedule(
        (() => { marked = true; hung(plugin, true) }): Runnable,
        endless,
        java.util.concurrent.TimeUnit.MILLISECONDS
      )
      val started = System.nanoTime()
      try work
      finally
        inside = false
        alarm.cancel(false)
        val millis = (System.nanoTime() - started) / 1_000_000
        // It came back after all.
        if marked then hung(plugin, false)
        if millis >= noticed then slow(plugin, millis)

/** Remembers what a plugin added, so that nothing stays behind when it stops. */
final class PluginLifetime(
  val plugin: PluginManifest,
  val dir: Path,
  broke: Throwable => Unit,
  val watch: PluginWatch = PluginWatch((_, _) => (), (_, _) => ())
):
  private var removals = List.empty[Runnable]
  private var commands = Map.empty[String, Runnable]
  private var listeners = Vector.empty[(String, Consumer[PluginEditorState])]
  private var ended = false

  /** `remove` runs once: when the plugin asks for it or when it stops. */
  def keep(remove: => Unit): Runnable =
    var done = false
    lazy val removal: Runnable = () =>
      if !done then
        done = true
        removals = removals.filterNot(_ eq removal)
        remove
    if ended then removal.run() else removals = removal :: removals
    removal
  // A plugin must not take the window down, whatever it throws; survivable() lets the fatal errors through.
  @nowarn("id=E235")
  def guard(work: => Unit): Unit = try watch(plugin)(work)
  catch case error: Throwable if PluginModules.survivable(error) => broke(error)

  def onCommand(id: String, action: Runnable): Runnable =
    if !plugin.commands.exists(command => command.id == id && command.action == PluginAction.Script) then
      throw IllegalArgumentException(s"plugin.json has no command \"$id\" without \"ask\", \"insert\" or \"run\".")
    commands += id -> action
    keep(commands -= id)
  def onEvent(name: String, action: Consumer[PluginEditorState]): Runnable =
    if !PluginFormat.passive.contains(name) then
      throw IllegalArgumentException(s"Unknown event \"$name\". Use ${PluginFormat.passive.mkString(", ")}.")
    val entry = name -> action
    listeners :+= entry
    keep { listeners = listeners.filterNot(_ eq entry) }
  def hears(name: String): Boolean = listeners.exists(_._1 == name)
  def tell(name: String, state: => PluginEditorState): Unit =
    if hears(name) then
      val now = state
      listeners.filter(_._1 == name).foreach((_, action) => guard(action.accept(now)))
  def command(id: String): Boolean = commands.get(id).map(action => guard(action.run())).isDefined

  def end(): Unit =
    ended = true
    removals.foreach(removal => Try(removal.run()))

trait ModuleHost:
  def context(life: PluginLifetime): FullContext

  /** Called before a plugin's own code runs for the first time. */
  def starting(): Unit
  def stumbled(plugin: PluginManifest, reason: String): Unit
  def gaveUp(plugin: PluginManifest, reason: String): Unit

  /** A call of the plugin held the window this long. */
  def slow(plugin: PluginManifest, millis: Long): Unit = ()

  /** Called from another thread: true when a call does not end, false when it ended after all. */
  def hung(plugin: PluginManifest, still: Boolean): Unit = ()

/** Runs plugins with full access inside aivrelon. Everything here happens on the interface thread. */
final class PluginModules(host: ModuleHost):
  import PluginModules.*
  private final class Running(val life: PluginLifetime, val stamp: Long, val loader: PluginLoader, val module: Plugin)
  private var running = Map.empty[String, Running]
  private var failures = Map.empty[String, Long]
  private var reasons = Map.empty[String, String]

  def trouble(id: String): Option[String] = reasons.get(id)
  def isRunning(id: String): Boolean = running.contains(id)
  def wants(event: String): Boolean = running.values.exists(_.life.hears(event))
  def notify(event: String, state: => PluginEditorState, except: Option[String] = None): Unit =
    running.filterNot((id, _) => except.contains(id)).values.foreach(_.life.tell(event, state))
  def command(plugin: String, id: String): Boolean = running.get(plugin).exists(_.life.command(id))

  def sync(plugins: Vector[InstalledPlugin], enabled: Boolean): Unit =
    val wanted = plugins.collect {
      case InstalledPlugin(_, dir, Some(manifest), PluginState.On)
          if enabled && manifest.level == PluginLevel.FullAccess => (manifest, dir, stamp(manifest, dir))
    }
    running.values.filterNot(item => wanted.contains((item.life.plugin, item.life.dir, item.stamp))).toVector.foreach(
      item => stop(item.life.plugin.id)
    )
    wanted.filterNot((manifest, _, _) => running.contains(manifest.id)).foreach { (manifest, dir, stamp) =>
      reasons -= manifest.id
      failures -= manifest.id
      launch(manifest, dir, stamp)
    }
  private val watch = PluginWatch(host.slow, host.hung)
  private def stamp(manifest: PluginManifest, dir: Path): Long =
    manifest.jar.flatMap(jar => Try(Files.getLastModifiedTime(dir.resolve(jar)).toMillis).toOption).getOrElse(0L)

  @nowarn("id=E235")
  private def launch(manifest: PluginManifest, dir: Path, stamp: Long): Unit =
    host.starting()
    val loader = PluginLoader(manifest.id, dir.resolve(manifest.jar.get))
    val life = PluginLifetime(manifest, dir, error => stumble(manifest.id, error), watch)
    try
      val module = PluginLoader.create(loader, manifest.entryClass.get)
      running += manifest.id -> Running(life, stamp, loader, module)
      watch(manifest)(module.start(host.context(life)))
    catch
      case error: Throwable if survivable(error) =>
        if running.contains(manifest.id) then stop(manifest.id)
        else
          life.end()
          Try(loader.close())
        giveUp(manifest, "It could not start. " + explain(error))

  /** Closing the loader also frees the jar, which Windows needs before the folder can be replaced. */
  @nowarn("id=E235")
  def stop(id: String): Unit = running.get(id).foreach { item =>
    running -= id
    try item.module.stop()
    catch
      case error: Throwable if survivable(error) =>
        host.stumbled(item.life.plugin, "Problem while stopping. " + explain(error))
    item.life.end()
    Try(item.loader.close())
  }
  def close(): Unit = running.keys.toVector.foreach(stop)

  /** The plugin whose code is on the stack of an error that nobody caught. */
  def owner(error: Throwable): Option[String] =
    Iterator.iterate(error)(_.getCause).takeWhile(_ != null).take(20)
      .flatMap(_.getStackTrace.iterator.flatMap(frame => Option(frame.getClassLoaderName)).filter(_.startsWith(
        PluginLoader.prefix
      )))
      .map(_.stripPrefix(PluginLoader.prefix)).find(running.contains)

  /** One error is forgiven, the second within ten minutes switches the plugin off. */
  def stumble(id: String, error: Throwable): Unit = running.get(id).foreach { item =>
    val plugin = item.life.plugin
    val now = System.nanoTime()
    if failures.get(id).exists(last => now - last < 10.minutes.toNanos) then
      stop(id)
      giveUp(plugin, explain(error))
    else
      failures += id -> now
      host.stumbled(plugin, explain(error))
  }
  private def giveUp(plugin: PluginManifest, reason: String): Unit =
    reasons += plugin.id -> reason
    host.gaveUp(plugin, reason)

object PluginModules:
  /** A missing class or a stack overflow in a plugin must not take aivrelon down. */
  def survivable(error: Throwable): Boolean = error match
    case _: OutOfMemoryError | _: InterruptedException => false
    case _                                             => true
  def explain(error: Throwable): String =
    val cause = Iterator.iterate(error)(_.getCause).takeWhile(_ != null).take(20).toVector.last
    val places = cause.getStackTrace.toVector.filter(frame =>
      Option(frame.getClassLoaderName).exists(_.startsWith(PluginLoader.prefix))
    ).take(4)
      .map(frame =>
        s"   at ${frame.getClassName}.${frame.getMethodName} (${Option(frame.getFileName).getOrElse("?")}:${frame.getLineNumber})"
      )
    (cause.toString +: places).mkString("\n")

/** Notices when aivrelon ended while plugins with full access were starting. Then the next start goes without them. */
final class StartGuard(file: Path):
  private val self = ProcessHandle.current()
  private def mark(process: ProcessHandle): String =
    s"${process.pid} ${process.info().startInstant().map(_.toEpochMilli).orElse(0L)}"

  /** The mark of a process that is gone. A second aivrelon that is starting right now does not count. */
  def failedBefore: Boolean = Try(Files.readString(file).trim).toOption.filter(_.nonEmpty).exists { text =>
    val alive =
      text.split(" ").headOption.flatMap(_.toLongOption).flatMap(pid => Option(ProcessHandle.of(pid).orElse(null)))
    !alive.exists(process => process.isAlive && mark(process) == text)
  }
  def begin(): Unit = Try {
    Files.createDirectories(file.getParent)
    Files.writeString(file, mark(self))
  }
  def done(): Unit = Problems.ignore("A temporary file that stays is emptied by the system")(Files.deleteIfExists(file))
