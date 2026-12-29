package forge

class AiModelsTest extends munit.FunSuite:
  test("the models Claude Code tells are read, and a name cannot be a switch") {
    val output =
      """{"type":"system","subtype":"init"}
{"type":"control_response","response":{"subtype":"success","response":{"models":[{"value":"default","displayName":"Default","description":"Use the default model"},{"value":"sonnet","displayName":"Sonnet","description":"Sonnet 5 · Everyday work"},{"value":"--evil","description":"x"}]}}}"""
    assertEquals(
      AiModels.read(output).map(m => m.value -> m.title),
      Vector("default" -> "As set in Claude Code", "sonnet" -> "Sonnet 5")
    )
    assert(AiModels.valid("claude-sonnet-5[1m]") && !AiModels.valid("--help") && !AiModels.valid("a b"))
    val command = CliKind.Claude.promptCommand("claude", model = Some("sonnet"))
    assertEquals(command.takeRight(2), Seq("--model", "sonnet"))
    assert(!CliKind.ChatGPT.promptCommand("codex", model = Some("sonnet")).contains("sonnet"))
  }
