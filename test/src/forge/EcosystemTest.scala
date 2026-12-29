package forge

class EcosystemTest extends munit.FunSuite:
  test("every language is in a direction and has its tools, but plain text and JSON need none") {
    val placed = Direction.all.flatMap(_.languages).toSet
    assertEquals(Language.values.toSet -- placed, Set.empty[Language])
    assertEquals(Language.values.toSet -- Ecosystem.all.keySet, Set[Language](Language.Text, Language.Json))
  }
  test("the tools of a language are added to what there is, and nothing is put away") {
    val start = Ecosystem.all(Language.Python).add(Setup.simple)
    val both = Ecosystem.all(Language.Java).add(start)
    assert(start.languages.subsetOf(both.languages) && start.panels.subsetOf(both.panels) &&
      start.tabs.subsetOf(both.tabs))
    assert(both.tabs("JVM") && both.kits.contains("java-web") && both.kits.contains("python"))
    assertEquals(both.tool, Some(BuildTool.Python))
  }
