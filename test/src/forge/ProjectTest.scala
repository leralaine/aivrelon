package forge

import munit.FunSuite
import java.nio.file.{Path, Files}
import java.util.prefs.Preferences
import scala.jdk.CollectionConverters.*
import java.util.concurrent.TimeUnit
import java.net.InetSocketAddress
import com.sun.net.httpserver.HttpServer
import com.google.gson.JsonParser

final class ProjectTest extends FunSuite:
  private def folder(f: Path => Unit): Unit =
    val root = Files.createTempDirectory("aivrelon-project-test").toRealPath()
    try f(root)
    finally
      scala.util.Using.resource(Files.walk(root))(_.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists(_)))

  test("Project paths disambiguate filenames and ignore symlinks, hidden and generated files") {
    folder { root =>
      Seq("app", "demo", "target", ".git").foreach { dir =>
        Files.createDirectory(root.resolve(dir))
        Files.writeString(root.resolve(dir + "/Main.kt"), dir)
      }
      Files.createSymbolicLink(root.resolve("linked.kt"), root.resolve("app/Main.kt"))
      val project = Project.scan(root)
      assertEquals(project.files.map(_.name), Vector("app/Main.kt", "demo/Main.kt"))
      project.files.foreach(project.load)
      assertEquals(project.files.map(_.code), Vector("app", "demo"))
    }
  }

  test("Saving preserves CRLF and rejects concurrent changes") {
    folder { root =>
      val path = Files.writeString(root.resolve("a.py"), "abc\r\n")
      val project = Project.scan(root)
      val file = project.files.head
      project.load(file)
      file.code = "new\n"
      assert(project.dirty(file))
      project.save(file)
      assertEquals(Files.readString(path), "new\r\n")
      assert(!project.dirty(file))
      Files.writeString(path, "external")
      file.code = "edited"
      intercept[IllegalArgumentException](project.save(file))
      assertEquals(Files.readString(path), "external")
    }
  }

  test("Project history is persisted, deduplicated, bounded and clearable") {
    val node = Preferences.userRoot.node("test-project-" + java.util.UUID.randomUUID())
    try folder { root =>
        val p = ProjectHistory(node)
        (0 to 12).foreach(i => p.touch(Files.createDirectory(root.resolve(i.toString))))
        p.touch(root.resolve("8"))
        assertEquals(ProjectHistory(node).entries.size, 10)
        assertEquals(p.entries.head, root.resolve("8"))
        assertEquals(p.entries.distinct, p.entries)
        p.clear()
        assert(p.entries.isEmpty)
      }
    finally node.removeNode()
  }

  test("Only local endpoints and unique built-in names are allowed") {
    for value <- List("https://example.com/v1", "http://localhost@example.com/v1", "http://localhost:1234/v1?x=1") do
      intercept[IllegalArgumentException](LocalAI.url(value, "models"))
    intercept[IllegalArgumentException](LocalAI.qwen.copy(name = "Codex").validate())
    assertEquals(LocalAI.url("http://localhost:11434/v1/", "models").getPath, "/v1/models")
  }

  test("Local profile can be saved, selected, used and removed") {
    val prefs = Preferences.userRoot.node("test-local-" + java.util.UUID.randomUUID())
    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    val body = java.util.concurrent.atomic.AtomicReference[String]("")
    server.createContext(
      "/v1/",
      exchange =>
        val models = exchange.getRequestURI.getPath == "/v1/models"
        val response = if models then """{"data":[{"id":"model1"}]}"""
        else
          body.set(new String(exchange.getRequestBody.readAllBytes(), "UTF-8"))
          """{"choices":[{"message":{"content":"Привет!"}}]}"""
        val data = response.getBytes("UTF-8")
        exchange.sendResponseHeaders(200, data.length)
        exchange.getResponseBody.write(data)
        exchange.close()
    )
    server.start()
    try
      val profile = LocalModel("Local", "http://127.0.0.1:" + server.getAddress.getPort + "/v1", "model1")
      LocalAI.save(prefs, Vector(profile))
      assertEquals(LocalAI.load(prefs), Vector(profile))
      assertEquals(LocalAI.models(profile.base), Vector("model1"))
      val text = "тест\n\"Qwen\""
      val result = LocalAI.prompt(profile, text).result.get(8, TimeUnit.SECONDS)
      assertEquals(result.stdout, "Привет!")
      val data = JsonParser.parseString(body.get()).getAsJsonObject
      assertEquals(data.get("model").getAsString, "model1")
      assertEquals(data.getAsJsonArray("messages").get(0).getAsJsonObject.get("content").getAsString, text)
      LocalAI.save(prefs, Vector.empty)
      assert(LocalAI.load(prefs).isEmpty)
    finally
      server.stop(0)
      prefs.removeNode()
  }
