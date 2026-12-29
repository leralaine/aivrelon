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

  store.test("Plugin Studio hands over a folder once, and old or strange requests are dropped") { (dir, store) =>
    val home = dir.resolve("home")
    val requests = PluginTry(home)
    assertEquals(requests.take(), Vector.empty)
    val plugin = folder(dir, "a", minimal(insert))
    requests.request("demo", plugin)
    requests.request("demo", plugin)
    assertEquals(requests.take(), Vector(plugin))
    assertEquals(requests.take(), Vector.empty)
    requests.request("demo", plugin)
    assertEquals(requests.take(java.time.Instant.now().plusSeconds(3600)), Vector.empty)
    Vector("relative/path", dir.resolve("missing").toString, "", "x" * 5000).foreach { text =>
      Files.writeString(home.resolve("try").resolve("odd"), text)
      assertEquals(requests.take(), Vector.empty)
    }
    val program = Files.writeString(dir.resolve("aivrelon"), "")
    assertEquals(requests.app, None)
    requests.installedAt(program)
    assertEquals(requests.app, Some(program))
  }
  store.test("Only agreed permissions let an update in quietly") { (dir, store) =>
    val first = store.prepare(folder(dir, "a", minimal(insert)))
    assert(!store.agreed(first.manifest))
    store.install(first)
    val same = store.prepare(folder(dir, "b", minimal(insert, version = "1.0.1")))
    assert(store.agreed(same.manifest))
    store.discard(same)
    val more = store.prepare(folder(
      dir,
      "c",
      minimal(""""commands":[{"id":"a","title":"A","run":["git"]}]""", version = "1.0.2")
    ))
    assert(!store.agreed(more.manifest))
    store.discard(more)
  }
  store.test("Declining leaves nothing behind") { (dir, store) =>
    store.discard(store.prepare(folder(dir, "source", simple)))
    assertEquals(leftovers(store), Vector.empty)
    assertEquals(store.list, Vector.empty)
  }

  store.test("A plugin that asks for more needs a new answer") { (dir, store) =>
    folder(store.root, "demo", minimal(insert))
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
    store.approve(store.list.head.manifest.get)
    assertEquals(store.list.head.state, PluginState.On)
    folder(store.root, "demo", minimal(insert + ""","permissions":["files.write"]"""))
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
    folder(store.root, "demo", minimal(insert + ""","main":"main.py""""), "main.py" -> "")
    assertEquals(store.list.head.state, PluginState.NeedsApproval)
  }

  store.test("One broken plugin does not hide the others") { (dir, store) =>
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
