package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}
import scala.util.Using

/** The delivery format: a package is read only when its digest, its paths and its sizes are what it says. */
class PackagesTest extends munit.FunSuite:
  private def tempDir(): Path = Files.createTempDirectory("aivrelon-package-test-").toRealPath()

  private def folder(files: (String, String)*): Path =
    val dir = tempDir()
    files.foreach { (name, text) =>
      val file = dir.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    dir

  private def save(bytes: Array[Byte]): Path =
    val file = tempDir().resolve("p" + Packages.extension)
    Files.write(file, bytes)
    file

  private val plugin = folder(
    "plugin.json" ->
      """{"id":"demo","name":"Demo","version":"1.2.0","api":1,"commands":[{"id":"a","title":"A","insert":"x"}]}""",
    "docs/readme.txt" -> "hello"
  )

  private def good: Array[Byte] = Packages.write(plugin, "plugin", "demo", "1.2.0", ApiVersion(1, 3), Vector.empty)

  /** A zip with exactly these entries, for packages that `write` would never make. */
  private def zip(entries: (String, String)*): Array[Byte] =
    val out = java.io.ByteArrayOutputStream()
    Using.resource(ZipOutputStream(out)) { zip =>
      entries.foreach { (name, text) =>
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.getBytes(UTF_8))
        zip.closeEntry()
      }
    }
    out.toByteArray

  private def manifest(files: Int, size: Long) =
    s"""{"format":1,"kind":"plugin","id":"demo","version":"1.0.0","api":"1.0","systems":[],"files":$files,"size":$size}"""

  test("a good package unpacks its files and says what it is") {
    val bytes = good
    val target = tempDir().resolve("out")
    val read = Packages.read(save(bytes), Some(Packages.sha256(bytes)), target)
    assertEquals(
      read,
      Right(PackageManifest(
        "plugin",
        "demo",
        "1.2.0",
        ApiVersion(1, 3),
        Vector.empty,
        2,
        5L + Files.size(plugin.resolve("plugin.json"))
      ))
    )
    assertEquals(Files.readString(target.resolve("docs/readme.txt")), "hello")
    assertEquals(Files.readString(target.resolve("plugin.json")), Files.readString(plugin.resolve("plugin.json")))
    assert(!Files.exists(target.resolve(Packages.manifestName)))
  }

  test("the same files always make the same package") {
    assertEquals(Packages.sha256(good), Packages.sha256(good))
    val copy = folder("docs/readme.txt" -> "hello", "plugin.json" -> Files.readString(plugin.resolve("plugin.json")))
    Files.setLastModifiedTime(copy.resolve("plugin.json"), java.nio.file.attribute.FileTime.fromMillis(0))
    assertEquals(
      Packages.sha256(Packages.write(copy, "plugin", "demo", "1.2.0", ApiVersion(1, 3), Vector.empty)),
      Packages.sha256(good)
    )
  }

  test("a package with another digest is refused and nothing is unpacked") {
    val target = tempDir().resolve("out")
    val read = Packages.read(save(good), Some("0" * 64), target)
    assert(read.left.exists(_.contains("not the published one")), read)
    assert(!Files.exists(target))
  }

  test("a path that leaves the package is refused") {
    for name <- Vector("files/../../escape.txt", "../escape.txt", "/etc/escape", "files/a\\..\\b", "files/c:/x")
    do
      val parent = tempDir()
      val read =
        Packages.read(save(zip(Packages.manifestName -> manifest(1, 1), name -> "x")), None, parent.resolve("out"))
      assert(read.left.exists(_.contains("unsafe path")), s"$name: $read")
      assert(!Files.exists(parent.resolve("escape.txt")))
      assert(!Files.exists(parent.resolve("out")))
  }

  test("a file outside files/ is refused") {
    val read = Packages.read(
      save(zip(Packages.manifestName -> manifest(1, 1), "plugin.json" -> "x")),
      None,
      tempDir().resolve("o")
    )
    assert(read.left.exists(_.contains("outside")), read)
  }

  test("a package larger than its limits or than it says is refused") {
    val bytes = good
    val small = PackageLimits(bytes = 4)
    assert(Packages.read(save(bytes), None, tempDir().resolve("o"), small).left.exists(_.contains("more than")))
    assert(Packages.read(save(bytes), None, tempDir().resolve("o"), PackageLimits(files = 1)).left.exists(
      _.contains("more than 1 files")
    ))
    assert(Packages.read(save(bytes), None, tempDir().resolve("o"), PackageLimits(archive = 10)).left.exists(
      _.contains("larger than")
    ))
    // A file that unpacks to more than the manifest promised stops at the first byte more.
    val lying = zip(Packages.manifestName -> manifest(1, 3), "files/big.txt" -> ("x" * 100000))
    val target = tempDir().resolve("o")
    assert(Packages.read(save(lying), None, target).left.exists(_.contains("larger than")))
    assert(!Files.exists(target))
    val counted = zip(Packages.manifestName -> manifest(2, 1), "files/a.txt" -> "x")
    assert(Packages.read(save(counted), None, tempDir().resolve("o")).left.exists(_.contains("holds 1 files")))
  }

  /** The bytes of a zip whose central directory says that `name` was made on `host` with the Unix `mode`. */
  private def marked(name: String, host: Int, mode: Int): Array[Byte] =
    val bytes = zip(Packages.manifestName -> manifest(1, 11), name -> "/etc/passwd")
    val at = (0 until bytes.length - 4).find(i =>
      bytes(i) == 0x50 && bytes(i + 1) == 0x4b && bytes(i + 2) == 1 && bytes(i + 3) == 2 &&
        String(bytes, i + 46, name.length, UTF_8) == name
    ).get
    bytes(at + 5) = host.toByte
    (0 until 4).foreach(i => bytes(at + 38 + i) = (((mode << 16) >>> (8 * i)) & 0xff).toByte)
    bytes

  test("a link inside a package is refused, from Unix and from macOS") {
    for host <- Vector(3, 19) do
      // Mode 0120777: a symbolic link.
      val bytes = marked("files/link", host, 0xa1ff)
      val target = tempDir().resolve("o")
      val read = Packages.read(save(bytes), Some(Packages.sha256(bytes)), target)
      assert(read.left.exists(_.contains("is a link")), s"$host: $read")
      assert(!Files.exists(target))
  }

  test("a special file inside a package is refused") {
    // Mode 0010644: a named pipe; 0020644: a device.
    for mode <- Vector(0x11a4, 0x21a4) do
      val read = Packages.read(save(marked("files/pipe", 3, mode)), None, tempDir().resolve("o"))
      assert(read.left.exists(_.contains("special file")), read)
    // An ordinary file made on Unix (0100644) is fine.
    assert(Packages.read(save(marked("files/plain", 3, 0x81a4)), None, tempDir().resolve("o")).isRight)
  }

  test("programs of a package can be run after unpacking") {
    assume(!PlatformTools.windows, "Windows has no executable bit")
    val dir = folder("bin/tool" -> "#!/bin/sh\necho hi\n", "readme.txt" -> "hi")
    val bytes =
      Packages.write(dir, "pack", "tools", "1.0.0", ApiVersion(1, 0), Vector("mac"), executable = Set("bin/tool"))
    val target = tempDir().resolve("o")
    val read = Packages.read(save(bytes), None, target).fold(fail(_), identity)
    assertEquals(read.executable, Vector("bin/tool"))
    assert(Packages.isExecutable(target.resolve("bin/tool")))
    assert(!Packages.isExecutable(target.resolve("readme.txt")))
    // Without programs the manifest has no such field, so the packages of plugins keep their bytes.
    assert(!Packages.manifestJson(read.copy(executable = Vector.empty)).contains("executable"))
    val lying = zip(
      Packages.manifestName -> manifest(1, 1).replace("\"size\":1", "\"size\":1,\"executable\":[\"other\"]"),
      "files/a" -> "x"
    )
    assert(Packages.read(save(lying), None, tempDir().resolve("o")).left.exists(_.contains("not in the package")))
  }

  test("litter, caches and the records of aivrelon are not packed") {
    val dir = folder(
      "plugin.json" -> "{}",
      "__pycache__/a.pyc" -> "x",
      "node_modules/x/index.js" -> "x",
      ".venv/bin/python" -> "x",
      ".idea/workspace.xml" -> "x",
      "Thumbs.db" -> "x",
      ".source.json" -> "{}",
      "src/.DS_Store" -> "x"
    )
    assertEquals(Packages.contents(dir), Vector("plugin.json"))
  }

  test("a link in a folder is not packed") {
    val dir = folder("plugin.json" -> "{}")
    // Windows makes links only with rights that a test does not have.
    assume(scala.util.Try(Files.createSymbolicLink(dir.resolve("other"), Path.of("plugin.json"))).isSuccess)
    intercept[PackageError](Packages.write(dir, "plugin", "demo", "1.0.0", ApiVersion(1, 0), Vector.empty))
  }

  test("the same name twice, a missing manifest or a newer format is refused") {
    val twice = zip(Packages.manifestName -> manifest(2, 2), "files/A.txt" -> "x", "files/a.txt" -> "y")
    assert(Packages.read(save(twice), None, tempDir().resolve("o")).left.exists(_.contains("twice")))
    assert(Packages.read(save(zip("files/a.txt" -> "x")), None, tempDir().resolve("o")).left.exists(
      _.contains("no " + Packages.manifestName)
    ))
    val newer = zip(Packages.manifestName -> manifest(1, 1).replace("\"format\":1", "\"format\":2"), "files/a" -> "x")
    assert(Packages.read(save(newer), None, tempDir().resolve("o")).left.exists(_.contains("newer aivrelon")))
    assert(Packages.read(save("not a zip".getBytes(UTF_8)), None, tempDir().resolve("o")).isLeft)
  }

  test("an API need fits when the major number is the same and the minor not newer") {
    assert(ApiVersion(1, 0).fits(ApiVersion(1, 6)))
    assert(ApiVersion(1, 6).fits(ApiVersion(1, 6)))
    assert(!ApiVersion(1, 7).fits(ApiVersion(1, 6)))
    assert(!ApiVersion(2, 0).fits(ApiVersion(1, 6)))
    assert(!ApiVersion(0, 9).fits(ApiVersion(1, 6)))
    assert(ApiVersion.problem(ApiVersion(1, 9), ApiVersion(1, 6)).exists(_.contains("Update aivrelon")))
    assertEquals(ApiVersion.parse("1.4"), Some(ApiVersion(1, 4)))
    assertEquals(ApiVersion.parse("1.4.0"), Some(ApiVersion(1, 4)))
    assertEquals(ApiVersion.parse("one"), None)
    assert(ApiVersion(aivrelon.plugin.Api.major, aivrelon.plugin.Api.minor).fits())
  }

  test("a package names the systems it works on") {
    val manifest = PackageManifest("pack", "jdk", "25.0.1", ApiVersion(1, 0), Vector("mac", "linux"), 1, 1)
    assert(manifest.supports("mac"))
    assert(!manifest.supports("windows"))
    assert(manifest.copy(systems = Vector.empty).supports("windows"))
    assert(Packages.parseManifest(Packages.manifestJson(manifest)) == Right(manifest))
    assert(Packages.parseManifest(Packages.manifestJson(manifest).replace("\"linux\"", "\"amiga\"")).isLeft)
  }

  test("the manifest shown in docs/plugins/packages.md reads") {
    val text = Files.readString(Path.of("docs", "plugins", "packages.md"))
    val block = "(?s)```json\n(.*?)```".r.findFirstMatchIn(text).get.group(1)
    assertEquals(Packages.parseManifest(block).map(_.id), Right("todo-list"))
  }

  test("a folder that is there already is neither used nor removed") {
    val target = Files.createDirectories(tempDir().resolve("out"))
    Files.writeString(target.resolve("mine.txt"), "keep")
    assert(Packages.read(save(good), None, target).left.exists(_.contains("exists already")))
    assertEquals(Files.readString(target.resolve("mine.txt")), "keep")
  }
