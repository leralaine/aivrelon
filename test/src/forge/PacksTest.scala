package forge

class PacksTest extends munit.FunSuite:
  private val start = Setup.simple

  test("the four choices: editor only is the Notepad profile, full has every pack") {
    assertEquals(Packs.of(PackChoice.EditorOnly), Set.empty[String])
    assertEquals(Packs.of(PackChoice.Essentials), Set("git", "terminal", "ai"))
    assertEquals(Packs.of(PackChoice.Full), Packs.all.map(_.id).toSet)
    val editor = Packs.setup(Set.empty, start)
    assertEquals(editor.mode, PerformanceMode.Notepad)
    assertEquals(editor.languages, Packs.base)
    assertEquals(editor.panels, Set.empty[String])
    val full = Packs.setup(Packs.of(PackChoice.Full), start)
    assertEquals(full.languages, Language.values.toSet)
    assertEquals(full.panels, Setup.panels.map(_._1).toSet)
    assertEquals(full.mode, PerformanceMode.Balanced)
  }

  test("a choice is what its packs are; anything else is Custom") {
    PackChoice.values.filterNot(_ == PackChoice.Custom).foreach(choice =>
      assertEquals(Packs.choice(Packs.of(choice)), choice)
    )
    assertEquals(Packs.choice(Set("git", "python")), PackChoice.Custom)
    assertEquals(Packs.choice(Packs.of(PackChoice.Essentials) + "python"), PackChoice.Custom)
  }

  test("the essentials bring Git, the terminal and AI but no language beyond the base") {
    val next = Packs.setup(Packs.of(PackChoice.Essentials), start)
    assertEquals(next.languages, Packs.base)
    assert(next.panels("vcs") && next.tabs("Terminal") && next.tabs("Git") && next.console)
    assertEquals(Packs.on(next, ai = true), Packs.of(PackChoice.Essentials))
    assertEquals(Packs.on(next, ai = false), Set("git", "terminal"))
  }

  test("what the window has now is read back as packs, and the text of the setting keeps them") {
    val chosen = Set("python", "web", "docker", "git")
    val setup = Packs.setup(chosen, start)
    assertEquals(Packs.on(setup, ai = false), chosen)
    assertEquals(Packs.ids(Packs.text(chosen)), chosen)
    assertEquals(Packs.ids("python, nothing,,git"), Set("python", "git"))
    assertEquals(Packs.on(Packs.setup(Set.empty, start), ai = true), Set.empty[String])
  }

  test("the tools of the chosen packs come once; of two AI programs one is enough") {
    val tools = Packs.tools(Set("java", "kotlin", "android"))
    assertEquals(
      tools.map(_.id),
      Vector("java", "maven", "gradle", "pack-java", "kotlin", "pack-kotlin", "android")
    )
    assert(Packs.shown(Set("ai")).map(_.id) == Vector("claude", "codex"))
    val ai = Packs.tools(Set("ai")).map(_.id)
    assert(ai.isEmpty || ai == Vector("claude"), ai)
  }

  test("every pack belongs to a group and says what it is; ids are unique") {
    assertEquals(Packs.all.map(_.id).distinct.size, Packs.all.size)
    assert(Packs.all.forall(pack => pack.title.nonEmpty && pack.detail.nonEmpty && Packs.groups.contains(pack.group)))
    assertEquals(Packs.all.flatMap(_.panels).toSet, Setup.panels.map(_._1).toSet)
    assert(Packs.all.flatMap(_.tabs).toSet.subsetOf(Setup.tabs.toSet))
  }
