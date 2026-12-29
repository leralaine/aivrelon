package forge

/** Providers are found by the name the person chose, and say what they can do. Nothing is asked here. */
class AiProviderTest extends munit.FunSuite:
  private val local = LocalModel("Home model", "http://127.0.0.1:8080/v1", "qwen")

  test("a local profile is found by its name before a program of the same kind") {
    val found = AiProvider.find("Home model", Vector(local), _ => None)
    assertEquals(found.map(_.name), Some("Home model"))
    assertEquals(found.map(_.capabilities.files), Some(false))
    assertEquals(AiProvider.find("Nobody", Vector(local), _ => None), None)
  }

  test("a program of a maker is named with its model and may read the project") {
    val claude = AiProvider.Cli(CliKind.Claude, "/usr/local/bin/claude", Some("opus"))
    assertEquals(claude.name, "Claude · opus")
    assert(claude.capabilities.files)
    assertEquals(claude.capabilities.models, AiModels.usual)
    assertEquals(AiProvider.Cli(CliKind.ChatGPT, "/x/codex", None).capabilities.models, Vector.empty)
  }

  test("Battle sees the local profiles first") {
    assertEquals(AiProvider.all(Vector(local)).headOption.map(_.name), Some("Home model"))
  }
