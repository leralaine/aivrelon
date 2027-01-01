package forge

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}

class ToolInstallTest extends munit.FunSuite:
  private val folders =
    FunFixture[Path](_ => Files.createTempDirectory("aivrelon-tools"), PluginRepositories.deleteTree)
  private val platform = Platform.here
  private val program = if PlatformTools.windows then "aivrelon-sample-tool.cmd" else "aivrelon-sample-tool"
  private val script = if PlatformTools.windows then "@echo ready\r\n" else "#!/bin/sh\necho ready\n"

  /** A zip as a maker publishes it: one folder on top, the program in its `bin`. */
  private def archive: Array[Byte] =
    val out = ByteArrayOutputStream()
    scala.util.Using.resource(ZipOutputStream(out)) { zip =>
      zip.putNextEntry(ZipEntry(s"sample-1.2.3/bin/$program"))
      zip.write(script.getBytes(UTF_8))
      zip.closeEntry()
      zip.putNextEntry(ZipEntry("sample-1.2.3/README"))
      zip.write("a tool".getBytes(UTF_8))
      zip.closeEntry()
    }
    out.toByteArray

  private val url = "https://example.com/sample-1.2.3.zip"
  private def tool(digest: String, bins: String = "*/bin"): Tool =
    Tool(
      "sample",
      Need("Sample", "https://example.com", () => false),
      Some(OwnRecipe(
        "example.com",
        "https://example.com/list",
        (_, _) =>
          Right(Download(url, Digest.sha256(digest), Some(Archives.Kind.Zip), "1.2.3", Some(archive.length.toLong))),
        _ => Vector(bins)
      ))
    )

  folders.test("a download with the published digest lands in its folder and its programs are found") { folder =>
    ToolFolder.using(folder) {
      val bytes = archive
      val network = SavedNetwork(Map.empty, Map(url -> bytes))
      val sample = tool(Packages.sha256(bytes))
      val plan = ToolPlan.make(Vector(sample), Where.Own, platform, network, _ => None)
      var said = Vector.empty[String]
      assertEquals(ToolInstall.run(plan, line => said :+= line, network = network, platform = platform), Right(()))
      val record = ToolFolder.find("sample").get
      assertEquals((record.version, record.bins), ("1.2.3", Vector("sample-1.2.3/bin")))
      assert(sample.found)
      val bin = folder.resolve("sample/sample-1.2.3/bin").toString
      assert(PlatformTools.search.contains(bin), PlatformTools.search)
      assert(said.exists(_.contains("is the published one")), said)
      // Nothing of the work is left beside the tools.
      assertEquals(scala.util.Using.resource(Files.list(folder))(_.toArray.length), 1)

      if !PlatformTools.windows then
        // ZipOutputStream writes no Unix modes; the zips of makers (Gradle, Maven) carry them.
        Archives.executable(folder.resolve(s"sample/sample-1.2.3/bin/$program"))
        var output = Vector.empty[String]
        ToolInstall.execute("Sample", Vector("aivrelon-sample-tool"), Map.empty, line => output :+= line)
        assert(output.contains("ready"), output)

      assertEquals(ToolFolder.remove("sample"), Right(()))
      assert(!Files.exists(folder.resolve("sample")) && !PlatformTools.search.contains(bin))
      assert(ToolFolder.remove("sample").isLeft)
    }
  }

  folders.test("a download whose digest differs installs nothing and says so") { folder =>
    ToolFolder.using(folder) {
      val network = SavedNetwork(Map.empty, Map(url -> archive))
      val plan = ToolPlan.make(Vector(tool("0" * 64)), Where.Own, platform, network, _ => None)
      val result = ToolInstall.run(plan, _ => (), network = network, platform = platform)
      assert(result.left.exists(_.contains("not the file its maker published")), result)
      assertEquals(ToolFolder.installed, Vector.empty)
      assertEquals(scala.util.Using.resource(Files.list(folder))(_.toArray.length), 0)
    }
  }

  folders.test("an archive without the promised folder, or a record that points outside, is not believed") { folder =>
    ToolFolder.using(folder) {
      val bytes = archive
      val network = SavedNetwork(Map.empty, Map(url -> bytes))
      val plan =
        ToolPlan.make(Vector(tool(Packages.sha256(bytes), "*/missing")), Where.Own, platform, network, _ => None)
      assert(ToolInstall.run(
        plan,
        _ => (),
        network = network,
        platform = platform
      ).left.exists(_.contains("*/missing")))
      assertEquals(ToolFolder.installed, Vector.empty)

      val forged = Files.createDirectories(folder.resolve("forged"))
      ToolFolder.writeRecord(forged, OwnTool("forged", "Forged", "1", "", "", Vector("../../usr/bin")))
      ToolFolder.refresh()
      assertEquals(ToolFolder.installed, Vector.empty)
    }
  }

  folders.test("a JDK of aivrelon's folder is JAVA_HOME for programs, unless the person set one") { folder =>
    ToolFolder.using(folder) {
      val jdk = Files.createDirectories(folder.resolve("java/jdk-25/bin"))
      ToolFolder.writeRecord(
        folder.resolve("java"),
        OwnTool("java", "Java", "25", "", "", Vector("jdk-25/bin"), Some("jdk-25"))
      )
      ToolFolder.refresh()
      val environment = java.util.HashMap[String, String]()
      PlatformTools.putPath(environment, "/bin")
      assertEquals(environment.get("JAVA_HOME"), jdk.getParent.toString)
      val own = java.util.HashMap[String, String]()
      own.put("JAVA_HOME", "/mine")
      PlatformTools.putPath(own, "/bin")
      assertEquals(own.get("JAVA_HOME"), "/mine")
    }
  }

  folders.test("tests of a project run with its own .venv; without one, with the Python that has pytest") { folder =>
    val venv = PythonHome.inside(folder)
    Files.createDirectories(venv.getParent)
    Files.writeString(venv, "")
    Archives.executable(venv)
    assume(Files.isExecutable(venv), "this file system has no executable bit")
    assertEquals(PythonHelp.forTests(folder, _ => fail("the .venv needs no question")), venv.toString)
    val bare = Files.createDirectories(folder.resolve("bare"))
    // The Python of the computer with pytest is always taken; aivrelon's environment only stands in for one without.
    assertEquals(PythonHelp.forTests(bare, _ => true), PythonHome.name)
  }

  folders.test("a tool whose set-up did not make its folders is not found, so it is offered again") { folder =>
    ToolFolder.using(folder) {
      val home = Files.createDirectories(folder.resolve("rusty"))
      ToolFolder.writeRecord(
        home,
        OwnTool("rusty", "Rusty", "1.0", "https://example.com", "", Vector("cargo/bin"), None, Map.empty)
      )
      ToolFolder.refresh()
      val rusty = Tool("rusty", Need("Rusty", "https://example.com", () => false))
      assert(rusty.mine.nonEmpty)
      assert(!rusty.found)
      Files.createDirectories(home.resolve("cargo/bin"))
      assert(rusty.found)
    }
  }
