package forge

import munit.FunSuite
import java.util.prefs.Preferences

final class AiAccessTest extends FunSuite:
  private val command = AiTask(Vector("git", "status", "--short"), "/usr/bin/git")
  private val g = Grant("/projects/a", "Qwen", command.identity)
  private def check(test: AiAccess => Unit): Unit =
    val node = Preferences.userRoot().node("test-actions-" + java.util.UUID.randomUUID())
    try test(AiAccess(node))
    finally node.removeNode()

  test("Default denies actions. Full automation never transfers to another project") {
    check { p =>
      assertEquals(p.decide(g), AccessDecision.Deny)
      p.change(g.scope, AccessMode.Full)
      assertEquals(p.decide(g), AccessDecision.Allow)
      assertEquals(p.decide(g.copy(scope = "/projects/b")), AccessDecision.Deny)
    }
  }
  test("Always applies to the same AI and exact arguments only in partial mode") {
    check { p =>
      val other = g.copy(scope = "/projects/b")
      p.change(g.scope, AccessMode.Partial)
      p.change(other.scope, AccessMode.Partial)
      assertEquals(p.decide(g), AccessDecision.Ask)
      p.remember(g.copy(scope = "*"))
      assertEquals(AiAccess(p.prefs).decide(other), AccessDecision.Allow)
      assertEquals(p.decide(other.copy(provider = "other")), AccessDecision.Ask)
      assertEquals(
        p.decide(other.copy(action = command.copy(argv = Vector("git", "status")).identity)),
        AccessDecision.Ask
      )
      assertEquals(
        p.decide(other.copy(action = command.copy(executable = "/different/git").identity)),
        AccessDecision.Ask
      )
      p.change(g.scope, AccessMode.Ask)
      assertEquals(p.decide(g), AccessDecision.Ask)
      p.change(g.scope, AccessMode.Plan)
      assertEquals(p.decide(g), AccessDecision.Deny)
      p.clear()
      assertEquals(p.decide(other), AccessDecision.Ask)
    }
  }
  test("Project-only approval and revocation") {
    check { p =>
      p.change(g.scope, AccessMode.Partial)
      p.change("/projects/b", AccessMode.Partial)
      p.remember(g)
      assertEquals(p.decide(g), AccessDecision.Allow)
      assertEquals(p.decide(g.copy(scope = "/projects/b")), AccessDecision.Ask)
      p.revoke(p.grants.head._1)
      assertEquals(p.decide(g), AccessDecision.Ask)
    }
  }
  test("Reading outside the project and other commands are asked about in every mode") {
    check { p =>
      val read = g.copy(action = "Read /etc/hosts")
      for mode <- AccessMode.values do
        p.change(g.scope, mode)
        assertEquals(p.decideAsking(read), AccessDecision.Ask, mode.title)
      p.remember(read)
      p.change(g.scope, AccessMode.Partial)
      assertEquals(p.decideAsking(read), AccessDecision.Allow)
      p.change(g.scope, AccessMode.Full)
      assertEquals(p.decideAsking(read), AccessDecision.Ask)
    }
  }
  test("Only exact requests for available argv are proposals") {
    def parse(text: String) = Proposals.parse(text, Vector(command), false)
    val json = """{"aivrelon":"run","argv":["git","status","--short"]}"""
    assertEquals(parse(json), Some(Proposal.Run(command)))
    assert(parse("Example: " + json).isEmpty)
    assert(parse(json + json).isEmpty)
    assert(parse(json.replace("--short", "--other")).isEmpty)
    assert(parse(json.replace("git", "git; echo x")).isEmpty)
    assert(parse(json.replace("argv", "other")).isEmpty)
    assert(parse(json.replace("run", "edit")).isEmpty)
  }
  test("Edit action requires enabled code access and non-empty original text") {
    val edit = """{"aivrelon":"edit","before":"a","after":"b"}"""
    assertEquals(Proposals.parse(edit, Vector.empty, true), Some(Proposal.Edit("a", "b")))
    assert(Proposals.parse(edit, Vector.empty, false).isEmpty)
    assert(Proposals.parse(edit.replace("\"a\"", "\"\""), Vector.empty, true).isEmpty)
  }
