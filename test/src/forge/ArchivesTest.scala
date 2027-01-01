package forge

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.{GZIPOutputStream, ZipEntry, ZipOutputStream}

class ArchivesTest extends munit.FunSuite:
  private val folders =
    FunFixture[Path](_ => Files.createTempDirectory("aivrelon-archives"), PluginRepositories.deleteTree)

  /** One tar entry: `kind` '0' file, '5' folder, '2' link. */
  private def entry(name: String, kind: Char, body: Array[Byte] = Array.empty, link: String = "", mode: Int = 0x1a4)
    : Array[Byte] =
    val header = new Array[Byte](512)
    def put(text: String, at: Int, length: Int): Unit =
      val bytes = text.getBytes(UTF_8)
      System.arraycopy(bytes, 0, header, at, math.min(bytes.length, length))
    put(name, 0, 100)
    put(f"${mode}%07o", 100, 8)
    put(f"${body.length}%011o", 124, 12)
    put("00000000000", 136, 12)
    header(156) = kind.toByte
    put(link, 157, 100)
    put("ustar", 257, 6)
    put("        ", 148, 8)
    put(f"${header.map(_ & 0xff).sum}%06o\u0000 ", 148, 8)
    val padding = new Array[Byte]((512 - body.length % 512) % 512)
    header ++ body ++ padding

  private def tarGz(folder: Path, entries: Array[Byte]*): Path =
    val out = ByteArrayOutputStream()
    scala.util.Using.resource(GZIPOutputStream(out))(_.write(entries.reduce(_ ++ _) ++ new Array[Byte](1024)))
    Files.write(folder.resolve("tool.tar.gz"), out.toByteArray)

  folders.test("a tar.gz keeps folders, links inside and the executable bit") { folder =>
    assume(!PlatformTools.windows, "Windows makes links only with the rights of a developer")
    val archive = tarGz(
      folder,
      entry("node-v1/", '5'),
      entry("node-v1/bin/node", '0', "binary".getBytes(UTF_8), mode = 0x1ed),
      entry("node-v1/lib/npm-cli.js", '0', "script".getBytes(UTF_8)),
      entry("node-v1/bin/npm", '2', link = "../lib/npm-cli.js")
    )
    val target = Files.createDirectory(folder.resolve("out"))
    Archives.unpack(archive, Archives.Kind.TarGz, target)
    assertEquals(Files.readString(target.resolve("node-v1/bin/node")), "binary")
    assert(Files.isSymbolicLink(target.resolve("node-v1/bin/npm")))
    assertEquals(Files.readString(target.resolve("node-v1/bin/npm")), "script")
    if !PlatformTools.windows then assert(Packages.isExecutable(target.resolve("node-v1/bin/node")))
    assertEquals(ToolRecipes.locate(target, "*/bin"), Some("node-v1/bin"))
    assertEquals(ToolRecipes.locate(target, "*/nothing"), None)
  }

  folders.test("a path or a link that leaves the folder stops the unpacking") { folder =>
    assume(!PlatformTools.windows, "Windows makes links only with the rights of a developer")
    def refused(entries: Array[Byte]*): String =
      val archive = tarGz(Files.createTempDirectory(folder, "a"), entries*)
      val target = Files.createTempDirectory(folder, "out")
      intercept[ArchiveError](Archives.unpack(archive, Archives.Kind.TarGz, target)).getMessage
    assert(refused(entry("../evil", '0', "x".getBytes(UTF_8))).contains("unsafe path"))
    assert(refused(entry("/etc/evil", '0', "x".getBytes(UTF_8))).contains("unsafe path"))
    assert(refused(entry("a/link", '2', link = "../../outside")).contains("points outside"))
    assert(refused(entry("a/link", '2', link = "/etc/passwd")).contains("points outside"))
    // A file written through a link to a folder would land where the link points.
    assert(refused(entry("a/", '5'), entry("a/up", '2', link = "."), entry("a/up/x", '0', "x".getBytes(UTF_8)))
      .contains("through a link"))
    assert(!Files.exists(folder.resolve("evil")) && !Files.exists(folder.resolve("outside")))
  }

  folders.test("a zip with a path that leaves the folder is refused, a plain one is unpacked") { folder =>
    def zip(name: String, names: String*): Path =
      val file = folder.resolve(name)
      scala.util.Using.resource(ZipOutputStream(Files.newOutputStream(file))) { out =>
        names.foreach { entry =>
          out.putNextEntry(ZipEntry(entry))
          out.write(entry.getBytes(UTF_8))
          out.closeEntry()
        }
      }
      file
    val good = Files.createDirectory(folder.resolve("good"))
    Archives.unpack(zip("good.zip", "gradle-9/bin/gradle", "gradle-9/lib/a.jar"), Archives.Kind.Zip, good)
    assertEquals(Files.readString(good.resolve("gradle-9/bin/gradle")), "gradle-9/bin/gradle")
    val bad = Files.createDirectory(folder.resolve("bad"))
    intercept[ArchiveError](Archives.unpack(zip("bad.zip", "ok.txt", "../escape.txt"), Archives.Kind.Zip, bad))
    assert(!Files.exists(folder.resolve("escape.txt")))
  }

  folders.test("a gzip becomes the one program it holds") { folder =>
    val out = ByteArrayOutputStream()
    scala.util.Using.resource(GZIPOutputStream(out))(_.write("#!/bin/sh\necho scala".getBytes(UTF_8)))
    val archive = Files.write(folder.resolve("scala-cli.gz"), out.toByteArray)
    val target = Files.createDirectory(folder.resolve("out"))
    Archives.unpack(archive, Archives.Kind.Gzip, target, "scala-cli")
    assert(Files.readString(target.resolve("scala-cli")).contains("echo scala"))
    if !PlatformTools.windows then assert(Packages.isExecutable(target.resolve("scala-cli")))
    assertEquals(Archives.Kind.of("x.tar.gz"), Some(Archives.Kind.TarGz))
    assertEquals(Archives.Kind.of("x.gz"), Some(Archives.Kind.Gzip))
    assertEquals(Archives.Kind.of("x.pkg"), None)
  }
