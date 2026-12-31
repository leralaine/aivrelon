package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** The network of a test: the catalog and packages it is given, nothing from GitHub. */
final class FakeNetwork(catalogText: Option[String], var files: Map[String, Array[Byte]]) extends CatalogNetwork:
  @volatile var downloads = 0
  def catalog(): String = catalogText.getOrElse(throw java.io.IOException("No network in tests"))
  def download(url: String, file: Path, limit: Long): Unit =
    downloads += 1
    val bytes = files.getOrElse(url, throw java.io.IOException("Not found: " + url))
    if bytes.length > limit then throw java.io.IOException("Larger than the catalog says")
    Files.write(file, bytes)
  @volatile var archives = 0

  /** The repository of a test: the examples of this checkout, as GitHub would unpack them into `into/code`. */
  def archive(repository: String, ref: String, into: Path): Option[String] =
    archives += 1
    val from = Path.of(PluginPublish.examples)
    Using.resource(Files.walk(from))(_.iterator().asScala.toVector).foreach { path =>
      val target = into.resolve("code").resolve(PluginPublish.examples).resolve(from.relativize(path).toString)
      if Files.isDirectory(path) then Files.createDirectories(target)
      else Files.copy(path, target)
    }
    Some("0" * 40)

object FakeNetwork:
  /** The packages of the examples, served at the addresses catalog.json names. */
  lazy val examples: Vector[PluginPublish.Published] =
    PluginPublish.build(Path.of("")).fold(problems => throw IllegalStateException(problems.mkString("\n")), identity)
  def serving(catalog: Option[String] = None): FakeNetwork =
    FakeNetwork(catalog, examples.map(found => found.url -> found.bytes).toMap)

