package forge

import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}

class PluginSourceTest extends munit.FunSuite:
  private def minimal(source: String, more: String = "") =
    s"""{"id":"demo","name":"Demo","version":"1.0.0","api":1,"source":$source,"commands":[{"id":"a","title":"A","insert":"x"}]$more}"""
  private val good =
    """{"repository":"https://github.com/leralaine/aivrelon-plugin-tidy","ref":"v1.2.0","build":"none"}"""
  private def problems(json: String): Vector[String] =
    PluginManifest.parse(json).left.getOrElse(Vector.empty).map(_.toString)
  private def fails(json: String, parts: String*): Unit =
    val found = problems(json)
    assert(found.nonEmpty, "the manifest was accepted")
    parts.foreach(part => assert(found.exists(_.contains(part)), s"no \"$part\" in $found"))

  private def tempDir(): Path = Files.createTempDirectory("aivrelon-source-test-").toRealPath()

  // SR-01: the source block is read, and mistakes name their field.
  test("a manifest with a source block keeps it") {
    val manifest = PluginManifest.parse(minimal(good)).toOption.get
    assertEquals(manifest.source.map(_.repository), Some("https://github.com/leralaine/aivrelon-plugin-tidy"))
    assertEquals(manifest.source.map(_.ref), Some("v1.2.0"))
    assertEquals(manifest.source.map(_.build), Some("none"))
    assertEquals(manifest.source.map(_.platforms), Some(Vector.empty))
  }

  test("a manifest without a source block has none") {
    val json =
      """{"id":"demo","name":"Demo","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","insert":"x"}]}"""
    assertEquals(PluginManifest.parse(json).toOption.get.source, None)
  }

  test("a repository that is not on GitHub is refused") {
    fails(minimal("""{"repository":"https://gitlab.com/a/b","ref":"v1","build":"none"}"""), "source.repository")
  }

  test("a missing ref is refused") {
    fails(minimal("""{"repository":"https://github.com/a/b","build":"none"}"""), "ref")
  }

  test("an unknown build is refused") {
    fails(minimal("""{"repository":"https://github.com/a/b","ref":"v1","build":"maven"}"""), "source.build")
  }

  test("a platform that does not exist is refused") {
    fails(
      minimal("""{"repository":"https://github.com/a/b","ref":"v1","build":"none","platforms":["haiku"]}"""),
      "source.platforms[0]"
    )
  }

  test("an unknown field inside source is refused") {
    fails(minimal("""{"repository":"https://github.com/a/b","ref":"v1","build":"none","token":"x"}"""), "source.token")
  }

  test("javac needs a jar name") {
    fails(minimal("""{"repository":"https://github.com/a/b","ref":"v1","build":"javac"}"""), "jar")
  }

  // SR-02: the address of the archive is built from the repository and the ref.
  test("the archive address follows GitHub") {
    assertEquals(
      PluginSource.archiveUrl("https://github.com/leralaine/aivrelon-plugin-tidy", "v1.2.0"),
      Right("https://github.com/leralaine/aivrelon-plugin-tidy/archive/v1.2.0.zip")
    )
    assertEquals(
      PluginSource.archiveUrl("https://github.com/leralaine/aivrelon-plugin-tidy.git/", "feature/x"),
      Right("https://github.com/leralaine/aivrelon-plugin-tidy/archive/feature/x.zip")
    )
  }

  test("a ref with dots that climb out of the path is refused") {
    assert(PluginSource.archiveUrl("https://github.com/a/b", "../x").isLeft)
    assert(PluginSource.archiveUrl("https://github.com/a/b", "v1 2").isLeft)
  }

  // SR-09: platforms.
  test("an empty platform list means every system") {
    assert(PluginSource("https://github.com/a/b", "v1", "none", Vector.empty).supports("linux"))
  }

  test("a plugin for some systems is refused on the others") {
    val mac = PluginSource("https://github.com/a/b", "v1", "none", Vector("mac"))
    assert(mac.supports("mac"))
    assert(!mac.supports("windows"))
  }

  // SR-06: what was installed is written beside the plugin and read back.
  test("the record of an installation survives a round trip") {
    val dir = tempDir()
    val record =
      SourceRecord("https://github.com/a/b", "v1.2.0", "git", Some("0123456789abcdef0123456789abcdef01234567"))
    PluginSource.writeRecord(dir, record)
    assertEquals(PluginSource.readRecord(dir), Some(record))
    assertEquals(PluginSource.readRecord(tempDir()), None)
  }

  test("an archive install has no commit when GitHub did not answer") {
    val dir = tempDir()
    PluginSource.writeRecord(dir, SourceRecord("https://github.com/a/b", "v1", "archive", None))
    assertEquals(PluginSource.readRecord(dir).map(_.commit), Some(None))
  }

  // SR-07: the catalog file.
  test("the catalog lists entries with their repository") {
    val text =
      """[{"id":"tidy-text","name":"Tidy text","repository":"https://github.com/a/aivrelon-plugin-tidy","ref":"v1.2.0","description":"Cleans up."}]"""
    assertEquals(PluginCatalog.parse(text).map(_.entries.map(_.id)), Right(Vector("tidy-text")))
  }

  test("an empty catalog is valid") {
    assertEquals(PluginCatalog.parse("[]"), Right(CatalogList(Vector.empty)))
  }

  test("a catalog entry without a repository or a package is left out and named") {
    val read = PluginCatalog.parse("""[{"id":"x","name":"X","ref":"v1"}]""").toOption.get
    assertEquals(read.entries, Vector.empty)
    assertEquals(read.skipped, Vector("Plugin 1 in catalog.json needs a package, or a repository and a ref."))
  }

  test("a catalog that is not a list is refused") {
    assert(PluginCatalog.parse("""{"id":"x"}""").isLeft)
    assert(PluginCatalog.parse("not json").isLeft)
  }

  // SR-06: the repository of plugin.json must be the one the user asked for.
  test("the repository must be the one the plugin names") {
    val manifest = PluginManifest.parse(minimal(good)).toOption.get
    assert(PluginRepositories.checkRepository(manifest, "https://github.com/leralaine/aivrelon-plugin-tidy/").isRight)
    assert(PluginRepositories.checkRepository(
      manifest,
      "https://github.com/leralaine/aivrelon-plugin-tidy.git"
    ).isRight)
    assert(PluginRepositories.checkRepository(manifest, "https://github.com/someone/else").isLeft)
  }

  // SR-04, SR-05, SR-10: build steps.
  private def folder(json: String, files: Map[String, String]): Path =
    val dir = tempDir()
    Files.writeString(dir.resolve("plugin.json"), json)
    files.foreach((name, text) =>
      val file = dir.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    )
    dir

  private val javaPlugin =
    """{"id":"hello","name":"Hello","version":"1.0.0","api":1,"jar":"hello.jar","class":"hello.Hello","source":{"repository":"https://github.com/a/aivrelon-plugin-hello","ref":"v1","build":"javac"}}"""
  private val helloSource = "package hello;\npublic class Hello {\n}\n"

  test("javac builds the sources into the jar") {
    val dir = folder(javaPlugin, Map("src/hello/Hello.java" -> helloSource))
    val manifest = PluginManifest.read(dir).toOption.get
    assertEquals(PluginRepositories.finish(dir, manifest, "linux"), Right(()))
    assert(Files.isRegularFile(dir.resolve("hello.jar")))
  }

  test("a repository with a committed jar is still built from its sources") {
    val dir = folder(
      javaPlugin,
      Map("src/hello/Hello.java" -> "package hello;\npublic class Hello {\n}\n", "hello.jar" -> "old")
    )
    val manifest = PluginManifest.read(dir).toOption.get
    assertEquals(PluginRepositories.finish(dir, manifest, "linux"), Right(()))
    assert(Files.size(dir.resolve("hello.jar")) > 3)
  }

  test("a compile error names the file and the line") {
    val dir =
      folder(javaPlugin, Map("src/hello/Hello.java" -> "package hello;\npublic class Hello {\n  int x = ;\n}\n"))
    val manifest = PluginManifest.read(dir).toOption.get
    val found = PluginRepositories.finish(dir, manifest, "linux").left.getOrElse(Vector.empty).map(_.toString)
    assert(found.exists(_.contains("Hello.java:3")), found.toString)
  }

  test("build none runs no compiler and writes no jar") {
    val json =
      """{"id":"quiet","name":"Quiet","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","insert":"x"}],"source":{"repository":"https://github.com/a/b","ref":"v1","build":"none"}}"""
    val dir = folder(json, Map("src/hello/Hello.java" -> helloSource))
    val manifest = PluginManifest.read(dir).toOption.get
    assertEquals(PluginRepositories.finish(dir, manifest, "linux"), Right(()))
    assertEquals(Files.exists(dir.resolve("hello.jar")), false)
  }

  test("a build script in the repository is never run") {
    val marker = tempDir().resolve("ran")
    val dir = folder(
      javaPlugin,
      Map(
        "src/hello/Hello.java" -> helloSource,
        "build.sh" -> s"touch '$marker'\n",
        "Makefile" -> s"all:\n\ttouch '$marker'\n"
      )
    )
    val manifest = PluginManifest.read(dir).toOption.get
    assertEquals(PluginRepositories.finish(dir, manifest, "linux"), Right(()))
    assertEquals(Files.exists(marker), false)
  }

  test("a plugin for another system is refused before anything is built") {
    val json =
      """{"id":"mac-only","name":"Mac","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","insert":"x"}],"source":{"repository":"https://github.com/a/b","ref":"v1","build":"none","platforms":["mac"]}}"""
    val dir = folder(json, Map())
    val manifest = PluginManifest.read(dir).toOption.get
    assert(PluginRepositories.finish(dir, manifest, "windows").isLeft)
    assert(PluginRepositories.finish(dir, manifest, "mac").isRight)
  }

  // SR-02, SR-03: an archive is unpacked without its top folder, and nothing leaves the target folder.
  private def zip(entries: (String, String)*): Path =
    val file = Files.createTempFile("aivrelon-zip-test-", ".zip")
    val out = ZipOutputStream(Files.newOutputStream(file))
    entries.foreach { (name, text) =>
      out.putNextEntry(ZipEntry(name))
      out.write(text.getBytes("UTF-8"))
      out.closeEntry()
    }
    out.close()
    file

  test("an archive loses its top folder") {
    val archive =
      zip("aivrelon-plugin-tidy-1.2.0/plugin.json" -> "{}", "aivrelon-plugin-tidy-1.2.0/src/A.java" -> "class A {}")
    val target = tempDir()
    assertEquals(PluginRepositories.unpack(archive, target), Right(()))
    assert(Files.isRegularFile(target.resolve("plugin.json")))
    assert(Files.isRegularFile(target.resolve("src/A.java")))
  }

  test("an archive entry that climbs out of the folder is refused") {
    val archive = zip("repo/plugin.json" -> "{}", "repo/../../escape.txt" -> "x")
    val parent = tempDir()
    val target = parent.resolve("code")
    Files.createDirectories(target)
    assert(PluginRepositories.unpack(archive, target).isLeft)
    assertEquals(Files.exists(parent.resolve("escape.txt")), false)
  }

  test("an empty catalog says why and where else plugins come from") {
    val unread = PluginCatalog.nothingShown(Left("The catalog is not available. Check the network."))
    assert(unread.head.startsWith("The catalog could not be read"), unread)
    assert(unread.exists(_.contains("Try again")), unread)
    val nothing = PluginCatalog.nothingShown(Right(CatalogList(Vector.empty)))
    assertEquals(nothing.head, "Nothing is published in the catalog yet.")
    assert(nothing.last.contains("Install folder") && nothing.last.contains("docs/plugins"), nothing)
    assert(PluginCatalog.nothingShown(Right(CatalogList(
      Vector.empty,
      saved = true
    ))).head.contains("network is not available"))
  }
