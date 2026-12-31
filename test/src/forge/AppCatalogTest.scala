package forge

import java.nio.file.{Files, Path, StandardCopyOption}
import javafx.scene.control.Labeled
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Settings → Plugins → Catalog in the whole program, without the network: the saved list, an install from a package
  * and the mark of what is installed.
  */
class AppCatalogTest extends AppSuite:
  override protected def keeps(opened: Stage): Boolean = Option(opened.getTitle).exists(_.endsWith("Catalog"))

  private def catalog: Option[Stage] =
    Window.getWindows.asScala.collectFirst { case found: Stage if found.isShowing && keeps(found) => found }

  private def texts: Vector[String] =
    catalog.toVector.flatMap(found => nodes(found.getScene.getRoot)).collect { case shown: Labeled => shown.getText }

  private lazy val work = Files.createTempDirectory("aivrelon-catalog-")

  /** Explain simply in another version, packed as the script would. */
  private def version(number: String): PluginPublish.Published =
    val example = Path.of(PluginPublish.examples, "explain-simply")
    val dir = Files.createDirectories(work.resolve(number))
    Files.writeString(
      dir.resolve("plugin.json"),
      Files.readString(example.resolve("plugin.json")).replace("1.0.0", number)
    )
    val manifest = PluginManifest.read(dir).fold(problems => fail(problems.mkString), identity)
    val bytes = Packages.write(dir, "plugin", manifest.id, number, ApiVersion(1, 0), Vector.empty)
    PluginPublish.Published(manifest, ApiVersion(1, 0), s"explain-simply-$number.aivpackage", bytes)

  /** Saves a catalog with only this version and serves `bytes` as its package. */
  private def publish(found: PluginPublish.Published, bytes: Array[Byte]): FakeNetwork =
    Files.writeString(ide.pluginStore.root.resolve("catalog.json"), PluginPublish.catalog(Vector(found)))
    val network = FakeNetwork(None, Map(found.url -> bytes))
    on(ide.plugins.network = network)
    network

  private def plugin = ide.pluginStore.list.find(_.folder == "explain-simply")
  private def installedVersion = plugin.flatMap(_.manifest).map(_.version)

  /** Opens the catalog, presses the Update of Explain simply and agrees. */
  private def updateFromCatalog(offered: String): Unit =
    on(ide.plugins.showCatalog())
    waitFor("the update is offered")(texts.exists(_.endsWith(s", $offered is available")))
    replies.add(Reply())
    press(on(catalog.get.getScene.getRoot), "Update Explain simply")

  private def closeCatalog(): Unit =
    press(on(catalog.get.getScene.getRoot), "Close")
    waitFor("the catalog is closed")(catalog.isEmpty)

  test("the catalog shows the examples from the saved copy and installs one from its package") {
    val store = ide.pluginStore
    Files.createDirectories(store.root)
    Files.copy(Path.of("catalog.json"), store.root.resolve("catalog.json"), StandardCopyOption.REPLACE_EXISTING)
    // The network of this test has no catalog, only the packages of the examples.
    val network = FakeNetwork.serving()
    on {
      ide.plugins.network = network
      ide.plugins.showCatalog()
    }
    waitFor("the catalog is shown")(catalog.nonEmpty && texts.contains("Todo list"))
    val shown = on(texts)
    FakeNetwork.examples.map(_.manifest.name).foreach(name => assert(shown.contains(name), s"$name in $shown"))
    assert(shown.exists(_.contains("Showing the saved list")), shown)
    assert(shown.contains("version 1.0.0 · Script · needs Python 3 · 3 KB"), shown)
    assertEquals(network.downloads, 0)

    replies.add(Reply())
    press(on(catalog.get.getScene.getRoot), "Install Explain simply")
    waitFor("Explain simply is installed")(store.list.exists(_.manifest.exists(_.id == "explain-simply")))
    waitFor("the catalog marks it installed")(texts.contains("Installed, version 1.0.0"))
    assert(asked.exists(_.endsWith("Plugin")), asked)
    assertEquals(network.downloads, 1)
    assertEquals(store.list.find(_.folder == "explain-simply").map(_.state), Some(PluginState.On))
    press(on(catalog.get.getScene.getRoot), "Close")
    waitFor("the catalog is closed")(catalog.isEmpty)
  }

  test("a later version in the catalog updates the plugin, a bad package changes nothing") {
    val store = ide.pluginStore
    assert(store.list.exists(_.folder == "explain-simply"), "the first test installed it")
    val second = version("1.1.0")
    publish(second, second.bytes)
    on(ide.plugins.showCatalog())
    waitFor("the update is offered")(texts.contains("Version 1.0.0 is installed, 1.1.0 is available"))
    replies.add(Reply())
    press(on(catalog.get.getScene.getRoot), "Update all (1)")
    waitFor("Explain simply 1.1.0 is installed")(installedVersion.contains("1.1.0"))
    waitFor("the catalog marks it installed")(texts.contains("Installed, version 1.1.0"))
    assertEquals(PluginSource.readRecord(store.root.resolve("explain-simply")).map(_.ref), Some("1.1.0"))
    press(on(catalog.get.getScene.getRoot), "Close")
    waitFor("the catalog is closed")(catalog.isEmpty)

    // The card already says which version the saved catalog offers, without the network.
    val third = version("1.2.0")
    val damaged = third.bytes.clone()
    damaged(damaged.length / 2) = (damaged(damaged.length / 2) ^ 1).toByte
    publish(third, damaged)
    on(ide.plugins.reload())
    val page = on(ide.plugins.build(() => stage))
    waitFor("the card offers 1.2.0")(nodes(page).exists {
      case button: javafx.scene.control.Button => button.getText == "Update to 1.2.0"
      case _                                   => false
    })
    val before = asked.size
    replies.add(Reply())
    press(page, "Update to 1.2.0")
    waitFor("the failed update is told")(asked.drop(before).exists(_.endsWith("Problem")))
    assertEquals(installedVersion, Some("1.1.0"))
    assertEquals(store.list.find(_.folder == "explain-simply").map(_.state), Some(PluginState.On))
  }

  test("an update keeps a switched-off plugin off") {
    val store = ide.pluginStore
    on(store.turn("explain-simply", false))
    assertEquals(plugin.map(_.state), Some(PluginState.Off))
    val next = version("1.3.0")
    publish(next, next.bytes)
    updateFromCatalog("1.3.0")
    waitFor("Explain simply 1.3.0 is installed")(installedVersion.contains("1.3.0"))
    assertEquals(plugin.map(_.state), Some(PluginState.Off))
    closeCatalog()
    on(store.turn("explain-simply", true))
  }

  test("Plugin Studio asks before it turns a switched-off plugin on, and hears the answer") {
    val store = ide.pluginStore
    val source = Files.createDirectories(work.resolve("author"))
    val text = Files.readString(Path.of(PluginPublish.examples, "explain-simply").resolve("plugin.json"))
    Files.writeString(source.resolve("plugin.json"), text.replace("1.0.0", "1.3.0"))
    val heard = java.util.concurrent.LinkedBlockingQueue[TryOutcome]()
    def tried(): TryOutcome =
      on(ide.plugins.tryOut(source, heard.put(_)))
      heard.poll(30, java.util.concurrent.TimeUnit.SECONDS)
    on(store.turn("explain-simply", false))
    // Nobody answers the question, so it is closed.
    assertEquals(tried(), TryOutcome.Declined)
    assertEquals(plugin.map(_.state), Some(PluginState.Off))
    replies.add(Reply())
    assertEquals(tried(), TryOutcome.Installed)
    assertEquals(plugin.map(_.state), Some(PluginState.On))
    val before = asked.size
    assertEquals(tried(), TryOutcome.Installed)
    assertEquals(asked.size, before, "the same folder again is not a question")
    // Saved three times while the first version is being copied: the second one is not needed any more.
    on((1 to 3).foreach(_ => ide.plugins.tryOut(source, heard.put(_))))
    val quick = Vector.fill(3)(heard.poll(30, java.util.concurrent.TimeUnit.SECONDS))
    assertEquals(quick, Vector(TryOutcome.Superseded, TryOutcome.Installed, TryOutcome.Installed))
    // Plugin Studio took it back, or meant a plugin with another id: nothing is installed.
    on(ide.plugins.tryOut(source, heard.put(_), stopped = () => true))
    assertEquals(heard.poll(30, java.util.concurrent.TimeUnit.SECONDS), TryOutcome.Superseded)
    on(ide.plugins.tryOut(source, heard.put(_), id = Some("other")))
    assert(heard.poll(30, java.util.concurrent.TimeUnit.SECONDS).isInstanceOf[TryOutcome.Failed])
    assertEquals(heard.poll(1, java.util.concurrent.TimeUnit.SECONDS), null)
    // While one question is open, every other plugin waits for its own.
    val several = Vector("first", "second", "third").map { name =>
      val dir = Files.createDirectories(work.resolve(name))
      Files.writeString(dir.resolve("plugin.json"), text.replace("explain-simply", name))
      name -> dir
    }
    val answers = java.util.concurrent.LinkedBlockingQueue[String]()
    on(several.foreach((name, dir) => ide.plugins.tryOut(dir, outcome => answers.put(s"$name $outcome"))))
    val got = several.map(_ => answers.poll(30, java.util.concurrent.TimeUnit.SECONDS)).toSet
    assertEquals(got, several.map((name, _) => name + " Declined").toSet)
    Files.writeString(source.resolve("plugin.json"), "{")
    assert(tried().isInstanceOf[TryOutcome.Failed])
  }

  test("an update that fails after the old version was stopped leaves the old version as it was") {
    val store = ide.pluginStore
    val before = plugin.map(found => (found.manifest.map(_.version), found.state))
    assertEquals(before, Some((Some("1.3.0"), PluginState.On)))
    val next = version("1.4.0")
    publish(next, next.bytes)
    // The checked copy disappears between the stop of the old version and its replacement.
    on(ide.plugins.installing = prepared => {
      PluginRepositories.deleteTree(prepared.dir)
      store.install(prepared)
    })
    try
      val asking = asked.size
      updateFromCatalog("1.4.0")
      waitFor("the failure is told")(asked.drop(asking).exists(_.endsWith("Problem")))
      assertEquals(plugin.map(found => (found.manifest.map(_.version), found.state)), before)
      val left = Using.resource(Files.list(store.root))(_.iterator().asScala.toVector).map(_.getFileName.toString)
      assertEquals(left.filter(name => name.startsWith(".new-") || name.startsWith(".old-")), Vector.empty)
      closeCatalog()
    finally on(ide.plugins.installing = prepared => store.install(prepared, update = true))
  }
