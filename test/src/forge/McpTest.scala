package forge

import com.google.gson.JsonParser
import java.nio.file.Files

class McpTest extends munit.FunSuite:
  private val root =
    val folder = Files.createTempDirectory("aivrelon-mcp").toRealPath()
    Files.writeString(folder.resolve("notes.txt"), "hello agent\n")
    folder

  private def ask(server: Mcp, method: String, params: String = "{}") =
    JsonParser.parseString(
      server.answer(s"""{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}""").get
    ).getAsJsonObject
  private def text(answer: com.google.gson.JsonObject) =
    answer.getAsJsonObject("result").getAsJsonArray("content").get(0).getAsJsonObject.get("text").getAsString

  test("an agent reads; proposing and running need a permission") {
    val reading = Mcp(root, Set.empty)
    try
      assertEquals(
        ask(reading, "initialize").getAsJsonObject("result").getAsJsonObject("serverInfo").get("name").getAsString,
        "aivrelon"
      )
      assertEquals(reading.answer("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""), None)
      val tools = ask(reading, "tools/list").toString
      assert(tools.contains("list_files") && !tools.contains("propose_changes") && !tools.contains("run_tests"), tools)
      assert(text(ask(
        reading,
        "tools/call",
        """{"name":"search","arguments":{"text":"agent"}}"""
      )).contains("notes.txt:1:7"))
      assert(ask(reading, "tools/call", """{"name":"run_tests"}""").has("error"))
      assert(ask(reading, "no/such").has("error"))
      assert(JsonParser.parseString(reading.answer("rubbish").get).getAsJsonObject.has("error"))
    finally reading.close()
  }

  test("a proposal of an agent waits and changes nothing") {
    val server = Mcp(root, Set("propose"))
    try
      val said = text(ask(
        server,
        "tools/call",
        """{"name":"propose_changes","arguments":{"title":"Greet","changes":[{"file":"notes.txt","content":"hi\n"}]}}"""
      ))
      assert(said.contains("waits in the window"), said)
      assertEquals(Files.readString(root.resolve("notes.txt")), "hello agent\n")
      assertEquals(ChangeSets.proposals(root).map(_.title), Vector("Greet"))
      val refused = ask(
        server,
        "tools/call",
        """{"name":"propose_changes","arguments":{"title":"Bad","changes":[{"file":"../x","content":"x"}]}}"""
      )
      assertEquals(refused.getAsJsonObject("result").get("isError").getAsBoolean, true)
    finally server.close()
  }

  test("options name the folder and the permissions") {
    assertEquals(Mcp.options(Vector(root.toString, "--allow", "propose,run")), Right(root -> Set("propose", "run")))
    assert(Mcp.options(Vector(root.toString, "--allow", "apply")).isLeft)
    assert(Mcp.options(Vector.empty).isLeft)
  }
