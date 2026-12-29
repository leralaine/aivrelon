package forge

import aivrelon.plugin.{EditorState as State, PluginContext as Full}
import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** What a test plugin writes down. It is loaded by aivrelon, so both sides see the same list. */
object PluginModuleTest:
  val notes: mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty
  def note(text: String): Unit = notes.synchronized { notes += text; () }

class PluginModuleTest extends munit.FunSuite:
  import PluginModuleTest.notes
  override val munitTimeout = scala.concurrent.duration.Duration(60, "s")
  private val dir = FunFixture[Path](
    _ => { notes.clear(); Files.createTempDirectory("aivrelon-modules-").toRealPath() },
    dir =>
      Iterator.continually(
        Try(Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete))
      )
        .take(20).tapEach(done => if done.isFailure then Thread.sleep(100)).find(_.isSuccess)
  )

  private def json(id: String, more: String = "") =
    s"""{"id":"$id","name":"$id","version":"1.0.0","api":1,"jar":"plugin.jar","class":"example.Main","commands":[{"id":"go","title":"Go"}]$more}"""

  /** `start` and `stop` are Java statements, `more` other members. */
  private def source(start: String, stop: String = "", more: String = "") = s"""package example;
    import aivrelon.plugin.*;
    public class Main implements Plugin {
      static void note(String text) { forge.PluginModuleTest.note(text); }
      public void start(PluginContext context) { $start }
      public void stop() { $stop }
      $more
    }"""
  private def folder(root: Path, id: String, java: String, manifest: String = ""): Path =
    val result = Files.createDirectories(root.resolve(id))
    Files.createDirectories(result.resolve("src/example"))
    Files.writeString(result.resolve("plugin.json"), if manifest.isEmpty then json(id) else manifest)
    Files.writeString(result.resolve("src/example/Main.java"), java)
    result
  private def ready(root: Path, id: String, java: String, manifest: String = ""): InstalledPlugin =
    val made = folder(root, id, java, manifest)
    PluginBuild.update(made, "plugin.jar", true).left.foreach(problems => fail(problems.mkString("\n")))
    InstalledPlugin(id, made, PluginManifest.read(made).toOption, PluginState.On)

  private case class Now(file: String, language: String, text: String, selection: String, line: Int, project: Path)
      extends State
  private val now = Now("a.md", "Text", "# Hi", "", 1, null)

  /** Only listening works without a window. */
  private final class Host extends ModuleHost:
    def context(life: PluginLifetime): Full = java.lang.reflect.Proxy.newProxyInstance(
      getClass.getClassLoader,
      Array(classOf[Full]),
      (_, method, arguments) =>
        method.getName match
          case "onCommand" => life.onCommand(arguments(0).toString, arguments(1).asInstanceOf[Runnable])
          case "onEvent"   =>
            life.onEvent(arguments(0).toString, arguments(1).asInstanceOf[java.util.function.Consumer[State]])
          case "onStop"  => life.keep(arguments(0).asInstanceOf[Runnable].run()); null
          case "current" => now
          case other     => throw UnsupportedOperationException(other)
    ).asInstanceOf[Full]
    def starting(): Unit = notes += "starting"
    def stumbled(plugin: PluginManifest, reason: String): Unit = notes += "stumbled " + reason
    def gaveUp(plugin: PluginManifest, reason: String): Unit = notes += "off " + reason

  dir.test("A plugin starts, listens, stops, and leaves nothing behind") { dir =>
    val plugin = ready(
      dir,
      "one",
      source(
        """note("start"); context.onCommand("go", () -> note("go")); context.onStop(() -> note("cleaned"));
      context.onEvent("changed", state -> note("changed " + state.text()));""",
        """note("stop");"""
      )
    )
    val modules = PluginModules(Host())
    modules.sync(Vector(plugin), true)
    assertEquals(notes.toVector, Vector("starting", "start"))
    assert(modules.command("one", "go"))
    assert(!modules.command("one", "other"))
    assert(modules.wants("changed") && !modules.wants("saved"))
    modules.notify("changed", now)
    modules.notify("changed", now, Some("one"))
    modules.notify("saved", now)
    modules.sync(Vector(plugin), true)
    assertEquals(notes.toVector.drop(2), Vector("go", "changed # Hi"))
    modules.sync(Vector(plugin), false)
    assertEquals(notes.toVector.drop(4), Vector("stop", "cleaned"))
    assert(!modules.isRunning("one") && !modules.wants("changed") && !modules.command("one", "go"))
    // The jar is free again, which matters on Windows.
    Files.delete(plugin.dir.resolve("plugin.jar"))
  }
  dir.test("A plugin on its own thread never holds the caller, keeps its order, and still leaves nothing behind") {
    dir =>
      def seen(text: String) = notes.synchronized(notes.contains(text))
      def waitFor(text: String): Unit =
        val end = System.nanoTime() + 10_000_000_000L
        while !seen(text) && System.nanoTime() < end do Thread.sleep(20)
        assert(seen(text), notes.synchronized(notes.toVector).toString)
      val plugin = ready(
        dir,
        "own",
        source(
          """note("start on " + Thread.currentThread().getName());
      context.onCommand("go", () -> { try { Thread.sleep(1500); } catch (InterruptedException e) { } note("slow go done"); });
      context.onEvent("changed", state -> note("changed after go " + state.text()));
      context.onStop(() -> note("cleaned"));""",
          """note("stop on " + Thread.currentThread().getName());"""
        ),
        json("own", ",\"thread\":\"background\"")
      )
      assert(plugin.manifest.exists(_.background))
      val modules = PluginModules(Host())
      modules.sync(Vector(plugin), true)
      waitFor("start on aivrelon-plugin-own")
      val started = System.nanoTime()
      assert(modules.command("own", "go"))
      modules.notify("changed", now)
      // The caller, the window in aivrelon, went on at once while the plugin was still busy.
      assert((System.nanoTime() - started) / 1_000_000 < 1000)
      assert(!seen("slow go done"))
      waitFor("changed after go # Hi")
      val order = notes.synchronized(notes.toVector)
      assert(order.indexOf("slow go done") < order.indexOf("changed after go # Hi"), order)
      modules.sync(Vector(plugin), false)
      waitFor("cleaned")
      assert(seen("stop on aivrelon-plugin-own"))
      assert(!modules.isRunning("own") && !modules.wants("changed"))
  }
  dir.test("A plugin on its own thread that cannot start is switched off and explained") { dir =>
    val modules = PluginModules(Host())
    val plugin = ready(
      dir,
      "late",
      source("""String nothing = null; nothing.length();"""),
      json("late", ",\"thread\":\"background\"")
    )
    modules.sync(Vector(plugin), true)
    val end = System.nanoTime() + 10_000_000_000L
    while !notes.synchronized(notes.exists(_.startsWith("off It could not start"))) && System.nanoTime() < end do
      Thread.sleep(20)
    assert(
      notes.synchronized(notes.exists(_.startsWith("off It could not start. java.lang.NullPointerException"))),
      notes.toString
    )
    assert(!modules.isRunning("late"))
  }
  dir.test("Two plugins with classes of the same name do not meet") { dir =>
    def count = source("""counter++; note("counter " + counter);""", more = "static int counter = 0;")
    val modules = PluginModules(Host())
    modules.sync(Vector(ready(dir, "one", count), ready(dir, "two", count)), true)
    assertEquals(notes.toVector.filter(_.startsWith("counter")), Vector("counter 1", "counter 1"))
    modules.close()
  }
  dir.test("A plugin that cannot start is switched off and explained") { dir =>
    val modules = PluginModules(Host())
    modules.sync(
      Vector(ready(
        dir,
        "bad",
        source("""context.onStop(() -> note("cleaned")); String nothing = null; nothing.length();""")
      )),
      true
    )
    assert(notes.contains("cleaned"))
    val reason = notes.last
    assert(
      reason.startsWith("off It could not start. java.lang.NullPointerException") && reason.contains("Main.java:"),
      reason
    )
    assert(!modules.isRunning("bad") && modules.trouble("bad").nonEmpty)
    modules.sync(Vector(ready(dir, "deep", source("deeper();", more = "void deeper() { deeper(); }"))), true)
    assert(notes.last.contains("StackOverflowError"), notes.last.take(200))
    modules.sync(Vector(ready(dir, "odd", source("""context.onCommand("missing", () -> {});"""))), true)
    assert(notes.last.contains("no command \"missing\""), notes.last)
  }
  dir.test("One error is forgiven, the second switches the plugin off") { dir =>
    val modules = PluginModules(Host())
    modules.sync(
      Vector(ready(
        dir,
        "one",
        source("""context.onCommand("go", () -> { throw new IllegalStateException("oops"); });""")
      )),
      true
    )
    modules.command("one", "go")
    assert(notes.last.startsWith("stumbled") && notes.last.contains("oops") && modules.isRunning("one"), notes.last)
    modules.command("one", "go")
    assert(notes.last.startsWith("off") && !modules.isRunning("one"), notes.last)
  }
  dir.test("An error that nobody caught is traced to its plugin") { dir =>
    val modules = PluginModules(Host())
    modules.sync(
      Vector(ready(
        dir,
        "one",
        source(
          """context.onStop(() -> { try { broken(); } catch (RuntimeException e) { kept = e; } }); try { broken(); } catch (RuntimeException e) { kept = e; }
      java.lang.System.getProperties().put("aivrelon.test.error", kept);""",
          more = """static RuntimeException kept; void broken() { throw new RuntimeException("later"); }"""
        )
      )),
      true
    )
    val error = System.getProperties.remove("aivrelon.test.error").asInstanceOf[Throwable]
    assertEquals(modules.owner(RuntimeException("wrapped", error)), Some("one"))
    assertEquals(modules.owner(RuntimeException("ours")), None)
    modules.close()
    assertEquals(modules.owner(error), None)
  }

  dir.test("Sources are built when a plugin is installed, and none of its code runs") { dir =>
    val prefs = Preferences.userRoot().node("aivrelon-test-" + java.util.UUID.randomUUID())
    try
      val store = PluginStore(dir.resolve("installed"), prefs)
      val made = folder(dir, "one", source("""note("ran");""", more = """static { note("loaded"); }"""))
      val prepared = store.prepare(made)
      assert(Files.isRegularFile(prepared.dir.resolve("plugin.jar")))
      assert(!Files.exists(made.resolve("plugin.jar")))
      store.discard(prepared)
      assert(PluginCheck(made).ok, PluginCheck(made).toString)
      assertEquals(notes.toVector, Vector.empty)
      Files.writeString(made.resolve("src/example/Main.java"), source("int wrong = \"text\";"))
      val error = intercept[PluginError](store.prepare(made))
      assert(error.getMessage.contains("src/example/Main.java:5"), error.getMessage)
      assert(PluginCheck(made).toString.contains("incompatible types"), PluginCheck(made).toString)
    finally prefs.removeNode()
  }
  dir.test("The check names a wrong class") { dir =>
    def problem(java: String) = PluginCheck(folder(dir, "p" + System.nanoTime(), java, json("one"))).toString
    assert(problem("package example; class Other {}").contains("has no class \"example.Main\""))
    assert(problem("package example; public class Main {}").contains("does not implement"))
    assert(problem(
      "package example; class Main implements aivrelon.plugin.Plugin { public void start(aivrelon.plugin.PluginContext c) {} }"
    ).contains("must be a public class"))
  }
  dir.test("A start that never ended makes the next one careful, once") { dir =>
    val file = dir.resolve("home/starting")
    val guard = StartGuard(file)
    assert(!guard.failedBefore)
    guard.begin()
    // This process is alive, so it may be a second window that is starting right now.
    assert(!guard.failedBefore)
    Files.writeString(file, Files.readString(file) + "1")
    assert(guard.failedBefore)
    Files.writeString(file, "999999999 0")
    assert(guard.failedBefore)
    guard.done()
    assert(!guard.failedBefore)
  }
  test("Colours from a plugin: the first rule wins") {
    val rules = Vector("^#.*$" -> "keyword", "\\d+" -> "number").map((pattern, style) =>
      java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.MULTILINE) -> style
    )
    val spans = SyntaxHighlighter.compute("# 1\na 22", rules).iterator().asScala.map(span =>
      (span.getLength, span.getStyle.asScala.mkString)
    ).toVector
    assertEquals(spans, Vector((3, "keyword"), (3, ""), (2, "number")))
    assertEquals(SyntaxHighlighter.compute("", rules).length(), 0)
  }

class PluginWatchTest extends munit.FunSuite:
  test("a slow call of a plugin is told, and one that does not end is written down while it runs") {
    val manifest = PluginManifest(
      "slow",
      "Slow",
      "1.0.0",
      "d",
      "",
      Vector.empty,
      Vector.empty,
      Vector.empty,
      None,
      Vector.empty,
      Set.empty,
      None,
      None,
      None,
      Set.empty
    )
    var told = Vector.empty[String]
    val watch =
      PluginWatch((_, millis) => told :+= "slow", (_, still) => told :+= s"hung $still", noticed = 30, endless = 80)
    assertEquals(watch(manifest)(1), 1)
    assertEquals(told, Vector.empty[String])
    watch(manifest)(watch(manifest)(Thread.sleep(40)))
    assertEquals(told, Vector("slow"))
    watch(manifest)(Thread.sleep(200))
    assertEquals(told.drop(1), Vector("hung true", "hung false", "slow"))
  }
