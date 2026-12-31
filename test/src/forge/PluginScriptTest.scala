package forge

import com.google.gson.{JsonObject, JsonParser}
import java.nio.file.{Files, Path}
import java.util.concurrent.{CompletableFuture, Executors, LinkedBlockingQueue, TimeUnit}
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.util.Using

class PluginScriptTest extends munit.FunSuite:
  override val munitTimeout = 60.seconds
  private val python = PluginScript.programs("main.py").flatMap(PlatformTools.locate).headOption
  private val node = PlatformTools.locate("node")

  /** Stands in for the window. `ui` plays the interface thread. */
  private final class Fake(
    permissions: String,
    script: String,
    events: String = "",
    answer: FiniteDuration = 10.seconds,
    watched: Boolean = false
  ) extends PluginHost:
    val ui = Executors.newSingleThreadExecutor()
    val said = LinkedBlockingQueue[String]()
    @volatile var state = EditorState(Some("src/a.py"), "Python", 7, "x = 1  \n# TODO: more\n", "x = 1", 1, None)
    @volatile var codeAllowed = true
    @volatile var question = ""
    val request = CompletableFuture[Either[String, String]]()
    val dir: Path = Files.createTempDirectory("aivrelon-script-").toRealPath()
    Files.writeString(dir.resolve("main.py"), Fake.start + script)
    val manifest: PluginManifest = PluginManifest.parse(
      s"""{"id":"demo","name":"Demo","version":"1.0.0","api":1,"main":"main.py","permissions":[$permissions],"events":[$events],"commands":[{"id":"go","title":"Go"}]}"""
    )
      .fold(p => fail(p.mkString("\n")), identity)
    val scripts = PluginScripts(this, work => ui.execute(work), answer, watched = watched)
    def on[A](work: => A): A = ui.submit[A](() => work).get()
    def installed = Vector(InstalledPlugin("demo", dir, Some(manifest), PluginState.On))
    def start(): Unit = on(scripts.sync(installed, true))
    def next(prefix: String): String =
      val end = System.nanoTime() + 20.seconds.toNanos
      var found = Option.empty[String]
      while found.isEmpty do
        val line = said.poll((end - System.nanoTime()).max(0), TimeUnit.NANOSECONDS)
        assert(line != null, s"waited for \"$prefix\"")
        found = Some(line).filter(_.startsWith(prefix))
      found.get
    def finish(): Unit =
      on(scripts.close())
      ui.shutdownNow()
      // Windows frees the folder of an ended process a moment later.
      Iterator.continually(
        scala.util.Try(Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete))
      )
        .take(20).tapEach(done => if done.isFailure then Thread.sleep(100)).find(_.isSuccess)
    def editor = state
    def message(plugin: PluginManifest, text: String) = said.add("message " + text)
    def log(plugin: PluginManifest, line: String) = said.add("log " + line)
    def files = Vector("src/a.py", "b.py")
    def read(file: String) = if file == "b.py" then Right("print('Привет')\n") else Left("no such file")
    def replaceText(plugin: PluginManifest, text: String) = { said.add("text " + text); Right(()) }
    def replaceSelection(plugin: PluginManifest, text: String) = { said.add("selection " + text); Right(()) }
    def open(file: String, line: Option[Int]) = { said.add(s"open $file ${line.getOrElse(0)}"); Right(()) }
    def run(plugin: PluginManifest, command: Vector[String]) = { said.add("run " + command.mkString("|")); Right(()) }
    def aiReadsCode = codeAllowed
    def ask(plugin: PluginManifest, text: String)(done: Either[String, String] => Unit) =
      question = text
      request.thenAccept(result => ui.execute(() => done(result)))
      Right(new AiRequest:
        def result = CompletableFuture[CliResult]()
        def cancel() = said.add("cancelled"))
    def panelChanged(plugin: PluginManifest, show: Boolean) =
      said.add(s"panel $show ${scripts.panel(plugin.id).fold("gone")(_.title)}")
    def refused(plugin: PluginManifest, reason: String, answered: Boolean) =
      said.add((if answered then "log " else "message ") + reason)
    def restarted(plugin: PluginManifest, reason: String) = said.add("message it stopped")
    def gaveUp(plugin: PluginManifest, reason: String) = said.add("off " + reason)
    override def blocked(plugin: PluginManifest, reason: String) = { said.add("blocked " + reason); () }
  private object Fake:
    val start = """import json, sys, time
def send(**a): print(json.dumps(a), flush=True)
"""

    /** `body` handles `e`, `k` is its kind. */
    def loop(body: String): String = "for line in sys.stdin:\n    e = json.loads(line); k = e['event']\n" +
      body.linesIterator.map("    " + _).mkString("\n") + "\n    send(do='done')\n"

  test("A script that fails in a check does not run a second time") {
    assume(python.nonEmpty, "Python is not installed")
    val fake = Fake("", "open('runs', 'a').write('x')\nraise SystemExit(3)\n", watched = true)
    try
      fake.start()
      assert(fake.next("").startsWith("off The script stopped with exit code 3"))
      assertEquals(Files.readString(fake.dir.resolve("runs")), "x")
    finally fake.finish()
  }

  private def script(
    permissions: String,
    body: String,
    events: String = "",
    answer: FiniteDuration = 10.seconds
  )(check: Fake => Unit): Unit =
    assume(python.nonEmpty, "Python is not installed")
    val fake = Fake(permissions, body, events, answer)
    try
      fake.start()
      check(fake)
    finally fake.finish()

  test("Events carry the text only with permission") {
    val body = Fake.loop(
      "send(do='message', text=k + ' ' + str(sorted(set(e) & {'text', 'selection', 'project'})) + ' ' + e['file'] + ' ' + str(e.get('command')))"
    )
    script("", body) { fake =>
      assertEquals(fake.next("message"), "message start [] src/a.py None")
      fake.on(fake.scripts.command("demo", "go"))
      assertEquals(fake.next("message"), "message command [] src/a.py go")
    }
    script("\"files.read\"", body)(fake =>
      assertEquals(fake.next("message"), "message start ['selection', 'text'] src/a.py None")
    )
  }
  test("Every action needs its permission") {
    val actions = Vector(
      "'read', file='b.py'",
      "'files'",
      "'open', file='b.py'",
      "'edit', selection='x'",
      "'run', command=['a']",
      "'ask', text='x'"
    )
    val body = Fake.loop(
      "if k == 'answer': send(do='message', text=str(e['id']) + str(e['ok']) + e.get('error', ''))\nif k == 'start':\n" +
        actions.zipWithIndex.map((action, index) => s"    send(do=$action, id=$index)").mkString("\n")
    )
    script("", body) { fake =>
      val answers = Vector.fill(actions.size)(fake.next("message"))
      Vector("files.read", "files.read", "files.read", "files.write", "run", "ai").zipWithIndex.foreach((key, index) =>
        assert(answers(index).startsWith(s"message ${index}FalseAdd \"$key\""), answers(index))
      )
      assert(!fake.said.asScala.exists(line => Vector("open", "run", "selection").exists(line.startsWith)))
    }
  }
  test("Allowed actions work, and text keeps every letter") {
    val body = Fake.loop("""if k == 'start':
      |    send(do='read', file='b.py', id=1)
      |    send(do='open', file='b.py', line=3)
      |    send(do='run', command=['git', 'log'])
      |    send(do='edit', selection='Ё "\n')
      |if k == 'answer': send(do='message', text=e['value'])""".stripMargin)
    script("\"files.read\",\"files.write\",\"run\"", body) { fake =>
      assertEquals(fake.next("open"), "open b.py 3")
      assertEquals(fake.next("run"), "run git|log")
      assertEquals(fake.next("selection"), "selection Ё \"\n")
      assertEquals(fake.next("message"), "message print('Привет')\n")
    }
  }
  test("An edit made from old text is refused") {
    val body = Fake.loop(
      "if k == 'command': send(do='edit', text='new', version=e['version'] - (1 if e['selection'] == 'old' else 0), id=1)\nif k == 'answer': send(do='message', text=str(e['ok']))"
    )
    script("\"files.read\",\"files.write\"", body) { fake =>
      fake.state = fake.state.copy(selection = "old")
      fake.on(fake.scripts.command("demo", "go"))
      assertEquals(fake.next("message"), "message False")
      fake.state = fake.state.copy(selection = "")
      fake.on(fake.scripts.command("demo", "go"))
      assertEquals(fake.next("text"), "text new")
      assertEquals(fake.next("message"), "message True")
    }
  }
  test("The AI is asked only after the user acts, one question at a time, and never against AI Access") {
    val body = Fake.loop(
      "if k in ('start', 'command'):\n    send(do='ask', text='Hello', id=k)\n    if e['selection'] == 'twice': send(do='ask', text='Again', id='second')\nif k == 'answer': send(do='message', text=e['id'] + ': ' + e.get('error', e.get('value')))"
    )
    script("\"files.read\",\"ai\"", body) { fake =>
      assert(fake.next("message start").contains("after the user does something"))
      fake.codeAllowed = false
      fake.on(fake.scripts.command("demo", "go"))
      assert(fake.next("message command").contains("AI Access"))
      fake.codeAllowed = true
      fake.state = fake.state.copy(selection = "twice")
      fake.on(fake.scripts.command("demo", "go"))
      assert(fake.next("message second").contains("previous"))
      assertEquals(fake.question, "Hello")
      fake.request.complete(Right("Hi"))
      assertEquals(fake.next("message command"), "message command: Hi")
    }
  }
  test("A panel comes forward only for the user, and its controls report back") {
    val body = Fake.loop(
      "if k == 'panel': send(do='message', text=e['control'] + str(e['value']) + str(e['values']))\nelse: send(do='panel', title='P', show=True, items=[{'type': 'switch', 'id': 's', 'label': 'S', 'on': True}])"
    )
    script("", body, "\"changed\"") { fake =>
      assertEquals(fake.next("panel"), "panel false P")
      fake.on(fake.scripts.command("demo", "go"))
      assertEquals(fake.next("panel"), "panel true P")
      fake.on(fake.scripts.panelUsed(
        "demo",
        "s",
        Some(com.google.gson.JsonPrimitive(false)),
        JsonParser.parseString("""{"s":false}""").getAsJsonObject
      ))
      assertEquals(fake.next("message"), "message sFalse{'s': False}")
      fake.on(fake.scripts.sync(fake.installed, false))
      assertEquals(fake.next("panel"), "panel false gone")
      assert(!fake.scripts.isRunning("demo"))
    }
  }
  test("Only wanted events arrive, waiting ones are merged, own edits are not echoed") {
    val body = Fake.loop("if k != 'start':\n    send(do='message', text=k + str(e['version']))\n    time.sleep(0.4)")
    script("", body, "\"changed\"") { fake =>
      assert(!fake.scripts.wants("saved"))
      fake.on(fake.scripts.notify("saved"))
      fake.on(fake.scripts.notify("changed", Some("demo")))
      (1 to 50).foreach { version =>
        fake.state = fake.state.copy(version = version)
        fake.on(fake.scripts.notify("changed"))
      }
      var last = ""
      var count = 0
      while last != "message changed50" do
        last = fake.next("message")
        count += 1
      assert(count <= 5, s"$count events")
    }
  }
  test("A script that hangs is stopped, and after the second time stays off") {
    script("", Fake.loop("if k == 'command':\n    while True: pass"), answer = 2.seconds) { fake =>
      fake.on(fake.scripts.command("demo", "go"))
      fake.next("message it stopped")
      fake.on(fake.scripts.command("demo", "go"))
      assert(fake.next("off").contains("did not finish the event \"command\""))
      assert(!fake.scripts.isRunning("demo"))
      assert(fake.scripts.trouble("demo").nonEmpty)
    }
  }
  test("A script that was switched off a moment before aivrelon ends does not outlive it") {
    script(
      "",
      """import os
print(os.getpid(), file=sys.stderr, flush=True)
for line in sys.stdin: send(do='done')
time.sleep(60)
"""
    ) { fake =>
      val pid = fake.next("log ").stripPrefix("log ").trim.toLong
      val program = ProcessHandle.of(pid).get
      fake.on(fake.scripts.stop("demo"))
      // The pools end with the program; only a thread that is no daemon holds it until the script is gone.
      val holders = Thread.getAllStackTraces.keySet.asScala.filter(_.getName == "aivrelon-end-plugin")
      assert(holders.nonEmpty && holders.forall(!_.isDaemon), holders)
      program.onExit().get(10, TimeUnit.SECONDS)
    }
  }
  test("A script that is switched on again waits until the one before it is gone") {
    script(
      "",
      "import os\nprint(os.getpid(), file=sys.stderr, flush=True)\nfor line in sys.stdin: send(do='done')\ntime.sleep(60)\n"
    ) {
      fake =>
        def started() = ProcessHandle.of(fake.next("log ").stripPrefix("log ").trim.toLong)
        val first = started().get
        fake.on {
          fake.scripts.sync(Vector.empty, true)
          fake.scripts.sync(fake.installed, true)
          assert(!fake.scripts.isRunning("demo"), "both would write the same files")
        }
        started()
        assert(!first.isAlive)
        // Switched off while it waits: it does not come at all. Whoever replaces the plugin gets the one that ends.
        val left = fake.on {
          fake.scripts.sync(Vector.empty, true)
          fake.scripts.sync(fake.installed, true)
          fake.scripts.release("demo")
        }
        assertEquals(left.size, 1)
        assert(PluginScript.stopNow(left))
        Thread.sleep(500)
        assert(!fake.on(fake.scripts.isRunning("demo")))
    }
  }
  test("Every start is asked about again, also the one after a failure") {
    assume(python.nonEmpty, "Python is not installed")
    val fake = Fake("", "raise ValueError('oops')\n")
    @volatile var asked = 0
    val scripts = PluginScripts(
      fake,
      work => fake.ui.execute(work),
      barred = _ => { asked += 1; Option.when(asked > 1)("changed meanwhile") }
    )
    try
      fake.on(scripts.sync(fake.installed, true))
      fake.next("message it stopped")
      assertEquals(fake.next("blocked"), "blocked changed meanwhile")
      assert(!fake.on(scripts.isRunning("demo")))
      assertEquals(scripts.trouble("demo"), Some("changed meanwhile"))
    finally
      fake.on(scripts.close())
      fake.finish()
  }
  test("A crash shows what the script printed last") {
    script("", "raise ValueError('oops')\n") { fake =>
      val reason = fake.next("off")
      assert(reason.contains("exit code 1") && reason.contains("ValueError: oops"), reason)
    }
  }
  test("A flood of messages and a script that never reads do not stop the editor") {
    script("", "while True: send(do='message', text='x')\n")(fake => assert(fake.next("off").contains("too many")))
    script("", "time.sleep(60)\n", answer = 1.second) { fake =>
      fake.state = fake.state.copy(text = "y" * 1000000)
      assert(fake.next("off").contains("did not finish the event \"start\""))
    }
  }
  test("Debug output and unknown actions are reported, not fatal") {
    script(
      "",
      Fake.loop(
        "print('hello')\nsend(do='mesage', text='x', id=5) if k == 'start' else send(do='message', text=e['error'])"
      )
    ) { fake =>
      assertEquals(fake.next("log"), "log hello")
      assert(fake.next("message").contains("Did you mean \"message\"?"))
    }
  }
  test("A missing program switches the plugin off with advice") {
    assume(python.nonEmpty, "Python is not installed")
    val fake = Fake("", "")
    try
      val scripts = PluginScripts(fake, _.run(), locate = _ => None)
      scripts.sync(fake.installed, true)
      assert(fake.next("off").contains("was not found on this computer"))
    finally fake.finish()
  }
  test("Mistakes in a panel are named") {
    def problems(items: String) =
      PluginPanel.parse(JsonParser.parseString(s"""{"do":"panel","title":"T","items":[$items]}""").getAsJsonObject)
        .left.getOrElse(Vector.empty).map(_.toString).mkString("\n")
    assert(problems("""{"type":"buton","id":"a","text":"A"}""").contains("Did you mean \"button\"?"))
    assert(problems("""{"type":"slider","id":"a","label":"A","min":5,"max":1}""").contains("items[0].max"))
    assert(problems(
      """{"type":"button","id":"a","text":"A"},{"type":"field","id":"a","label":"B"}"""
    ).contains("more than once"))
    assert(problems("""{"type":"table","columns":["A"],"rows":[[1]]}""").contains("items[0].rows[0]"))
    assertEquals(problems("""{"type":"text","text":""},{"type":"field","id":"b","label":"B","value":""}"""), "")
  }
  test("plugin.json checks scripts") {
    def problems(more: String) = PluginManifest.parse(
      s"""{"id":"d","name":"D","version":"1.0.0","api":1,$more}"""
    ).left.getOrElse(Vector.empty).mkString("\n")
    assertEquals(problems(""""main":"a.py","commands":[{"id":"a","title":"A"}]"""), "")
    assert(problems(""""main":"a.ts"""").contains("runtime"))
    assertEquals(problems(""""main":"a.ts","runtime":["deno","run"]"""), "")
    assert(problems(""""main":"a.py","events":["save"]""").contains("Did you mean \"saved\"?"))
    assert(problems(
      """"events":["saved"],"commands":[{"id":"a","title":"A","insert":"x"}]"""
    ).contains("only for plugins with a \"main\""))
    assert(problems(""""commands":[{"id":"a","title":"A"}]""").contains("Add what the command does"))
  }

  private def example(name: String, state: EditorState)(check: (Fake, PluginScripts) => Unit): Unit =
    val dir = Path.of("examples", "plugins", name).toAbsolutePath
    val manifest = PluginManifest.read(dir).fold(p => fail(p.mkString("\n")), identity)
    val fake = Fake("", "")
    fake.state = state
    val scripts = PluginScripts(fake, work => fake.ui.execute(work))
    // The panel in `fake` belongs to its own scripts, so the example is watched through `scripts`.
    try
      fake.on(scripts.sync(Vector(InstalledPlugin(name, dir, Some(manifest), PluginState.On)), true))
      check(fake, scripts)
      assertEquals(scripts.trouble(name), None)
    finally
      fake.on(scripts.close())
      fake.finish()
  private def eventually(scripts: PluginScripts, id: String)(found: PluginPanel => Boolean): PluginPanel =
    val end = System.nanoTime() + 20.seconds.toNanos
    while !scripts.panel(id).exists(found) do
      assert(System.nanoTime() < end, s"last panel: ${scripts.panel(id)}")
      Thread.sleep(20)
    scripts.panel(id).get

  test("Example: the todo list follows the file and opens lines") {
    assume(python.nonEmpty, "Python is not installed")
    example("todo-list", EditorState(Some("a.py"), "Python", 1, "# TODO: one\nx = 1\n# FIXME two\n", "", 1, None)) {
      (fake, scripts) =>
        def rows(panel: PluginPanel) = panel.items.collectFirst { case PanelItem.Rows(_, rows) => rows }.get
        assertEquals(rows(eventually(scripts, "todo-list")(_ => true)), Vector("1" -> "1: one", "3" -> "3: two"))
        fake.on(scripts.panelUsed("todo-list", "notes", Some(com.google.gson.JsonPrimitive("3")), JsonObject()))
        assertEquals(fake.next("open"), "open a.py 3")
        fake.on(scripts.panelUsed("todo-list", "fixme", Some(com.google.gson.JsonPrimitive(false)), JsonObject()))
        eventually(scripts, "todo-list")(rows(_).size == 1)
    }
  }
  test("Example: tidy text edits the file and asks the AI") {
    assume(node.nonEmpty, "Node is not installed")
    example("tidy-text", EditorState(Some("a.js"), "Text", 1, "a  \n\n\n\nb\n", "", 1, None)) { (fake, scripts) =>
      fake.on(scripts.command("tidy-text", "tidy"))
      assertEquals(fake.next("text"), "text a\n\nb\n")
      fake.state = fake.state.copy(selection = "let q = 1")
      fake.on(scripts.panelUsed(
        "tidy-text",
        "name",
        None,
        JsonParser.parseString("""{"trim":true,"blank":1,"hint":"price"}""").getAsJsonObject
      ))
      eventually(scripts, "tidy-text")(_.items.contains(PanelItem.Text("Asking…", "code")))
      assert(fake.question.contains("let q = 1") && fake.question.contains("price"))
      fake.request.complete(Right("price"))
      eventually(scripts, "tidy-text")(_.items.contains(PanelItem.Text("price", "code")))
    }
  }
