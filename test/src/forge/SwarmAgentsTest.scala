package forge

import forge.Swarm.{Brief, Role, Subtask}
import java.nio.file.{Files, Path}
import java.util.concurrent.CompletableFuture

/** The coordinator and the workers of a swarm when an assistant answers. */
class SwarmAgentsTest extends munit.FunSuite:
  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  /** Answers in turn, and keeps the questions. */
  private final class Played(answers: String*) extends AiProvider:
    var asked = Vector.empty[String]
    private var left = answers.toVector
    def name = "Played"
    def capabilities = AiProvider.Capabilities(false, Vector.empty)
    def ask(text: String): AiRequest =
      asked :+= text
      val said = left.headOption.getOrElse("")
      left = left.drop(1)
      new AiRequest:
        val result = CompletableFuture.completedFuture(CliResult(0, said, "", false, false))
        def cancel(): Unit = ()

  private def copy(): Path =
    assume(PlatformTools.program("git").nonEmpty)
    val root = Files.createTempDirectory("aivrelon-swarm-agents").toRealPath()
    git(root, "init", "-b", "main")
    Files.createDirectories(root.resolve("src"))
    Files.writeString(root.resolve("src/a.txt"), "a\n")
    Files.writeString(root.resolve("src/b.txt"), "b\n")
    root

  private def brief(root: Path, role: Role, files: Vector[String]) =
    Brief(
      "feat",
      Subtask("s", "Do it", role, Vector("AC-1.1"), files, Vector.empty),
      Vector("AC-1.1" -> "a says done"),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      root
    )

  // spec: aivrelon-183/AC-2.1
  test("an explorer answers with facts and its source; an implementer changes only its files, told once why") {
    val root = copy()
    val explorer = Played(
      """{"facts": [{"text": "a.txt has one line", "source": "src/a.txt:1"}], "changes": [{"file": "src/a.txt", "content": "x"}]}"""
    )
    val found = SwarmAgents.Assistant(() => Some(explorer)).work(
      brief(root, Role.Explorer, Vector.empty),
      () => false
    ).toOption.get
    assertEquals(found.facts.map(f => (f.text, f.source)), Vector(("a.txt has one line", "src/a.txt:1")))
    assertEquals(Files.readString(root.resolve("src/a.txt")), "a\n", "an explorer's changes are never taken")
    assert(explorer.asked.head.contains("You are the explorer of a swarm. You read, and you change nothing."))
    assert(found.tokens > 0)

    val implementer = Played(
      """{"title": "both", "changes": [{"file": "src/a.txt", "content": "a done\n"}, {"file": "src/b.txt", "content": "b?\n"}]}""",
      """{"title": "a only", "changes": [{"file": "src/a.txt", "content": "a done\n"}], "facts": [{"text": "a is done", "source": "src/a.txt:1"}]}"""
    )
    val made = SwarmAgents.Assistant(() => Some(implementer)).work(
      brief(root, Role.Implementer, Vector("src/a.txt")),
      () => false
    ).toOption.get
    assertEquals(made.words, "a only")
    assertEquals(made.facts.map(_.text), Vector("a is done"))
    assertEquals(Files.readString(root.resolve("src/a.txt")), "a done\n")
    assertEquals(Files.readString(root.resolve("src/b.txt")), "b\n")
    assert(
      implementer.asked(1).contains("You may not change these: src/b.txt is not one of the files of s"),
      implementer.asked(1)
    )
    assert(implementer.asked.head.contains("Your subtask s (implementer): Do it"))
  }

  // spec: aivrelon-183/AC-2.1
  test("a reviewer reports findings with a criterion, a file and a way to reproduce; the coordinator's tokens count") {
    val root = copy()
    val reviewer = Played(
      """{"findings": [{"criterion": "AC-1.1", "file": "src/a.txt", "reproduce": "cat src/a.txt shows a", "problem": "not done"},
        |{"criterion": "AC-1.1", "file": "src/a.txt", "reproduce": "", "problem": "no way to see it"}]}""".stripMargin
    )
    val report = SwarmAgents.Assistant(() => Some(reviewer)).work(
      brief(root, Role.Reviewer, Vector.empty),
      () => false
    ).toOption.get
    assertEquals(report.findings.map(f => (f.criterion, f.file)), Vector(("feat/AC-1.1", "src/a.txt")))
    assert(report.words.contains("1 without a criterion, file or reproduction"), report.words)
    val coordinator = SwarmAgents.coordinator(() => Some(Played("""{"subtasks": []}""")))
    assertEquals(coordinator("split this").map(_._1), Right("""{"subtasks": []}"""))
    assert(coordinator("x").map(_._2).exists(_ > 0))
    assert(SwarmAgents.coordinator(() => None)("x").isLeft)
    assert(SwarmAgents.write(root, Vector("../out.txt" -> Some("x"))).isLeft, "never outside the copy")
  }