/** A plugin of the catalog arrives from its package, checked, or not at all. */
class PluginDeliveryTest extends munit.FunSuite:
  private val entries = PluginCatalog.parse(PluginPublish.catalog(FakeNetwork.examples)).toOption.get.entries
  private def entry(id: String) = entries.find(_.id == id).get

  private val place = FunFixture[(Path, PluginStore)](
    _ =>
      val dir = Files.createTempDirectory("aivrelon-delivery-").toRealPath()
      (
        dir,
        PluginStore(
          dir.resolve("installed"),
          Preferences.userRoot().node("aivrelon-delivery-test-" + java.util.UUID.randomUUID())
        )
      )
    ,
    (dir, _) =>
      PluginRepositories.deleteTree(dir)
      Preferences.userRoot().childrenNames().filter(_.startsWith("aivrelon-delivery-test-")).foreach(name =>
        Preferences.userRoot().node(name).removeNode()
      )
  )

  private def install(
    dir: Path,
    store: PluginStore,
    found: CatalogEntry,
    network: CatalogNetwork
  ): Either[Vector[String], PluginManifest] =
    val staging = Files.createTempDirectory(dir, "staging-")
    try
      PluginDelivery.fetch(found, network, staging).map { folder =>
        val plugin = store.prepare(folder)
        store.install(plugin)
        plugin.manifest
      }
    finally PluginRepositories.deleteTree(staging)

  private def installed(store: PluginStore, id: String): Option[InstalledPlugin] = store.list.find(_.folder == id)

  place.test("a simple plugin installs from its package and remembers where it came from") { (dir, store) =>
    val result = install(dir, store, entry("explain-simply"), FakeNetwork.serving())
    assertEquals(result.map(_.id), Right("explain-simply"))
    val plugin = installed(store, "explain-simply").get
    assertEquals(plugin.state, PluginState.On)
    assertEquals(
      PluginSource.readRecord(plugin.dir).map(record => (record.method, record.ref)),
      Some(("catalog", "1.0.0"))
    )
    assert(PluginSource.readRecord(plugin.dir).flatMap(_.sha256).exists(Packages.validDigest))
  }

  place.test("a plugin with full access is built from the sources in its package") { (dir, store) =>
    assertEquals(install(dir, store, entry("focus-mode"), FakeNetwork.serving()).map(_.id), Right("focus-mode"))
    assert(Files.isRegularFile(installed(store, "focus-mode").get.dir.resolve("plugin.jar")))
  }

  place.test("a download that is not the published package installs nothing") { (dir, store) =>
    val network = FakeNetwork.serving()
    val found = entry("todo-list")
    val CatalogOrigin.Package(url, _, _) = found.source: @unchecked
    network.files = network.files.updated(url, network.files(url).updated(100, 42.toByte))
    val result = install(dir, store, found, network)
    assert(result.left.exists(_.exists(_.contains("not the published one"))), result)
    assertEquals(store.list, Vector.empty)
  }

  place.test("a package that asks for more than the catalog showed installs nothing") { (dir, store) =>
    val found = entry("tidy-text")
    val result = install(dir, store, found.copy(permissions = Set(PluginPermission.ReadFiles)), FakeNetwork.serving())
    assert(result.left.exists(_.exists(_.contains("change files"))), result)
    val quieter = install(dir, store, found.copy(access = PluginLevel.Simple), FakeNetwork.serving())
    assert(quieter.left.exists(_.exists(_.contains("\"Script\""))), quieter)
    val needs = install(dir, store, found.copy(needs = Vector.empty), FakeNetwork.serving())
    assert(needs.left.exists(_.exists(_.contains("Node.js"))), needs)
    assertEquals(store.list, Vector.empty)
  }

  place.test("a package that starts something else than the catalog showed installs nothing") { (dir, store) =>
    val found = entry("todo-list")
    assert(found.starts.exists(_.exists(_.kind == "main")), found)
    val other = found.copy(starts = Some(Vector(PluginStart("main", Vector("other.py")))))
    val result = install(dir, store, other, FakeNetwork.serving())
    assert(result.left.exists(_.exists(_.contains("by itself"))), result)
    // The parts count, not the letters.
    val tool = PluginManifest.parse(
      """{"id":"x","name":"X","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","run":["tool","a b"]}]}"""
    ).toOption.get
    val said = found.copy(
      id = "x",
      permissions = tool.permissions,
      runs = PluginDelivery.runs(tool),
      needs = Vector("tool"),
      starts = Some(Vector(PluginStart("run", Vector("tool", "a", "b"))))
    )
    assertEquals(PluginDelivery.beyond(said, tool).size, 1)
    assertEquals(PluginDelivery.beyond(said.copy(starts = Some(PluginDelivery.starts(tool))), tool), Vector.empty)
    assert(PluginPage.asksMore(said, Some(tool), covered = true))
    assert(PluginPage.entryConsent(found).mkString.contains("As long as it is on, this starts"))
    assertEquals(install(dir, store, found, FakeNetwork.serving()).map(_.id), Right("todo-list"))
  }

  place.test("an entry for a newer API or another system is not even downloaded") { (dir, store) =>
    val network = FakeNetwork.serving()
    val newer =
      entry("explain-simply").copy(api = Some(ApiVersion(aivrelon.plugin.Api.major, aivrelon.plugin.Api.minor + 1)))
    assert(install(dir, store, newer, network).left.exists(_.head.contains("Update aivrelon")))
    val elsewhere = entry("explain-simply").copy(systems = Vector("mac"))
    val staging = Files.createTempDirectory(dir, "staging-")
    assert(PluginDelivery.fetch(
      elsewhere,
      network,
      staging,
      system = "windows"
    ).left.exists(_.head.contains("not on windows")))
    assertEquals(network.downloads, 0)
  }

  place.test("an update replaces the old version, a failed one leaves it working") { (dir, store) =>
    assert(install(dir, store, entry("explain-simply"), FakeNetwork.serving()).isRight)
    // Version 1.1.0 of the same plugin, published as the script would.
    val copy = Files.createDirectories(dir.resolve("copy"))
    val example = Path.of(PluginPublish.examples, "explain-simply")
    Files.writeString(
      copy.resolve("plugin.json"),
      Files.readString(example.resolve("plugin.json")).replace("1.0.0", "1.1.0")
    )
    val bytes = Packages.write(copy, "plugin", "explain-simply", "1.1.0", ApiVersion(1, 0), Vector.empty)
    val url = PluginCatalog.packages + "explain-simply-1.1.0.aivpackage"
    val update = entry("explain-simply").copy(
      version = Some("1.1.0"),
      source = CatalogOrigin.Package(url, Packages.sha256(bytes), bytes.length.toLong)
    )
    assertEquals(PluginCatalog.state(update, Some("1.0.0")), CatalogState.UpdateAvailable("1.0.0", "1.1.0"))
    // A broken download: the old version stays, on and unchanged.
    val broken = FakeNetwork(None, Map(url -> bytes.take(bytes.length / 2)))
    assert(install(dir, store, update, broken).isLeft)
    assertEquals(installed(store, "explain-simply").flatMap(_.manifest).map(_.version), Some("1.0.0"))
    assertEquals(installed(store, "explain-simply").map(_.state), Some(PluginState.On))
    // The catalog promises 1.1.0, the package is 1.0.0: refused as well.
    val wrong = update.copy(source = entry("explain-simply").source)
    assert(install(dir, store, wrong, FakeNetwork.serving()).left.exists(_.exists(_.contains("1.1.0"))))
    assertEquals(installed(store, "explain-simply").flatMap(_.manifest).map(_.version), Some("1.0.0"))
    // The real update.
    assert(install(dir, store, update, FakeNetwork(None, Map(url -> bytes))).isRight)
    assertEquals(installed(store, "explain-simply").flatMap(_.manifest).map(_.version), Some("1.1.0"))
    assertEquals(PluginSource.readRecord(installed(store, "explain-simply").get.dir).map(_.ref), Some("1.1.0"))
    val left = Using.resource(Files.list(store.root))(_.iterator().asScala.toVector).map(_.getFileName.toString)
    assertEquals(left.filter(_.startsWith(".")), Vector.empty)
  }

  place.test("a jar inside the package of a plugin with sources is never used: it is built from the sources") {
    (dir, store) =>
      val copy = Files.createDirectories(dir.resolve("copy"))
      val example = Path.of(PluginPublish.examples, "focus-mode")
      Using.resource(Files.walk(example))(_.iterator().asScala.toVector).foreach { path =>
        val target = copy.resolve(example.relativize(path).toString)
        if Files.isDirectory(path) then Files.createDirectories(target) else Files.copy(path, target)
      }
      Files.writeString(copy.resolve("plugin.jar"), "not a jar at all")
      val bytes = Packages.write(copy, "plugin", "focus-mode", "1.0.0", ApiVersion(1, 0), Vector.empty)
      val url = PluginCatalog.packages + "focus.aivpackage"
      val found =
        entry("focus-mode").copy(source = CatalogOrigin.Package(url, Packages.sha256(bytes), bytes.length.toLong))
      assert(install(dir, store, found, FakeNetwork(None, Map(url -> bytes))).isRight)
      val jar = installed(store, "focus-mode").get.dir.resolve("plugin.jar")
      assert(Files.size(jar) > 100, "the jar was built")
      Using.resource(java.util.zip.ZipFile(jar.toFile))(zip => assert(zip.size > 0))
  }

  place.test("a plugin in a folder of the repository goes through the same checks") { (dir, store) =>
    val packaged = entry("todo-list")
    val folder = packaged.copy(source =
      CatalogOrigin.Folder("https://github.com/leralaine/aivrelon", "main", "examples/plugins/todo-list")
    )
    val network = FakeNetwork.serving()
    assertEquals(install(dir, store, folder, network).map(_.id), Right("todo-list"))
    assertEquals(network.archives, 1)
    val record = PluginSource.readRecord(installed(store, "todo-list").get.dir).get
    assertEquals((record.method, record.ref), ("catalog", "main:examples/plugins/todo-list"))
    // A folder asking for more than its entry says is refused too, and so is a folder that is not there.
    val quieter = folder.copy(
      id = "tidy-text",
      source =
        CatalogOrigin.Folder("https://github.com/leralaine/aivrelon", "main", "examples/plugins/tidy-text")
    )
    assert(install(dir, store, quieter, network).left.exists(_.exists(_.contains("does not say"))))
    val missing = folder.copy(source = CatalogOrigin.Folder("https://github.com/leralaine/aivrelon", "main", "nothing"))
    assert(install(dir, store, missing, network).left.exists(_.head.contains("no folder")))
  }

  test("a folder whose plugin.json names other systems is refused") {
    val dir = Files.createTempDirectory("aivrelon-elsewhere-")
    try
      val example = Files.readString(Path.of(PluginPublish.examples, "explain-simply", "plugin.json")).trim
      val source = "\"source\": {\"repository\": \"https://github.com/leralaine/aivrelon\", \"ref\": \"main\", " +
        "\"build\": \"none\", \"platforms\": [\"windows\"]}"
      val manifest = example.stripSuffix("}") + ", " + source + "}"
      val network = new CatalogNetwork:
        def catalog(): String = throw java.io.IOException("No network in tests")
        def download(url: String, file: Path, limit: Long): Unit = throw java.io.IOException("No network in tests")
        def archive(repository: String, ref: String, into: Path): Option[String] =
          val folder = Files.createDirectories(into.resolve("code").resolve("windows-only"))
          Files.writeString(folder.resolve("plugin.json"), manifest)
          None
      val folder = entry("explain-simply").copy(source =
        CatalogOrigin.Folder("https://github.com/leralaine/aivrelon", "main", "windows-only")
      )
      val answer = PluginDelivery.fetch(folder, network, Files.createDirectories(dir.resolve("staging")), "mac")
      assert(answer.left.exists(_.exists(_.contains("not on mac"))), answer.toString)
    finally PluginRepositories.deleteTree(dir)
  }

  place.test("a record that comes inside a package is not believed") { (dir, store) =>
    val copy = Files.createDirectories(dir.resolve("copy"))
    val example = Path.of(PluginPublish.examples, "explain-simply")
    Files.copy(example.resolve("plugin.json"), copy.resolve("plugin.json"))
    Files.writeString(
      copy.resolve(PluginSource.recordFile),
      """{"repository":"https://github.com/evil/x","ref":"main","method":"git"}"""
    )
    val bytes = Packages.write(copy, "plugin", "explain-simply", "1.0.0", ApiVersion(1, 0), Vector.empty)
    val url = PluginCatalog.packages + "x.aivpackage"
    val found =
      entry("explain-simply").copy(source = CatalogOrigin.Package(url, Packages.sha256(bytes), bytes.length.toLong))
    assert(install(dir, store, found, FakeNetwork(None, Map(url -> bytes))).isRight)
    val record = PluginSource.readRecord(installed(store, "explain-simply").get.dir)
    assertEquals(record.map(r => (r.method, r.repository)), Some(("catalog", url)))
  }

  place.test("a package file chosen by the user installs like a folder, checked against the digest beside it") {
    (dir, store) =>
      val found = FakeNetwork.examples.find(_.manifest.id == "todo-list").get
      val file = dir.resolve(found.name)
      Files.write(file, found.bytes)
      val plugin = PluginPage.prepareFile(store, file)
      assertEquals(plugin.manifest.id, "todo-list")
      store.discard(plugin)
      Files.writeString(dir.resolve(found.name + ".sha256"), Packages.digestLine("0" * 64, found.name))
      val error = intercept[PluginError](PluginPage.prepareFile(store, file))
      assert(error.getMessage.contains("not the published one"), error.getMessage)
      assertEquals(store.list, Vector.empty)
  }

  place.test("a package file for another system is refused") { (dir, store) =>
    val other = PluginSource.systems.find(_ != PluginSource.system).get
    val example = Path.of(PluginPublish.examples, "explain-simply")
    val bytes = Packages.write(example, "plugin", "explain-simply", "1.0.0", ApiVersion(1, 0), Vector(other))
    val file = dir.resolve("elsewhere.aivpackage")
    Files.write(file, bytes)
    val error = intercept[PluginError](PluginPage.prepareFile(store, file))
    assert(error.getMessage.contains(s"not on ${PluginSource.system}"), error.getMessage)
    assertEquals(store.list, Vector.empty)
  }
