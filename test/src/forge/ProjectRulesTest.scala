package forge

import java.nio.file.{Files, Path}

/** The project's rules for AI assistants: AGENTS.md, CLAUDE.md and its includes (aivrelon-176, R-1). */
class ProjectRulesTest extends munit.FunSuite:
  private def project(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-rules").toRealPath()
    files.foreach { (name, text) =>
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    root

  test("includes are paths outside code, not mentions or e-mail addresses") {
    val text =
      """Rules: @AGENTS.md and @docs/style.md.
        |Ask @someone, write to ann@example.com, see `@not/this.md`.
        |```
        |@neither/this.md
        |```
        |""".stripMargin
    assertEquals(ProjectRules.includes(text), Vector("AGENTS.md", "docs/style.md"))
  }

  test("CLAUDE.md with its includes, each file once; AGENTS.md first") {
    val root = project(
      "AGENTS.md" -> "Use Threads.\n",
      "CLAUDE.md" -> "@AGENTS.md\n@docs/more.md\n",
      "docs/more.md" -> "More rules, see @../AGENTS.md and @gone.md\n"
    )
    val found = ProjectRules.find(root)
    assertEquals(found.rules.map(_.name), Vector("AGENTS.md", "CLAUDE.md", "docs/more.md"))
    assertEquals(found.rules.last.from, Some("CLAUDE.md"))
    assertEquals(found.problems, Vector("docs/more.md includes docs/gone.md, which is not there"))
  }

  test("an include outside the project or in the home folder is named, not read") {
    val outside = Files.createTempFile("aivrelon-outside", ".md")
    Files.writeString(outside, "secret rules\n")
    val root = project("CLAUDE.md" -> s"@${"../" * 12}${outside.toString.stripPrefix("/")}\n@~/.claude/mine.md\n")
    val found = ProjectRules.find(root)
    assertEquals(found.rules.map(_.name), Vector("CLAUDE.md"))
    assertEquals(found.problems.size, 2, found.problems)
    assert(found.problems.exists(_.contains("outside the project")), found.problems)
    assert(found.problems.exists(_.contains("home folder")), found.problems)
    assert(!found.rules.exists(_.text.contains("secret rules")))
  }

  test("without rules in a subfolder of a repository, those at its top are taken") {
    assume(PlatformTools.program("git").nonEmpty)
    val root = project("AGENTS.md" -> "Top rules\n", "app/src/Main.scala" -> "object Main\n")
    VersionControl(root, Vcs.Git).invoke("init", "-b", "main")
    val found = ProjectRules.find(root.resolve("app"))
    assertEquals(found.rules.map(_.text), Vector("Top rules\n"))
  }

  test("rules longer than the limit are shortened with a mark, never dropped; the list says so") {
    val big = "rule line\n" * 10_000
    val root = project("AGENTS.md" -> big, "CLAUDE.md" -> "Short and whole\n")
    val pack = ContextPack()
    val text = ProjectRules.section(pack, ProjectRules.find(root), 5_000)
    val context = pack.result()
    assert(text.contains("--- AGENTS.md"), text.take(300))
    assert(text.contains("characters of AGENTS.md left out here"), text)
    assert(text.contains("Short and whole"), text)
    assert(text.length < 6_000, text.length.toString)
    val agents = context.items.find(_.name == "AGENTS.md").get
    assertEquals(agents.fit, SentContext.Fit.Shortened)
    assertEquals(agents.size, big.length)
    assertEquals(agents.version, ContextPack.version(big))
    assertEquals(context.items.find(_.name == "CLAUDE.md").map(_.fit), Some(SentContext.Fit.Whole))
  }

  test("no rules: nothing is added") {
    val pack = ContextPack()
    assertEquals(ProjectRules.section(pack, ProjectRules.find(project("README.md" -> "hi\n"))), "")
    assertEquals(pack.result().items, Vector.empty)
  }
