package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** catalog.json is written by scripts/catalog.sh from the examples, never by hand. */
class PluginPublishTest extends munit.FunSuite:
  private lazy val published =
    PluginPublish.build(Path.of("")).fold(problems => fail(problems.mkString("\n")), identity)

  test("catalog.json is what scripts/catalog.sh writes from the examples") {
    val written = Files.readString(Path.of("catalog.json")).replace("\r\n", "\n")
    assert(
      written == PluginPublish.catalog(published),
      "catalog.json is out of date with examples/plugins: run scripts/catalog.sh and commit catalog.json"
    )
  }

  test("the catalog offers every example, each with a package it can read") {
    val examples = Using.resource(Files.list(Path.of(PluginPublish.examples)))(_.iterator().asScala.toVector)
      .filter(Files.isDirectory(_)).map(_.getFileName.toString).sorted
    assertEquals(examples.size, 7)
    val list = PluginCatalog.parse(Files.readString(Path.of("catalog.json"))).toOption.get
    assertEquals(list.skipped, Vector.empty)
    assertEquals(list.entries.map(_.id), examples)
    list.entries.foreach { entry =>
      assert(entry.described, entry)
      assertEquals(PluginCatalog.unfit(entry), None)
      val CatalogOrigin.Package(url, _, _) = entry.source: @unchecked
      assert(url.startsWith(PluginCatalog.packages), url)
    }
  }

  test("a package holds exactly the files of its example") {
    published.foreach { found =>
      val archive = Files.createTempFile("aivrelon-publish-", Packages.extension)
      val target = Files.createTempDirectory("aivrelon-publish-").resolve("out")
      try
        Files.write(archive, found.bytes)
        val read = Packages.read(archive, Some(found.sha256), target).fold(fail(_), identity)
        assertEquals(read.id, found.manifest.id)
        assertEquals(read.version, found.manifest.version)
        val example = Path.of(PluginPublish.examples, found.manifest.id)
        val tracked = PluginPublish.tracked(Path.of(""))(example).map(_._1).sorted
        assertEquals(Packages.contents(target), tracked)
        tracked.foreach(name =>
          assert(Files.readAllBytes(target.resolve(name)).sameElements(Files.readAllBytes(example.resolve(name))), name)
        )
      finally
        Files.deleteIfExists(archive)
        PluginRepositories.deleteTree(target.getParent)
    }
  }

  test("the API a plugin needs follows from what it uses") {
    def manifest(json: String) = PluginManifest.parse(json).toOption.get
    val dir = Files.createTempDirectory("aivrelon-publish-")
    val head = """"id":"d","name":"D","version":"1.0.0","api":1"""
    assertEquals(
      PluginPublish.neededApi(manifest(s"""{$head,"commands":[{"id":"a","title":"A","insert":"x"}]}"""), dir),
      ApiVersion(1, 0)
    )
    assertEquals(
      PluginPublish.neededApi(
        manifest(s"""{$head,"snippets":[{"name":"s","languages":["Python"],"text":"$$A$$ x"}]}"""),
        dir
      ),
      ApiVersion(1, 1)
    )
    assertEquals(
      PluginPublish.neededApi(
        manifest(s"""{$head,"snippets":[{"name":"s","languages":["JavaScript"],"text":"x"}]}"""),
        dir
      ),
      ApiVersion(1, 2)
    )
    assertEquals(
      PluginPublish.neededApi(
        manifest(s"""{$head,"jar":"p.jar","class":"a.B","thread":"background"}"""),
        dir
      ),
      ApiVersion(1, 6)
    )
    val byId = published.map(found => found.manifest.id -> found.api).toMap
    assertEquals(byId("markdown-view"), ApiVersion(1, 6))
    assert(byId.values.forall(_.fits()), byId)
  }

  test("a broken example stops publishing") {
    val root = Files.createTempDirectory("aivrelon-publish-")
    val dir = Files.createDirectories(root.resolve(PluginPublish.examples).resolve("other-name"))
    Files.writeString(
      dir.resolve("plugin.json"),
      """{"id":"demo","name":"D","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","insert":"x"}]}"""
    )
    assert(PluginPublish.build(root).left.exists(_.head.contains("the name of the plugin")))
    Files.writeString(dir.resolve("plugin.json"), """{"id":"other-name","name":"D"}""")
    assert(PluginPublish.build(root).left.exists(_.head.contains("plugin.json has mistakes")))
  }

  test("every entry also names a repository and a ref that aivrelon before packages accepts") {
    val json = com.google.gson.JsonParser.parseString(Files.readString(Path.of("catalog.json"))).getAsJsonArray
    assertEquals(json.size, 7)
    json.asScala.map(_.getAsJsonObject).foreach { entry =>
      assertEquals(entry.get("repository").getAsString, PluginPublish.oldRepository)
      assertEquals(entry.get("ref").getAsString, PluginPublish.oldRef)
      assert(entry.has("package"))
    }
    // The check of a ref in older versions, unchanged: the ref passes it, so the list reads there.
    assert(PluginSource.validRef(PluginPublish.oldRef))
    assert(PluginSource.repositoryProblem(PluginPublish.oldRepository).isEmpty)
    // Git refuses to make a ref that ends in ".lock", so the download of such an archive always fails.
    assert(PluginPublish.oldRef.endsWith(".lock"))
  }

  test("changed files under an unchanged version stop publishing") {
    val before = Files.readString(Path.of("catalog.json")).replace("\r\n", "\n")
    val first = published.head
    val changed = before.replaceFirst(first.sha256, "0" * 64)
    assertEquals(PluginPublish.unchangedVersions(before, before), Vector.empty)
    val named = PluginPublish.unchangedVersions(before, changed)
    assertEquals(named.size, 1)
    assert(named.head.contains(first.manifest.id) && named.head.contains("raise"), named)
    val raised = changed.replaceFirst(
      s"\"version\": \"${first.manifest.version}\"",
      "\"version\": \"99.0.0\""
    )
    assertEquals(PluginPublish.unchangedVersions(before, raised), Vector.empty)
  }

  test("only files that Git tracks are packed, never a built jar, and Git's executable bit goes along") {
    val root = Files.createTempDirectory("aivrelon-publish-git-").toRealPath()
    val dir = Files.createDirectories(root.resolve(PluginPublish.examples).resolve("demo"))
    Files.writeString(
      dir.resolve("plugin.json"),
      """{"id":"demo","name":"D","version":"1.0.0","api":1,"main":"run.sh","runtime":["sh"]}"""
    )
    Files.writeString(dir.resolve("run.sh"), "echo hi\n")
    Files.writeString(dir.resolve("secret.txt"), "not for the world")
    def git(args: String*) = PluginRepositories.git(Seq("git", "-C", root.toString) ++ args)
    git("init", "--quiet")
    git("add", "--", s"${PluginPublish.examples}/demo/plugin.json", s"${PluginPublish.examples}/demo/run.sh")
    git("update-index", "--chmod=+x", "--", s"${PluginPublish.examples}/demo/run.sh")
    val built = PluginPublish.build(root).fold(problems => fail(problems.mkString), identity)
    val archive = root.resolve("p.aivpackage")
    Files.write(archive, built.head.bytes)
    val read = Packages.read(archive, None, root.resolve("out")).fold(fail(_), identity)
    assertEquals(Packages.contents(root.resolve("out")), Vector("plugin.json", "run.sh"))
    assertEquals(read.executable, Vector("run.sh"))
    // A plugin with sources: its jar is built on install, so one lying in the folder is left out.
    val full = Files.createDirectories(root.resolve("full").resolve(PluginPublish.examples).resolve("full"))
    Files.writeString(
      full.resolve("plugin.json"),
      """{"id":"full","name":"F","version":"1.0.0","api":1,"jar":"plugin.jar","class":"a.B"}"""
    )
    Files.createDirectories(full.resolve("src/a"))
    Files.writeString(full.resolve("src/a/B.java"), "package a; public class B {}")
    Files.writeString(full.resolve("plugin.jar"), "old build")
    val packed = PluginPublish.build(root.resolve("full"), Some(PluginPublish.onDisk))
      .fold(problems => fail(problems.mkString), identity)
    Files.write(archive, packed.head.bytes)
    Packages.read(archive, None, root.resolve("out2")).fold(fail(_), identity)
    assertEquals(Packages.contents(root.resolve("out2")), Vector("plugin.json", "src/a/B.java"))
    PluginRepositories.deleteTree(root)
  }
