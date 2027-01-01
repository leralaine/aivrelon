package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import java.util.zip.{ZipEntry, ZipOutputStream}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class PluginTest extends munit.FunSuite:
  private val simple = """{
    "id": "explain-simply", "name": "Explain simply", "version": "1.0.0", "api": 1,
    "commands": [{
      "id": "explain", "title": "Explain simply", "show": ["editor-menu", "ai-panel"],
      "shortcut": "Shortcut+Shift+E", "ask": "Explain this code in simple words:\n${selection}"
    }]
  }"""
  private def minimal(more: String, id: String = "demo", version: String = "1.0.0") =
    s"""{"id":"$id","name":"Demo","version":"$version","api":1,$more}"""
  private val insert = """"commands":[{"id":"a","title":"A","insert":"x"}]"""
  private def problems(json: String): Vector[String] =
    PluginManifest.parse(json).left.getOrElse(Vector.empty).map(_.toString)
  private def fails(json: String, parts: String*): Unit =
    val found = problems(json)
    parts.foreach(part => assert(found.exists(_.contains(part)), s"no \"$part\" in $found"))

  private val store = FunFixture[(Path, PluginStore)](
    _ =>
      val dir = Files.createTempDirectory("aivrelon-plugins-").toRealPath()
      (
        dir,
        PluginStore(
          dir.resolve("installed"),
          Preferences.userRoot().node("aivrelon-plugin-test-" + java.util.UUID.randomUUID())
        )
      )
    ,
    (dir, _) =>
      Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete)
      Preferences.userRoot().childrenNames().filter(_.startsWith("aivrelon-plugin-test-")).foreach(name =>
        Preferences.userRoot().node(name).removeNode()
      )
  )
  private def folder(dir: Path, name: String, json: String, files: (String, String)*): Path =
    val result = Files.createDirectories(dir.resolve(name))
    Files.writeString(result.resolve("plugin.json"), json)
    files.foreach { (file, text) =>
      Files.createDirectories(result.resolve(file).getParent)
      Files.writeString(result.resolve(file), text)
    }
    result
  private def zip(dir: Path, entries: (String, String)*): Path =
    val file = dir.resolve(java.util.UUID.randomUUID().toString + ".aivplugin")
    Using.resource(ZipOutputStream(Files.newOutputStream(file))) { out =>
      entries.foreach { (name, text) =>
        out.putNextEntry(ZipEntry(name))
        out.write(text.getBytes("UTF-8"))
        out.closeEntry()
      }
    }
    file
  private def refused(store: PluginStore, source: Path, part: String): Unit =
    val error = intercept[PluginError](store.prepare(source))
    assert(error.getMessage.contains(part), error.getMessage)
    assertEquals(leftovers(store), Vector.empty)
  private def leftovers(store: PluginStore): Vector[String] =
    if !Files.isDirectory(store.root) then Vector.empty
    else
      Using.resource(
        Files.list(store.root)
      )(_.iterator().asScala.map(_.getFileName.toString).filter(_.startsWith(".")).toVector)

  test("The example from the specification is a valid simple plugin"):
    val manifest = PluginManifest.parse(simple).fold(found => fail(found.mkString("\n")), identity)
    assertEquals(manifest.level, PluginLevel.Simple)
    assertEquals(manifest.permissions, Set(PluginPermission.Ai))
    assertEquals(manifest.commands.head.show, Set("editor-menu", "ai-panel"))

  test("Mistakes name the field and suggest the fix"):
    fails(
      """{"id":"My Plugin","nmae":"x","version":"1","api":1}""",
      "id: Use 1-64",
      "nmae: Unknown \"nmae\". Did you mean \"name\"?",
      "name: This field is required",
      "version: Use three numbers"
    )
    fails(
      minimal(""""commands":[{"id":"a","title":"A","show":["editor-men"],"ask":"${selecton}","shortcut":"E"}]"""),
      "commands[0].show[0]: Unknown \"editor-men\". Did you mean \"editor-menu\"?",
      "commands[0].ask: Unknown \"selecton\". Did you mean \"selection\"?",
      "commands[0].shortcut"
    )
    fails(
      minimal(""""commands":[{"id":"a","title":"A"},{"id":"a","title":"A","ask":"x","insert":"y"}]"""),
      "commands[0]: Add what the command does",
      "commands[1]: Keep only one of \"ask\", \"insert\"",
      "\"a\" is used more than once"
    )
    fails(minimal(""""permissions":["files.raed"],"commands":{}"""), "permissions[0]", "commands: Write a list")
    fails(minimal(""""description":"nothing""""), "does nothing yet")
    fails(
      """{"id":"demo","name":"Demo","version":"1.0.0","api":2,""" + insert + "}",
      "supports api 1, the plugin asks for 2"
    )
    fails("""{"id":"demo","name":"Demo","version":"1.0.0","api":"1",""" + insert + "}", "without quotes")

  test("Broken JSON points to the place"):
    fails("{\n  \"id\": \"demo\"\n  \"name\": \"x\"\n}", "near line 3")
    fails("{'id': 1}", "not valid JSON")
    fails(minimal(insert) + " extra", "not valid JSON")
    fails("[]", "must start with {")

  test("Programs are argument lists with a fixed name"):
    fails(minimal(""""commands":[{"id":"a","title":"A","run":"npm test"}]"""), "commands[0].run: Write a list")
    fails(minimal(""""commands":[{"id":"a","title":"A","run":["${selection}"]}]"""), "program name must be fixed")
    val manifest = PluginManifest.parse(
      minimal(""""commands":[{"id":"a","title":"Test","run":["npm","test","${input:Which test}"]}]""")
    ).toOption.get
    assertEquals(manifest.permissions, Set(PluginPermission.Run))
    assert(PluginPage.consentText(manifest).contains("npm test"))

  test("Scripts and full access need their files and get a warning"):
    val script =
      PluginManifest.parse(minimal(""""main":"main.py","permissions":["files.read"]"""), _ == "main.py").toOption.get
    assertEquals(script.level, PluginLevel.Script)
    assert(PluginPage.warning(script).nonEmpty)
    val full = PluginManifest.parse(minimal(""""jar":"a.jar","class":"demo.Main"""")).toOption.get
    assertEquals(full.permissions, Set(PluginPermission.Full))
    assertEquals(
      PluginManifest.parse(minimal(""""main":"main.py""""), _ => false).left.toOption.get.map(_.field),
      Vector("main")
    )
    fails(minimal(""""jar":"a.jar""""), "class: Add the class")
    fails(minimal(insert + ""","permissions":["full"]"""), "only for plugins with a \"jar\"")

  test("Plugin themes are checked for contrast"):
    val theme =
      """"themes":[{"id":"t","name":"T","base":"dark","background":"#101010","panel":"#202020","text":"%s","muted":"#aaaaaa","accent":"#88aaff","codeBackground":"#000000"}]"""
    assert(PluginManifest.parse(minimal(theme.format("#ffffff"))).isRight)
    fails(minimal(theme.format("#222222")), "themes[0]: Text/background contrast")

  store.test("A folder is installed, switched, updated and removed") { (dir, store) =>
    val source = folder(dir, "source", simple, "docs/readme.txt" -> "hi", ".git/config" -> "secret")
    val prepared = store.prepare(source)
    assertEquals(store.list, Vector.empty)
    store.install(prepared)
    assertEquals(store.list.map(plugin => (plugin.folder, plugin.state)), Vector(("explain-simply", PluginState.On)))
    assert(Files.exists(store.root.resolve("explain-simply/docs/readme.txt")))
    assert(!Files.exists(store.root.resolve("explain-simply/.git")))
    store.turn("explain-simply", false)
    assertEquals(store.list.head.state, PluginState.Off)
    Files.writeString(source.resolve("plugin.json"), simple.replace("1.0.0", "1.1.0"))
    val update = store.prepare(source)
    assertEquals(update.replaces.map(_.version), Some("1.0.0"))
    store.install(update)
    assertEquals(
      store.list.map(plugin => (plugin.manifest.get.version, plugin.state)),
      Vector(("1.1.0", PluginState.On))
    )
    assertEquals(leftovers(store), Vector.empty)
    store.remove(store.list.head)
    assertEquals(store.list, Vector.empty)
    assert(Files.exists(source.resolve("plugin.json")))
  }

  store.test("Plugin Studio hands over a folder once, and old or strange requests are dropped") { (dir, _) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    assertEquals(requests.take(), Vector.empty)
    val plugin = folder(dir, "a", minimal(insert))
    requests.request("demo", plugin)
    val asked = requests.request("demo", plugin)
    val copy = Path.of(Files.readString(home.resolve("try").resolve("demo")))
    assertEquals(asked.folder, copy)
    assertEquals(Files.readString(copy.resolve("plugin.json")), minimal(insert), "an older aivrelon reads a copy")
    assert(requests.waiting(asked))
    // What is saved later does not get there: an older aivrelon hears no stop.
    Files.writeString(plugin.resolve("later.py"), "x")
    val taken = requests.take()
    assertEquals(taken, Vector(asked))
    assert(!Files.exists(copy.resolve("later.py")))
    assert(!requests.waiting(asked))
    assertEquals(requests.take(), Vector.empty)
    requests.request("demo", plugin)
    assertEquals(requests.take(java.time.Instant.now().plusSeconds(3600)), Vector.empty)
    Vector("relative/path", dir.resolve("missing").toString, "", "x" * 5000).foreach { text =>
      Files.writeString(home.resolve("try").resolve("odd"), text)
      assertEquals(requests.take(), Vector.empty)
    }
    Vector(
      TryOutcome.Installed,
      TryOutcome.Declined,
      TryOutcome.Superseded,
      TryOutcome.Withdrawn,
      TryOutcome.Expired,
      TryOutcome.Failed("plugin.json:\nid: no")
    ).foreach { outcome =>
      requests.answer(taken.head, outcome)
      assertEquals(requests.outcome(asked), Some(outcome))
      assertEquals(requests.outcome(asked), None)
    }
    assertEquals(
      Using.resource(Files.list(home.resolve("try")))(_.count()) + Using.resource(Files.list(home.resolve("tried")))(
        _.count()
      ),
      0L,
      "nothing is left behind"
    )
    val program = Files.writeString(dir.resolve("aivrelon"), "")
    assertEquals(requests.app, None)
    requests.installedAt(program, requests.version(program))
    assertEquals(requests.app, Some(program))
  }
  store.test("A released Plugin Studio writes its own folder, and later saves come quietly") { (dir, store) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    val author = folder(dir, "a", minimal(insert))
    Files.createDirectories(home.resolve("try"))
    Files.writeString(home.resolve("try").resolve("demo"), author.toString)
    val asked = requests.take().head
    assert(asked.updates, "it is the folder of the author and not a copy")
    store.install(store.prepare(asked.folder), tried = asked.updates)
    assert(store.quiet(store.prepare(author)))
  }

  store.test("A later Plugin Studio may say more, and a later aivrelon may answer otherwise") { (dir, _) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    val program = Files.writeString(dir.resolve("program"), "")
    val me = PluginTry.Target(program, requests.version(program))
    val asked = requests.request("demo", folder(dir, "a", minimal(insert)), Some(me))
    val file = Using.resource(Files.list(home.resolve("try2")))(_.findFirst.get)
    Files.writeString(file, Files.readString(file) + "\nsomething new")
    assertEquals(requests.take(program = Some(me)), Vector(asked))
    requests.answer(asked, TryOutcome.Installed)
    Files.writeString(home.resolve("tried").resolve(s"demo@${asked.route}@${asked.turn}"), "postponed")
    assert(requests.outcome(asked).exists {
      case TryOutcome.Failed(reason) => reason.contains("postponed")
      case _                         => false
    })
  }

  store.test("A missing list of files is not blamed on anybody, and old files go when the user says so") {
    (dir, store) =>
      store.install(store.prepare(folder(dir, "a", minimal(insert), "settings.py" -> "1")))
      Files.writeString(store.root.resolve("demo").resolve("settings.py"), "2")
      store.install(store.prepare(folder(dir, "b", minimal(insert, version = "1.0.1"), "settings.py" -> "1")))
      val kept = store.list.head
      assert(PluginFiles.spared(kept.dir).nonEmpty)
      store.clearSpared(kept, PluginFiles.sparedNow(kept.dir))
      assert(PluginFiles.spared(kept.dir).isEmpty)
      val manifest = kept.manifest.get
      Files.delete(kept.dir.resolve(PluginFiles.name))
      assert(store.unlisted(manifest, kept.dir))
      assert(store.barred(manifest).exists(_.startsWith("The list of the files")))
  }

  store.test("A file in the way of a folder of old files does not stop an update") { (dir, store) =>
    store.install(store.prepare(folder(dir, "a", minimal(insert))))
    val installed = store.root.resolve("demo")
    Files.createDirectories(installed.resolve(PluginFiles.aside))
    Files.writeString(installed.resolve(PluginFiles.aside).resolve("lib"), "old")
    Files.createDirectories(installed.resolve("lib"))
    Files.writeString(installed.resolve("lib").resolve("own.py"), "mine")
    store.install(store.prepare(folder(dir, "b", minimal(insert, version = "1.0.1"))))
    assertEquals(Files.readString(installed.resolve(PluginFiles.aside).resolve("lib-2").resolve("own.py")), "mine")
  }

  store.test("Only an aivrelon that answers finds the requests that need an answer") { (dir, _) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    val plugin = folder(dir, "a", minimal(insert))
    val program = Files.writeString(dir.resolve("aivrelon"), "")
    assert(!requests.speaks(program))
    val me = PluginTry.Target(program, requests.version(program))
    requests.installedAt(program, me.version)
    assert(requests.speaks(program))
    // Another version was put in its place.
    Files.setLastModifiedTime(program, java.nio.file.attribute.FileTime.fromMillis(1000))
    assert(!requests.speaks(program))
    var told = Option.empty[TryRequest]
    val asked = requests.request(
      "demo",
      plugin,
      Some(me),
      announce = made =>
        told = Some(made)
        assert(!requests.waiting(made), "it is known before anybody can take the request")
    )
    assertEquals(told, Some(asked))
    assert(!Files.exists(home.resolve("try/demo")), "an older aivrelon does not see it")
    assert(requests.waiting(asked))
    // The number is in the file, so the time that a disk keeps does not matter.
    val file = Using.resource(Files.list(home.resolve("try2")))(_.findFirst.get)
    Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1000))
    // Another aivrelon that runs too leaves it alone, and so does another version in the same place.
    val second = Files.writeString(dir.resolve("second"), "")
    assertEquals(requests.take(program = Some(PluginTry.Target(second, me.version))), Vector.empty)
    assertEquals(requests.take(program = Some(PluginTry.Target(program, requests.version(program)))), Vector.empty)
    assertEquals(requests.take(), Vector.empty)
    assertEquals(requests.take(program = Some(me)), Vector(asked))
    val next = requests.request("demo", plugin, Some(me), asked.route)
    assert(next.turn > asked.turn)
    requests.withdraw(next)
    assertEquals(requests.take(program = Some(me)), Vector.empty)
    // Nobody is asked about one that was found too late or whose folder is gone, and Plugin Studio hears why.
    val slept = requests.request("demo", plugin, Some(me))
    assertEquals(requests.take(java.time.Instant.now().plusSeconds(3600), Some(me)), Vector.empty)
    assertEquals(requests.outcome(slept), Some(TryOutcome.Expired))
    val lost = requests.request("demo", dir.resolve("gone"), Some(me))
    assertEquals(requests.take(program = Some(me)), Vector.empty)
    assert(requests.outcome(lost).exists(_.isInstanceOf[TryOutcome.Failed]))
  }
  store.test("Two Plugin Studios never take back or answer each other's requests") { (dir, _) =>
    val requests = PluginTry(dir.resolve("home"))
    val program = Files.writeString(dir.resolve("aivrelon"), "")
    val me = Some(PluginTry.Target(program, requests.version(program)))
    val (one, two) = (folder(dir, "a", minimal(insert)), folder(dir, "b", minimal(insert)))
    // In every order: the older one stops last, or the newer one does.
    Vector(true, false).foreach { olderFirst =>
      val first = requests.request("demo", one, me)
      val second = requests.request("demo", two, me)
      val taken = requests.take(program = me)
      assertEquals(taken.map(_.folder).toSet, Set(one, two))
      val (stops, goes) = if olderFirst then (first, second) else (second, first)
      requests.withdraw(stops)
      assert(requests.withdrawn(stops) && !requests.withdrawn(goes))
      requests.answer(goes, TryOutcome.Installed)
      assertEquals(requests.outcome(stops), None)
      assertEquals(requests.outcome(goes), Some(TryOutcome.Installed))
      requests.withdraw(goes)
      assert(requests.withdrawn(stops) && requests.withdrawn(goes))
    }
    // The same for older programs: only the own copy goes.
    val first = requests.request("demo", one)
    val second = requests.request("demo", two)
    requests.withdraw(first)
    assert(!Files.exists(first.folder) && Files.exists(second.folder) && requests.waiting(second))
  }
  store.test("A stop that cannot be written is not a stop") { (dir, _) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    val asked = requests.request("demo", folder(dir, "a", minimal(insert)))
    Files.writeString(home.resolve("tried"), "in the way")
    assert(scala.util.Try(requests.withdraw(asked)).isFailure)
  }
  store.test("A stop takes the copy for an older aivrelon away, and a failed request leaves nothing") { (dir, _) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    val plugin = folder(dir, "a", minimal(insert))
    val asked = requests.request("demo", plugin)
    val taken = requests.take().head
    requests.withdraw(asked)
    assert(!Files.exists(taken.folder), "one that has read the path only now finds nothing")
    Files.delete(plugin.resolve("plugin.json"))
    intercept[PluginError](requests.request("demo", plugin))
    def names(place: String) =
      Using.resource(Files.list(home.resolve(place)))(_.iterator().asScala.map(_.getFileName.toString).toVector)
    assertEquals(names("try") ++ names("tries"), Vector.empty)
  }
  store.test("A folder is not copied while Plugin Studio writes it") { (dir, store) =>
    val plugin = folder(dir, "a", minimal(insert))
    val writing = PluginWriting(dir)
    val started = java.util.concurrent.CountDownLatch(1)
    val writer = Threads.io { () =>
      writing.during(plugin) {
        Files.writeString(plugin.resolve("one.txt"), "new")
        started.countDown()
        Thread.sleep(400)
        Files.writeString(plugin.resolve("two.txt"), "new")
      }
    }
    started.await()
    val made = store.prepare(plugin)
    writer.join()
    assertEquals(
      Vector("one.txt", "two.txt").filter(name => Files.exists(made.dir.resolve(name))),
      Vector("one.txt", "two.txt")
    )
    store.discard(made)
    // The program ended in the middle, or could neither finish nor go back: nobody knows what fits together.
    val mark = dir.resolve("saving").resolve(
      java.util.UUID.nameUUIDFromBytes(plugin.toString.getBytes("UTF-8")).toString + "@left"
    )
    Files.writeString(mark, "999999999 long ago")
    Files.setLastModifiedTime(mark, java.nio.file.attribute.FileTime.fromMillis(1000))
    assert(!writing.busy(plugin) && writing.unfinished(plugin))
    refused(store, plugin, "could not finish saving")
    writing.settle(plugin, writing.left(plugin))
    assert(!writing.unfinished(plugin))
    assertEquals(writing.during[Int](plugin, _ => false)(1), 1)
    refused(store, plugin, "could not finish saving")
    writing.settle(plugin, writing.left(plugin))
    intercept[IllegalStateException](writing.during(plugin)(throw IllegalStateException("x")))
    assert(writing.unfinished(plugin))
    writing.settle(plugin, writing.left(plugin))
    store.discard(store.prepare(plugin))
  }
  store.test("A folder that does not rest is not copied, and the program that says so is right about the file") {
    (dir, _) =>
      import scala.concurrent.duration.*
      val store = PluginStore(dir.resolve("installed"), null, 300.millis)
      val plugin = folder(dir, "a", minimal(insert), "debug.log" -> "0")
      // Large enough that every copy meets a change.
      Files.write(plugin.resolve("large.bin"), new Array[Byte](20 * 1024 * 1024))
      @volatile var going = true
      val started = java.util.concurrent.CountDownLatch(3)
      // Without a pause: a writer that sleeps, or has not begun yet, leaves a quiet moment in which a whole copy fits on
      // a busy machine (it did on GitHub's Linux runner).
      val writer = Threads.io { () =>
        var count = 0
        while going do
          count += 1
          Files.writeString(plugin.resolve("debug.log"), count.toString)
          started.countDown()
          Thread.`yield`()
      }
      assert(started.await(10, java.util.concurrent.TimeUnit.SECONDS), "the writer did not start")
      try refused(store, plugin, "still changing (\"debug.log\")")
      finally
        going = false
        writer.join()
      // The same while Studio does not come to the end.
      PluginWriting(dir).during(plugin)(refused(store, plugin, "still writing"))
      store.discard(store.prepare(plugin))
  }
  store.test("An answer belongs to one request of Plugin Studio, however late it comes") { (dir, _) =>
    val requests = PluginTry(dir.resolve("home"))
    val plugin = folder(dir, "a", minimal(insert))
    val file = Files.writeString(dir.resolve("aivrelon"), "")
    val program = Some(PluginTry.Target(file, requests.version(file)))
    val asked = requests.request("demo", plugin, program)
    val first = requests.take(program = program).head
    val second = requests.request("demo", plugin, program, asked.route)
    // The user answers the first question only now, and somebody still waits for that answer.
    requests.answer(second, TryOutcome.Installed)
    requests.answer(first, TryOutcome.Declined)
    assertEquals(requests.outcome(first), Some(TryOutcome.Declined))
    assertEquals(requests.outcome(second), Some(TryOutcome.Installed))
    assertEquals(requests.outcome(second), None)
    assert(requests.waiting(second), "the newer request is still there")
    // A stop is for all of this route, and what is asked after it has another one.
    requests.withdraw(second)
    assert(requests.withdrawn(first) && requests.withdrawn(second))
    assertEquals(requests.take(program = program), Vector.empty)
    val third = requests.request("demo", plugin, program)
    assertEquals(requests.take(program = program), Vector(third))
  }
  store.test("What a plugin has stored in its folder stays when a new version comes") { (dir, store) =>
    val author = folder(
      dir,
      "a",
      minimal(""""main":"main.py""""),
      "main.py" -> "1",
      "help.txt" -> "1",
      "settings.json" -> "1",
      "words.txt" -> "1",
      "gone.txt" -> "1"
    )
    store.install(store.prepare(author), tried = true)
    val installed = store.root.resolve("demo")
    def text(name: String) = Files.readString(installed.resolve(name))
    Files.writeString(installed.resolve("notes.json"), "mine")
    Files.writeString(Files.createDirectories(installed.resolve("data")).resolve("a.db"), "mine")
    Files.writeString(installed.resolve("settings.json"), "mine")
    Files.writeString(installed.resolve("words.txt"), "mine")
    Files.writeString(author.resolve("help.txt"), "2")
    Files.writeString(author.resolve("words.txt"), "2")
    Files.writeString(author.resolve("main.py"), "2")
    Files.delete(author.resolve("gone.txt"))
    assertEquals(store.installQuietly(store.prepare(author)), QuietUpdate.Installed)
    assertEquals(text("notes.json"), "mine")
    assertEquals(text("data/a.db"), "mine")
    assertEquals(text("settings.json"), "mine", "the author did not change this one")
    assertEquals(text("help.txt") + text("main.py"), "22")
    assert(!Files.exists(installed.resolve("gone.txt")), "it was the author's, and the author took it away")
    // Both have changed it: the plugin works with the new one, and nothing is lost.
    assertEquals(text("words.txt"), "2")
    assertEquals(text(".old-data/words.txt"), "mine")
    // The same once more, and what was put aside is still there.
    Files.writeString(author.resolve("main.py"), "3")
    assertEquals(store.installQuietly(store.prepare(author)), QuietUpdate.Installed)
    assertEquals(text("notes.json") + text("settings.json") + text(".old-data/words.txt"), "mineminemine")
    assertEquals(store.list.map(_.state), Vector(PluginState.On))
    assert(!Files.exists(author.resolve("notes.json")))
  }
  store.test("A program that somebody else put into an installed plugin needs a new answer") { (dir, store) =>
    val author = folder(dir, "a", minimal(""""main":"main.py""""), "main.py" -> "1", "help.py" -> "1")
    val installed = store.root.resolve("demo")
    def state = store.list.head.state
    Vector("main.py", "help.py").foreach { name =>
      store.install(store.prepare(author), tried = true)
      assertEquals(state, PluginState.On)
      Files.writeString(installed.resolve("notes.json"), "data may change")
      assertEquals(state, PluginState.On)
      val time = Files.getLastModifiedTime(installed.resolve(name))
      Files.writeString(installed.resolve(name), "other")
      Files.setLastModifiedTime(installed.resolve(name), time)
      assertEquals(state, PluginState.NeedsApproval, name)
      assertEquals(store.installQuietly(store.prepare(author)), QuietUpdate.Ask)
      store.approve(store.list.head)
      assertEquals(state, PluginState.On)
    }
    Files.delete(installed.resolve(PluginFiles.name))
    assertEquals(state, PluginState.NeedsApproval)
  }
  store.test("A plugin from before there was a list of its files goes on, and its data stay too") { (dir, store) =>
    folder(store.root, "demo", minimal(insert), "notes.json" -> "mine", "old.py" -> "1")
    store.approve(store.list.head)
    store.recover()
    assertEquals(store.list.map(_.state), Vector(PluginState.On))
    store.install(store.prepare(folder(dir, "a", minimal(insert, version = "1.0.1"))))
    assertEquals(Files.readString(store.root.resolve("demo/notes.json")), "mine")
    assert(!Files.exists(store.root.resolve("demo/old.py")))
  }
  store.test("What was written into the program of an older installation is not lost with the next version") {
    (dir, store) =>
      val main = """"runtime":["python3"],"main":"main.py""""
      folder(store.root, "demo", minimal(main), "main.py" -> "my own change")
      store.approve(store.list.head)
      store.recover()
      store.install(store.prepare(folder(dir, "a", minimal(main, version = "1.0.1"), "main.py" -> "new")))
      assertEquals(Files.readString(store.root.resolve("demo/main.py")), "new")
      assertEquals(
        Files.readString(store.root.resolve("demo").resolve(PluginFiles.aside).resolve("main.py")),
        "my own change"
      )
  }
  store.test("An answer is about the version that the question named") { (dir, store) =>
    val author = folder(dir, "a", minimal(insert))
    store.install(store.prepare(author))
    val asked = store.prepare(folder(dir, "b", minimal(insert, version = "2.0.0")))
    store.install(store.prepare(folder(dir, "c", minimal(insert, version = "1.5.0"))))
    val error = intercept[PluginError](store.install(asked, asked = true))
    assert(error.getMessage.contains("while the question was open"), error.getMessage)
    assertEquals(store.list.map(_.manifest.get.version), Vector("1.5.0"))
  }
  store.test("Switching a plugin off wins over an update that is already on its way") { (dir, store) =>
    val author = folder(dir, "a", minimal(insert))
    store.install(store.prepare(author), tried = true)
    Files.writeString(author.resolve("plugin.json"), minimal(insert, version = "1.0.1"))
    val update = store.prepare(author)
    assert(store.quiet(update))
    store.turn("demo", false)
    assertEquals(store.installQuietly(update), QuietUpdate.Ask)
    assertEquals(store.list.map(found => (found.state, found.manifest.get.version)), Vector((PluginState.Off, "1.0.0")))
    // The copy still waits for the answer of the user.
    store.install(update, tried = true)
    assertEquals(store.list.map(found => (found.state, found.manifest.get.version)), Vector((PluginState.On, "1.0.1")))
    store.turn("demo", false)
    store.install(store.prepare(author), update = true)
    assertEquals(store.list.map(_.state), Vector(PluginState.Off))
    // The user agreed that the new version may do more, not that it is switched on.
    Files.writeString(
      author.resolve("plugin.json"),
      minimal(""""commands":[{"id":"a","title":"A","run":["git"]}]""", version = "1.0.3")
    )
    store.install(store.prepare(author), update = true)
    assertEquals(store.list.map(found => (found.state, found.manifest.get.version)), Vector((PluginState.Off, "1.0.3")))
  }
  store.test("An update that comes late neither replaces a newer one nor wins over Stop") { (dir, store) =>
    val author = folder(dir, "a", minimal(insert))
    store.install(store.prepare(author), tried = true)
    def next(version: String) =
      Files.writeString(author.resolve("plugin.json"), minimal(insert, version = version))
      store.prepare(author)
    val (older, newer) = (next("1.0.1"), next("1.0.2"))
    def version = store.list.map(_.manifest.get.version)
    assertEquals(store.installQuietly(newer), QuietUpdate.Installed)
    assertEquals(store.installQuietly(older), QuietUpdate.Superseded)
    assertEquals(version, Vector("1.0.2"))
    assertEquals(store.installQuietly(next("1.0.3"), () => true), QuietUpdate.Withdrawn)
    assertEquals(version, Vector("1.0.2"))
    assertEquals(leftovers(store), Vector.empty)
  }
  store.test("The user agrees to the folder that was read, whatever a link leads to later") { (dir, store) =>
    assume(!PlatformTools.windows, "links need more rights there")
    val (one, two) = (folder(dir, "a", minimal(insert)), folder(dir, "b", minimal(insert, version = "1.0.1")))
    val link = Files.createSymbolicLink(dir.resolve("link"), one)
    val prepared = store.prepare(link)
    Files.delete(link)
    Files.createSymbolicLink(link, two)
    store.install(prepared, tried = true)
    assertEquals(store.installQuietly(store.prepare(link)), QuietUpdate.Ask)
    assertEquals(store.installQuietly(store.prepare(one)), QuietUpdate.Installed)
    // A plugin that is broken on the disk is not replaced quietly either.
    Files.writeString(store.root.resolve("demo/plugin.json"), "{")
    assertEquals(store.installQuietly(store.prepare(one)), QuietUpdate.Ask)
  }
  store.test("A finished package among the files is not installed and takes no place") { (dir, store) =>
    val source = folder(dir, "a", minimal(insert), "old.aivplugin" -> "x", "sub/OLD.AIVPACKAGE" -> "x", "ok.txt" -> "x")
    store.install(store.prepare(source))
    val installed = store.root.resolve("demo")
    assert(Files.exists(installed.resolve("ok.txt")))
    assert(!Files.exists(installed.resolve("old.aivplugin")) && !Files.exists(installed.resolve("sub/OLD.AIVPACKAGE")))
  }
  store.test("A build never writes over plugin.json or the sources") { (dir, store) =>
    val code =
      "package demo; public class Main implements aivrelon.plugin.Plugin { public void start(aivrelon.plugin.PluginContext context) {} }"
    def source(name: String, jar: String) =
      folder(dir, name, minimal(s""""jar":"$jar","class":"demo.Main""""), "src/demo/Main.java" -> code)
    val good = store.prepare(source("good", "plugin.jar"))
    store.install(good)
    Vector("plugin.json", "src/demo/Main.java", "src/plugin.jar", "../plugin.jar", "/plugin.jar").zipWithIndex.foreach {
      (jar, index) =>
        val error = intercept[PluginError](store.prepare(source("bad" + index, jar)))
        assertEquals(error.problems.map(_.field), Vector("jar"), jar)
    }
    assertEquals(store.list.map(_.state), Vector(PluginState.On))
    Vector("./plugin.jar", "lib/plugin.jar", "missing/../plugin.jar").zipWithIndex.foreach { (jar, index) =>
      val made = store.prepare(source("fine" + index, jar))
      assert(Files.isRegularFile(made.dir.resolve(made.manifest.jar.get)), jar)
      store.discard(made)
    }
  }
  store.test("Only a plugin that is on, asks for nothing more and comes from the same folder is updated quietly") {
    (dir, store) =>
      val author = folder(dir, "a", minimal(insert))
      val copy = folder(dir, "b", minimal(insert, version = "1.0.1"))
      def quiet(from: Path) =
        val copy = store.prepare(from)
        try store.quiet(copy)
        finally store.discard(copy)
      assert(!quiet(author), "nobody agreed yet")
      store.install(store.prepare(author), tried = true)
      assert(quiet(author))
      assert(!quiet(copy), "the user agreed to another folder")
      store.turn("demo", false)
      assert(!quiet(author), "the user switched it off")
      assertEquals(store.list.map(_.state), Vector(PluginState.Off))
      store.turn("demo", true)
      assert(quiet(author))
      Files.writeString(
        author.resolve("plugin.json"),
        minimal(""""commands":[{"id":"a","title":"A","run":["git"]}]""", version = "1.0.2")
      )
      assert(!quiet(author), "it asks for more")
      Files.writeString(author.resolve("plugin.json"), minimal(insert))
      store.install(store.prepare(copy))
      assert(!quiet(author), "it was installed from elsewhere since")
      store.install(store.prepare(author), tried = true)
      store.remove(store.list.head)
      assert(!quiet(author), "it was removed")
  }
  store.test("With Java sources the jar is always built from them, however new the old jar is") { (dir, store) =>
    val code =
      "package demo; public class Main implements aivrelon.plugin.Plugin { public void start(aivrelon.plugin.PluginContext context) {} }"
    val source = folder(
      dir,
      "a",
      minimal(""""jar":"plugin.jar","class":"demo.Main""""),
      "src/demo/Main.java" -> code,
      "plugin.jar" -> "an old jar"
    )
    Files.setLastModifiedTime(
      source.resolve("plugin.jar"),
      java.nio.file.attribute.FileTime.from(java.time.Instant.now().plusSeconds(3600))
    )
    val archive = dir.resolve("a.aivplugin")
    Using.resource(java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) { zip =>
      Vector("plugin.json", "src/demo/Main.java", "plugin.jar").foreach { name =>
        zip.putNextEntry(java.util.zip.ZipEntry(name))
        Files.copy(source.resolve(name), zip)
        zip.closeEntry()
      }
    }
    Vector(source, archive).foreach { from =>
      val plugin = store.prepare(from)
      val names = Using.resource(java.util.zip.ZipFile(plugin.dir.resolve("plugin.jar").toFile))(
        _.stream().map(_.getName).toList
      )
      assert(names.contains("demo/Main.class"), s"$from: $names")
      store.discard(plugin)
    }
  }
  store.test("Declining leaves nothing behind") { (dir, store) =>
    store.discard(store.prepare(folder(dir, "source", simple)))
    assertEquals(leftovers(store), Vector.empty)
    assertEquals(store.list, Vector.empty)
  }

  store.test("A plugin that asks for more needs a new answer") { (_, store) =>
    folder(store.root, "demo", minimal(insert))
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
    store.approve(store.list.head)
    assertEquals(store.list.head.state, PluginState.On)
    folder(store.root, "demo", minimal(insert + ""","permissions":["files.write"]"""))
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
    folder(store.root, "demo", minimal(insert + ""","main":"main.py""""), "main.py" -> "")
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
  }

  store.test("One broken plugin does not hide the others") { (_, store) =>
    folder(store.root, "good", minimal(insert, "good"))
    folder(store.root, "bad", "{")
    folder(store.root, "renamed", minimal(insert, "other"))
    val states = store.list.map(plugin => plugin.folder -> plugin.state).toMap
    assertEquals(states("good"), PluginState.NeedsApproval)
    assert(states("bad").isInstanceOf[PluginState.Broken])
    assert(states("renamed").isInstanceOf[PluginState.Broken])
  }

  store.test("Archives work with and without an outer folder") { (dir, store) =>
    store.install(store.prepare(zip(dir, "plugin.json" -> minimal(insert, "flat"))))
    store.install(store.prepare(zip(
      dir,
      "nested/plugin.json" -> minimal(insert, "nested"),
      "__MACOSX/nested/._plugin.json" -> "x"
    )))
    assertEquals(store.list.map(_.folder).toSet, Set("flat", "nested"))
    assertEquals(leftovers(store), Vector.empty)
  }

  store.test("Unsafe and damaged archives are refused") { (dir, store) =>
    for name <- Seq("../evil.txt", "/evil.txt", "a/../../evil.txt", "a\\..\\evil.txt", "C:/evil.txt") do
      refused(store, zip(dir, "plugin.json" -> minimal(insert), name -> "x"), "unsafe path")
    assert(!Files.exists(dir.resolve("evil.txt")))
    refused(store, Files.writeString(dir.resolve("text.aivplugin"), "hello"), "not an .aivplugin")
    val whole = Files.readAllBytes(zip(dir, "plugin.json" -> minimal(insert), "data.txt" -> "abc" * 5000))
    refused(store, Files.write(dir.resolve("cut.aivplugin"), whole.take(whole.length / 2)), "")
    refused(store, zip(dir, "readme.txt" -> "x"), "no plugin.json")
    refused(
      store,
      zip(dir, ("plugin.json" -> minimal(insert)) +: (1 to 5001).map(n => s"f$n" -> "")*),
      "more than 5000 files"
    )
  }

  store.test("Links and the installed folder itself are refused") { (dir, store) =>
    assume(!PlatformTools.windows, "links need extra rights on Windows")
    val secret = Files.writeString(dir.resolve("secret.txt"), "secret")
    val source = folder(dir, "source", minimal(insert))
    Files.createSymbolicLink(source.resolve("link.txt"), secret)
    refused(store, source, "is a link")
    store.install(store.prepare(folder(dir, "good", minimal(insert))))
    refused(store, store.root.resolve("demo"), "original plugin folder")
    refused(store, dir, "original plugin folder")
    Files.createSymbolicLink(store.root.resolve("linked"), dir.resolve("good"))
    assertEquals(store.list.map(_.folder), Vector("demo"))
  }

  store.test("A manifest cannot name files outside its folder") { (dir, store) =>
    Files.writeString(dir.resolve("outside.py"), "")
    refused(store, folder(dir, "source", minimal(""""main":"../outside.py"""")), "has no file")
    refused(
      store,
      folder(dir, "source", minimal(s""""main":"${dir.resolve("outside.py").toString.replace("\\", "/")}"""")),
      "has no file"
    )
  }

  store.test("An interrupted update brings the old version back") { (dir, store) =>
    store.install(store.prepare(folder(dir, "source", minimal(insert))))
    Files.move(store.root.resolve("demo"), store.root.resolve(".old-demo"))
    assertEquals(store.list, Vector.empty)
    store.recover()
    assertEquals(store.list.map(plugin => (plugin.folder, plugin.state)), Vector(("demo", PluginState.On)))
  }

  /** The state of the disk after a program ended before the settings were written: the new folder is in its place. */
  private def interrupted(dir: Path, name: String, prefs: Preferences): PluginStore =
    val store = PluginStore(dir.resolve("installed"), prefs)
    val author = folder(dir, name, minimal(insert))
    store.install(store.prepare(author), tried = true)
    store.turn("demo", false)
    val was = Vector("plugins", "plugins-tried").map(node =>
      java.util.Base64.getEncoder.encodeToString(prefs.node(node).get("demo", "").getBytes("UTF-8"))
    )
    val root = store.root
    Files.move(root.resolve("demo"), root.resolve(".old-demo"))
    folder(root, "demo", minimal(insert, version = "2.0.0"))
    prefs.node("plugins").put("demo", "on|FullAccess|ai,run")
    Files.writeString(root.resolve(".installing-demo"), ("replaced" +: was).mkString("\n"))
    store
  store.test("An update that ended before the answer of the user was written down is taken back") { (dir, _) =>
    val prefs = Preferences.userRoot().node("aivrelon-plugin-test-" + java.util.UUID.randomUUID())
    val store = interrupted(dir, "a", prefs)
    def now = store.list.map(found => (found.state, found.manifest.get.version))
    assert(now.head._1.isInstanceOf[PluginState.Broken], "until then it does not run")
    store.recover()
    assertEquals(now, Vector((PluginState.Off, "1.0.0")))
    assertEquals(prefs.node("plugins-tried").get("demo", ""), dir.resolve("a").toString)
    assertEquals(leftovers(store), Vector.empty)
    // A new installation does the same first, so the only good copy is never thrown away.
    val again = interrupted(dir, "b", prefs)
    val update = again.prepare(folder(dir, "c", minimal(insert, version = "3.0.0")))
    PluginRepositories.deleteTree(update.dir)
    intercept[PluginError](again.install(update))
    again.recover()
    assertEquals(again.list.map(_.manifest.get.version), Vector("1.0.0"))
  }
  store.test("A new plugin whose installation was interrupted is not there afterwards") { (dir, store) =>
    store.install(store.prepare(folder(dir, "a", minimal(insert))))
    Files.writeString(store.root.resolve(".installing-demo"), "new\n-\n-")
    store.recover()
    assertEquals(store.list, Vector.empty)
    assertEquals(store.allowed("demo"), None)
    assertEquals(leftovers(store), Vector.empty)
  }
  store.test("A large plugin that is being built does not hold the switches of the others") { (dir, store) =>
    store.install(store.prepare(folder(dir, "a", minimal(insert))))
    val large = folder(dir, "b", minimal(insert, id = "large"))
    // The store waits for Studio here, as it does for a slow disk.
    val copying = PluginWriting(dir).during(large) {
      val copying = Threads.io(() => { scala.util.Try(store.prepare(large)); () })
      Thread.sleep(150)
      val start = System.nanoTime()
      store.turn("demo", false)
      assert(System.nanoTime() - start < 1_000_000_000L)
      assert(copying.isAlive)
      copying
    }
    // It writes into the folder of this test, which is deleted now.
    copying.join(30000)
  }
  store.test("An update that starts another program is a question") { (dir, store) =>
    def command(program: String) = s""""commands":[{"id":"a","title":"A","run":["$program"]}]"""
    val author = folder(dir, "a", minimal(command("git")))
    store.install(store.prepare(author), tried = true)
    Files.writeString(author.resolve("plugin.json"), minimal(command("git"), version = "1.0.1"))
    assertEquals(store.installQuietly(store.prepare(author)), QuietUpdate.Installed)
    Files.writeString(author.resolve("plugin.json"), minimal(command("curl"), version = "1.0.2"))
    val update = store.prepare(author)
    assertEquals(store.installQuietly(update), QuietUpdate.Ask)
    // The same letters are another command when they are other arguments, and another script is another program.
    def parts(command: String) = minimal(s""""commands":[{"id":"a","title":"A","run":[$command]}]""", "other")
    val second = folder(dir, "second", parts(""""tool","a b""""))
    store.install(store.prepare(second), tried = true)
    assertEquals(store.installQuietly(store.prepare(second)), QuietUpdate.Installed)
    Files.writeString(second.resolve("plugin.json"), parts(""""tool","a","b""""))
    val split = store.prepare(second)
    assertEquals(store.installQuietly(split), QuietUpdate.Ask)
    val words = PluginPage.changes(split.replaces.get, split.manifest, None, None).mkString
    assert(words.contains("tool a b") && !words.contains("\"a b\""), words)
    val third = folder(dir, "third", minimal(""""main":"a.py"""", "third"), "a.py" -> "", "b.py" -> "")
    store.install(store.prepare(third), tried = true)
    Files.writeString(third.resolve("plugin.json"), minimal(""""main":"b.py"""", "third"))
    assertEquals(store.installQuietly(store.prepare(third)), QuietUpdate.Ask)
    store.turn("demo", false)
    val told = PluginPage.changes(
      update.replaces.get,
      update.manifest,
      store.allowed("demo"),
      Some(dir.resolve("other").toString)
    ).mkString("\n")
    Vector("switched off", author.toString, "   curl").foreach(part => assert(told.contains(part), told))
    assertEquals(PluginPage.changes(update.manifest, update.manifest, Some((true, Some("x"))), Some("x")), Vector.empty)
  }
  store.test("Neither the check nor the build takes sources that are not installed") { (dir, store) =>
    val source = folder(
      dir,
      "a",
      minimal(""""jar":"demo.jar","class":"demo.Main","permissions":["full"]"""),
      "src/demo/Main.java" -> "package demo; class Main { Helper helper; }",
      "src/.git/Helper.java" -> "package demo; class Helper {}"
    )
    assertEquals(PluginBuild.sources(source).map(_.getFileName.toString), Vector("Main.java"))
    refused(store, source, "Helper")
  }
  store.test("A save that fails while its folder is being copied stops the installation") { (dir, _) =>
    val plugin = folder(dir, "a", minimal(insert))
    val writing = PluginWriting(dir)
    val target = Files.createDirectories(dir.resolve("installed/copy"))
    val error = intercept[PluginError](PluginStore.settled(plugin, target, writing) {
      // It could neither finish nor go back, and since then nothing changes any more.
      writing.during(plugin, (_: Unit) => false)(())
    })
    assert(error.getMessage.contains("could not finish saving"), error.getMessage)
    // Whoever looks at the first failure has not seen the second one.
    val seen = writing.left(plugin)
    writing.during(plugin, (_: Unit) => false)(())
    writing.settle(plugin, seen)
    assert(writing.unfinished(plugin))
    writing.settle(plugin, writing.left(plugin))
    assert(!writing.unfinished(plugin))
    if !PlatformTools.windows then
      // Marks that nobody can read are no permission.
      val marks = dir.resolve("saving")
      Files.delete(marks)
      Files.writeString(marks, "in the way")
      assert(scala.util.Try(PluginStore.settled(plugin, target, writing)(())).isFailure)
  }
  store.test("Programs that did not come with a plugin neither run with the next version nor get lost") {
    (dir, store) =>
      val main = """"main":"start","runtime":["python3"]"""
      val author = folder(dir, "a", minimal(main), "start" -> "1", "rules.js" -> "1", "help.py" -> "1")
      store.install(store.prepare(author))
      val installed = store.root.resolve("demo")
      def text(name: String) = Files.readString(installed.resolve(name))
      Files.writeString(installed.resolve("start"), "edited")
      Files.writeString(installed.resolve("rules.js"), "mine")
      Files.writeString(installed.resolve("json.py"), "shadow")
      Files.writeString(installed.resolve("notes.txt"), "data")
      val now = store.list.head
      assertEquals(now.state, PluginState.NeedsApproval)
      assertEquals(PluginFiles.strangers(now.dir, now.manifest.get), Vector("json.py"))
      // The answer about the changed programs does not make them a part of what was installed.
      store.approve(now)
      assertEquals(store.list.head.state, PluginState.On)
      Files.writeString(author.resolve("plugin.json"), minimal(main, version = "1.0.1"))
      store.install(store.prepare(author))
      assertEquals(text("start") + text("rules.js") + text("notes.txt"), "11data")
      assert(!Files.exists(installed.resolve("json.py")))
      assertEquals(
        Vector("start", "rules.js", "json.py").map(name => text(".old-data/" + name)),
        Vector("edited", "mine", "shadow")
      )
      assert(!Files.exists(installed.resolve(".old-data/help.py")), "nobody changed it")
      assertEquals(store.list.head.state, PluginState.On)
      // They stay there, and only there.
      store.install(store.prepare(author))
      assertEquals(PluginFiles.spared(installed), Vector("json.py", "rules.js", "start"))
  }
  store.test("A link among the files of a plugin is a program of its own and stops nobody") { (dir, store) =>
    assume(!PlatformTools.windows, "Links need a permission on Windows")
    val main = """"main":"start.py""""
    store.install(store.prepare(folder(dir, "a", minimal(main), "start.py" -> "1")))
    store.install(store.prepare(folder(dir, "b", minimal(insert, "other"))))
    val installed = store.root.resolve("demo")
    val far = Files.writeString(dir.resolve("far.py"), "1")
    def link(to: Path) =
      Files.deleteIfExists(installed.resolve("extra.py"))
      Files.createSymbolicLink(installed.resolve("extra.py"), to)
    link(far)
    Files.createSymbolicLink(installed.resolve("nowhere.py"), dir.resolve("missing"))
    assertEquals(store.list.map(_.state), Vector.fill(2)(PluginState.On))
    def demo = store.list.find(_.folder == "demo").get
    assertEquals(PluginFiles.strangers(installed, demo.manifest.get), Vector("extra.py"))
    // An answer about a link is about the place it leads to and what lies there.
    Files.writeString(installed.resolve("start.py"), "2")
    assertEquals(demo.state, PluginState.NeedsApproval)
    store.approve(demo)
    assertEquals(demo.state, PluginState.On)
    link(Files.writeString(dir.resolve("other.py"), "1"))
    assertEquals(demo.state, PluginState.NeedsApproval)
    store.approve(demo)
    assertEquals(demo.state, PluginState.On)
    Files.writeString(dir.resolve("other.py"), "3")
    assertEquals(demo.state, PluginState.NeedsApproval)
  }
  store.test("A plugin whose files cannot be read does not hide the others") { (dir, store) =>
    assume(!PlatformTools.windows, "Windows has other permissions")
    store.install(store.prepare(folder(dir, "a", minimal(""""main":"start.py""""), "start.py" -> "1")))
    store.install(store.prepare(folder(dir, "b", minimal(insert, "other"))))
    val installed = store.root.resolve("demo")
    Files.delete(installed.resolve(PluginFiles.name))
    val closed = Files.createDirectories(installed.resolve("closed"))
    Files.setPosixFilePermissions(closed, java.util.Set.of())
    try
      assume(!Files.isReadable(closed), "This user reads everything")
      val all = store.list
      assertEquals(all.map(_.folder).toSet, Set("demo", "other"))
      assert(all.find(_.folder == "demo").exists(plugin => plugin.state != PluginState.On))
      assertEquals(all.find(_.folder == "other").map(_.state), Some(PluginState.On))
    finally
      Files.setPosixFilePermissions(closed, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
      ()
  }
  store.test("A program must lie where aivrelon installs it") { (dir, store) =>
    Vector("__pycache__/main.py", ".old-data/main.py").foreach { name =>
      val source = folder(dir, "a", minimal(s""""main":"$name""""), name -> "")
      refused(store, source, "does not install")
    }
    val source = folder(dir, "b", minimal(insert), "__pycache__/a.pyc" -> "", ".aivrelon-studio-1.tmp" -> "")
    val made = store.prepare(source)
    assertEquals(PluginFiles.scan(made.dir).keySet, Set("plugin.json"))
    // The answer is about the checked copy, also when it says the same afterwards.
    Files.writeString(made.dir.resolve("more.txt"), "x")
    assert(intercept[PluginError](store.install(made)).getMessage.contains("after it was checked"))
    assertEquals(store.list, Vector.empty)
  }
  store.test("What the user agreed to and switched is what the card showed") { (dir, store) =>
    val author = folder(dir, "a", minimal(""""main":"main.py""""), "main.py" -> "1")
    store.install(store.prepare(author))
    val main = store.root.resolve("demo/main.py")
    Files.writeString(main, "2")
    val shown = store.list.head
    // Changed once more while the question is open.
    Files.writeString(main, "3")
    assert(intercept[PluginError](store.approve(shown)).getMessage.contains("just changed"))
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
    store.approve(store.list.head)
    val manifest = store.list.head.manifest.get
    assertEquals(store.barred(manifest), None)
    Files.writeString(main, "4")
    assert(store.barred(manifest).exists(_.contains("agreed")))
    // Another aivrelon has put another version there.
    val old = store.list.head
    store.install(store.prepare(author))
    intercept[PluginError](store.turn(old, true))
    intercept[PluginError](store.remove(old))
    assertEquals(store.list.map(_.state), Vector(PluginState.On))
    store.turn(store.list.head, false)
    assert(store.barred(manifest).exists(_.contains("switched off")))
    store.remove(store.list.head)
    assertEquals(store.list, Vector.empty)
  }
  store.test("Replace leaves a plugin off that was switched off since the question") { (dir, store) =>
    val author = folder(dir, "a", minimal(insert))
    store.install(store.prepare(author), tried = true)
    val asked = store.prepare(author)
    store.turn("demo", false)
    store.install(asked, tried = true, update = true, asked = true)
    assertEquals(store.list.map(_.state), Vector(PluginState.Off))
  }
  store.test("A command of the user is not a program that starts by itself") { (dir, store) =>
    def json(main: String, version: String) = minimal(
      s""""runtime":["python3"],"main":"$main","commands":[{"id":"a","title":"A","run":["python3","new.py"]}]""",
      version = version
    )
    val author = folder(dir, "a", json("old.py", "1.0.0"), "old.py" -> "", "new.py" -> "")
    store.install(store.prepare(author), tried = true)
    Files.writeString(author.resolve("plugin.json"), json("new.py", "1.0.1"))
    val update = store.prepare(author)
    assertEquals(store.installQuietly(update), QuietUpdate.Ask)
    val words = PluginPage.changes(update.replaces.get, update.manifest, None, None).mkString
    assert(words.contains("python3 new.py (by itself"), words)
    val first = PluginPage.startup(update.manifest, store.root.resolve("demo"), name => Some("/bin/" + name)).get
    Vector("/bin/python3", store.root.resolve("demo/new.py").toString).foreach(part =>
      assert(first.contains(part), first)
    )
    val jar = PluginManifest.parse(minimal(""""jar":"lib/a.jar","class":"demo.Main"""")).toOption.get
    val inside = PluginPage.startup(jar, store.root).get
    assert(inside.contains("demo.Main") && inside.contains("a.jar"), inside)
  }
  store.test("The order of the requests counts in every aivrelon") { (dir, _) =>
    val prefs = Preferences.userRoot().node("aivrelon-plugin-test-" + java.util.UUID.randomUUID())
    val (one, two) = (PluginStore(dir.resolve("installed"), prefs), PluginStore(dir.resolve("installed"), prefs))
    val author = folder(dir, "a", minimal(insert))
    one.install(one.prepare(author), tried = true, turn = 10)
    val late = one.prepare(author)
    assertEquals(two.installQuietly(two.prepare(author), turn = 30), QuietUpdate.Installed)
    assertEquals(one.installQuietly(late, turn = 20), QuietUpdate.Superseded)
    assertEquals(one.installQuietly(one.prepare(author), turn = 40), QuietUpdate.Installed)
    val before = System.currentTimeMillis()
    two.decline(two.prepare(author))
    assert(one.declined("demo", author, before) && !one.declined("demo", author, before + 60000))
    assert(!one.declined("demo", dir, before) && !one.declined("demo", author, 0))
    assertEquals(leftovers(one), Vector.empty)
  }
  store.test("Requests come in the order in which they were made, and one that waited for long is over") { (dir, _) =>
    val requests = PluginTry(dir.resolve("home"))
    val program = Files.writeString(Files.createDirectories(dir.resolve("aivrelon/bin")).resolve("aivrelon"), "")
    val me = PluginTry.Target(program, requests.version(program))
    val plugin = folder(dir, "a", minimal(insert))
    val asked = Vector("f", "a", "c", "b", "e").map(route => requests.request("demo", plugin, Some(me), route))
    assertEquals(requests.take(program = Some(me)), asked)
    assert(!requests.withdrawn(asked.head))
    assert(requests.withdrawn(asked.head, java.time.Instant.now().plusSeconds(13 * 60 * 60)))
    // The launcher stays the same when only the program behind it is replaced.
    val app = Files.createDirectories(dir.resolve("aivrelon/lib/app")).resolve("aivrelon.jar")
    Files.writeString(app, "1")
    val now = requests.version(program)
    assertNotEquals(now, me.version)
    Files.writeString(app, "22")
    assertNotEquals(requests.version(program), now)
  }
  store.test("An interrupted installation is on the page also when its folder is gone") { (dir, store) =>
    store.install(store.prepare(folder(dir, "a", minimal(insert))))
    val note = store.root.resolve(".installing-demo")
    Files.writeString(note, "replaced\n-\n-\n-")
    Files.move(store.root.resolve("demo"), store.root.resolve(".old-demo"))
    def words = store.list.map(found => (found.folder, found.state)) match
      case Vector(("demo", PluginState.Broken(problems))) => problems.mkString
      case other                                          => fail(other.toString)
    assert(words.contains(".old-demo"), words)
    PluginRepositories.deleteTree(store.root.resolve(".old-demo"))
    assert(words.contains("no version before") && !words.contains(".old-demo"), words)
    store.remove(store.list.head)
    assertEquals(store.list, Vector.empty)
    assert(!Files.exists(note))
  }
