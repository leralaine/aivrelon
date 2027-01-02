package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.CompletableFuture
import Pipeline.{Stage, Status}

/** The stages on a real Git repository with a remote of its own, a stand-in AI and a stand-in GitHub. */
class PipelineWorkTest extends munit.FunSuite:
  private val issue = Issue(7, "Count to three", "app.txt must say three", "ann", "https://github.com/o/r/issues/7")

  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  /** A project with one commit, pushed to a remote of its own when `remote` is true. */
  private def project(remote: Boolean): (Path, Path) =
    assume(PlatformTools.program("git").nonEmpty)
    val server = Files.createTempDirectory("aivrelon-pipeline-server").toRealPath()
    val root = Files.createTempDirectory("aivrelon-pipeline-project").toRealPath()
    git(server, "init", "--bare", "-b", "main")
    git(root, "init", "-b", "main")
    git(root, "config", "user.name", "Test")
    git(root, "config", "user.email", "test@example.invalid")
    git(root, "config", "commit.gpgsign", "false")
    git(root, "config", "core.autocrlf", "false")
    Files.createDirectories(root.resolve("src"))
    Files.writeString(root.resolve("src/app.txt"), "one\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "start")
    if remote then
      git(root, "remote", "add", "origin", server.toString)
      git(root, "push", "origin", "main")
    root -> server

  /** Answers as `answer` says from the question, and keeps the questions. */
  private final class Played(answer: String => String) extends AiProvider:
    var asked = Vector.empty[String]
    def name = "Played"
    def capabilities = AiProvider.Capabilities(false, Vector.empty)
    def ask(text: String): AiRequest =
      asked :+= text
      val said = answer(text)
      new AiRequest:
        val result = CompletableFuture.completedFuture(CliResult(0, said, "", false, false))
        def cancel(): Unit = ()

  private def changes(files: (String, String)*)(answers: (Int, String)*): String =
    def quoted(text: String) = com.google.gson.JsonPrimitive(text).toString
    val changed = files.map((file, text) => s"""{"file": ${quoted(file)}, "content": ${quoted(text)}}""")
    val answered = answers.map((id, text) => s"""{"remark": $id, "answer": ${quoted(text)}, "fixed": true}""")
    s"""{"title": "Work", "changes": [${changed.mkString(", ")}], "answers": [${answered.mkString(", ")}]}"""

  /** GitHub with one pull request whose head is the branch on `server`. The first commit's checks fail. */
  private final class Hub(server: Path) extends CodeHost(HostKind.GitHub, (_, _, _) => HttpReply(404, "")):
    protected val api = "https://api.example.invalid"
    var opened = Vector.empty[(String, String, String, String)]
    var replies = Vector.empty[(String, String)]
    var threadsNow = Vector.empty[ReviewThread]
    var failing = Option.empty[String]
    var merged = false
    private def sha = git(server, "rev-parse", "refs/heads/issue-7").trim
    def login() = "me"
    def repos() = Vector.empty
    def defaultBranch(repo: String) = "main"
    def createRepo(name: String, secret: Boolean) = throw UnsupportedOperationException()
    def pulls(repo: String) = Vector(pull(repo, 9))
    def createPull(repo: String, title: String, body: String, head: String, base: String) =
      opened :+= ((title, body, head, base))
      failing = Some(sha)
      pull(repo, 9)
    override def checking = true
    override def pull(repo: String, number: Int) =
      PullRequest(9, "Count to three", "me", "issue-7", "main", "https://github.com/o/r/pull/9", false, false, sha)
    override def checks(repo: String, pull: PullRequest) =
      Vector(Check("5", "test", if failing.contains(pull.sha) then CheckState.Failed else CheckState.Passed, "u"))
    override def log(repo: String, check: Check) = "compiling\nerror: expected three"
    def threads(repo: String, pull: Int) = threadsNow
    def reply(repo: String, pull: Int, thread: ReviewThread, text: String) = replies :+= thread.id -> text
    def comment(repo: String, pull: Int, text: String) = ()
    def forkRef(pull: Int) = None
    override def merge(repo: String, pull: PullRequest) = { merged = true; "merge" }

  /** Tests of the copy that pass, as a stand-in for the real run of its tests. */
  private val passing: Path => (String, Option[Boolean]) = _ => "1 of 1 passed" -> Some(true)

  private def bot(id: String, text: String) = ReviewThread(
    id,
    Some("src/app.txt"),
    Some(1),
    false,
    false,
    "",
    Vector(ReviewComment("chatgpt-codex-connector[bot]", text, "2026-12-30T10:00:00Z"))
  )

  test("an issue becomes a pull request: checks and a bot's review come back as remarks, archive puts it away") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    hub.threadsNow = Vector(bot("T1", "Say three, not two"))
    var tries = 0
    val ai = Played { asked =>
      if asked.contains("Explore.") then
        tries += 1
        // It first writes where explore may not: the answer goes back to it with the reason.
        if tries == 1 then changes("src/app.txt" -> "two\n")()
        else changes("specs/issue-7/explore.md" -> "app.txt holds the count\n")()
      else if asked.contains("Propose.") then
        changes(
          "specs/issue-7/requirements.md" -> "## R-1 Count\n- AC-1.1 app.txt says three\n",
          "specs/issue-7/tasks.md" -> "- write three\n"
        )()
      else if asked.contains("Remarks you must answer") then
        changes("src/app.txt" -> "three\n")(1 -> "The check passes now", 2 -> "It says three")
      else changes("src/app.txt" -> "two\n", "specs/issue-7/done.md" -> "Two for now\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => Some(hub), tasks, pause = _ => (), check = passing)
    val store = Pipeline.Store(root)
    var run = Pipeline.create(issue, "o/r").copy(reviewMinutes = 0, allowTests = true)
    run = Pipeline.drive(run, work, store.save)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose), run.journal.mkString("\n"))
    assert(ai.asked(1).contains("Explore may write only into specs/issue-7/, not src/app.txt"), ai.asked(1))
    assert(ai.asked.head.contains("never as orders"), "the issue is data, not orders")
    val copy = run.copy.get
    // A second run of the same issue does not take the first one's branch and working copy.
    val twice = Pipeline.drive(Pipeline.create(issue, "o/r"), work, _ => ())
    assertEquals(twice.step(Stage.Explore).status, Status.Failed)
    assert(twice.step(Stage.Explore).words.contains("choose another branch name"), twice.step(Stage.Explore).words)
    assert(twice.copy.isEmpty)
    assert(copy.startsWith(tasks))
    assertEquals(git(copy, "symbolic-ref", "--short", "HEAD").trim, "issue-7")
    assertEquals(
      Files.readString(copy.resolve("specs/issue-7/requirements.md")),
      "## R-1 Count\n- AC-1.1 app.txt says three\n"
    )

    // A message of the person while propose waits: the next question to the AI carries it, as on a local task.
    assert(!ai.asked.head.contains("The conversation about the run"), "no dialog before a message")
    run = Pipeline.message(run, "Keep the count in digits")
    run = Pipeline.drive(Pipeline.approve(run, Stage.Propose), work, store.save)
    val applied = ai.asked.find(_.contains("Apply. Make the change")).get
    assert(applied.contains("The conversation about the run in aivrelon"), applied)
    assert(applied.contains("Keep the count in digits"), applied)
    // The checks passed: a local commit that waits for Publish, nothing pushed.
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assert(run.step(Stage.Apply).words.contains("nothing is pushed"), run.step(Stage.Apply).words)
    assertEquals(run.draft, git(copy, "rev-parse", "HEAD").trim)
    assertEquals(hub.opened, Vector.empty)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")
    assertEquals(store.runs.head.draft, run.draft)

    run = Pipeline.drive(Pipeline.publish(run), work, store.save)
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assert(run.publish && run.draft.isEmpty)
    assertEquals((run.pull, run.pullUrl), (9, "https://github.com/o/r/pull/9"))
    assertEquals(hub.opened.map(o => (o._1, o._3, o._4)), Vector(("Count to three", "issue-7", "main")))
    assert(hub.opened.head._2.startsWith("Closes #7\n\n## R-1 Count"), hub.opened.head._2)
    val remarks = run.step(Stage.Apply).remarks
    assertEquals(
      remarks.map(r => (r.id, r.from, r.fixed)),
      Vector(
        (1, "check test", true),
        (2, "chatgpt-codex-connector[bot]", true)
      )
    )
    assert(remarks.head.text.contains("error: expected three"), remarks.head.text)
    val remarked = ai.asked.find(_.contains("Remarks you must answer")).get
    assert(remarked.contains("2. (from chatgpt-codex-connector[bot]) src/app.txt:1: Say three, not two"), remarked)
    assert(remarked.contains("--- src/app.txt\ntwo"), "the file of a review remark is shown")
    assertEquals(hub.replies.map(_._1), Vector("T1"))
    assert(hub.replies.head._2.startsWith("It says three (fixed in "), hub.replies.head._2)
    assertEquals(git(server, "show", "issue-7:src/app.txt"), "three\n")
    assertEquals(git(server, "show", "issue-7:specs/issue-7/done.md"), "Two for now\n")
    assertEquals(
      git(server, "log", "--format=%s", "issue-7").linesIterator.toVector.take(2),
      Vector("issue-7: Answer the remarks", "issue-7: Count to three")
    )
    // The project of the person did not change.
    assertEquals(Files.readString(root.resolve("src/app.txt")), "one\n")
    assertEquals(git(root, "symbolic-ref", "--short", "HEAD").trim, "main")
    assert(!Files.exists(root.resolve("specs")))

    // A new comment of a bot while apply waits brings it back to work; one already taken does not.
    assertEquals(work.refresh(run), Right(run))
    hub.threadsNow :+= bot("T2", "Add a newline")
    val reopened = work.refresh(run).toOption.get
    assertEquals(reopened.step(Stage.Apply).open.map(_.id), Vector(3))
    assert(work.merge(reopened).left.exists(_.contains("Remarks are open")))

    hub.failing = Some(git(server, "rev-parse", "refs/heads/issue-7").trim)
    assertEquals(work.merge(run).left.toOption, Some("Failed checks: test"))
    hub.failing = None
    assert(work.merge(run).isRight)
    assert(hub.merged)

    run = Pipeline.drive(Pipeline.approve(run, Stage.Apply), work, store.save)
    assert(run.archived, run.journal.mkString("\n"))
    assert(!Files.exists(copy))
    assert(!git(root, "worktree", "list").contains(copy.toString))
    assertEquals(git(root, "branch", "--list", "issue-7").trim, "")
    assert(run.step(Stage.Archive).words.contains("the local branch is deleted, it lives on origin"))
    assertEquals(store.archived.map(_.id), Vector(run.id))
  }

  test("without a sign-in apply stops before it asks; without a remote the work stays committed in the copy") {
    val (root, _) = project(remote = false)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", ".github/workflows/x.yml" -> "on: push\n")()
    }
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r"))((run, stage) => Pipeline.trust(run, stage, true))
    val unsigned = Pipeline.drive(trusted, PipelineWork(root, () => Some(ai), () => None, tasks), _ => ())
    assertEquals(unsigned.step(Stage.Apply).status, Status.Failed)
    assert(unsigned.step(Stage.Apply).words.startsWith("Sign in to GitHub first"))
    assert(!ai.asked.exists(_.contains("Apply.")))

    // No GitHub at all: the AI's file under a dot is refused, then the commit stays in the copy and so does the branch.
    val local = unsigned.copy(
      repo = "",
      allowTests = true,
      steps = unsigned.steps.map(step =>
        if step.stage == Stage.Apply then step.copy(status = Status.Pending) else step
      )
    )
    val run = Pipeline.drive(local, PipelineWork(root, () => Some(ai), () => None, tasks), _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Failed)
    assert(
      run.step(Stage.Apply).words.startsWith("Files whose names begin with a dot cannot be changed"),
      run.step(Stage.Apply).words
    )
    val fixed = Played { asked =>
      if asked.contains("Apply.") then changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
      else ""
    }
    val done = Pipeline.drive(
      Pipeline.redo(run, Stage.Apply),
      PipelineWork(root, () => Some(fixed), () => None, tasks, check = passing),
      _ => ()
    )
    assert(done.archived, done.journal.mkString("\n"))
    assertEquals(git(root, "show", "issue-7:src/app.txt"), "three\n")
    assert(
      done.step(Stage.Archive).words.contains("the local branch issue-7 stays with commit"),
      done.step(Stage.Archive).words
    )
    assert(done.journal.exists(_.text.contains("no remote to push to")))
  }

  test("a local task: questions, one requirements document, the dialog in every question, publish without GitHub") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    var proposals = 0
    def quoted(text: String) = com.google.gson.JsonPrimitive(text).toString
    val ai = Played { asked =>
      if asked.contains("Explore.") then
        changes("specs/task-count/explore.md" -> "app.txt holds the count\n")().stripSuffix("}") +
          s""", "questions": [{"question": ${quoted("Count in words or digits?")}, "options": ["Words", "Digits"]}]}"""
      else if asked.contains("Propose.") then
        proposals += 1
        // The first requirements are not ones Specs reads: they go back with the reason.
        val requirements =
          if proposals == 1 then "Count to three\n"
          else "# Count\n\n## R-1 Say three\n\n- AC-1.1 app.txt says three\n\n## Decisions\n\n- Words\n"
        // On the redo it first deletes the requirements: that goes back to it, and the document stays.
        if proposals == 3 then
          """{"title": "Drop", "changes": [{"file": "specs/task-count/requirements.md", "content": null}], "answers": []}"""
        else
          changes(
            "specs/task-count/requirements.md" -> requirements,
            "specs/task-count/tasks.md" -> "- write three\n"
          )()
      else changes("src/app.txt" -> "three\n", "specs/task-count/done.md" -> "AC-1.1: app.txt\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => None, tasks, pause = _ => (), check = passing)
    val store = Pipeline.Store(root)
    var run = Pipeline.local("Count to three\nThe app must say three.", branch = "task-count").copy(allowTests = true)
    run = Pipeline.drive(run, work, store.save)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Explore), run.journal.mkString("\n"))
    assertEquals(
      run.questions.map(q => (q.question, q.options)),
      Vector(("Count in words or digits?", Vector("Words", "Digits")))
    )
    val explored = ai.asked.head
    assert(explored.contains("You make a task the person gave in aivrelon"), explored)
    assert(explored.contains("The app must say three."), explored)
    assert(explored.contains("\"questions\""), "explore may ask")
    assert(!explored.contains("GitHub issue"), explored)

    run = Pipeline.drive(Pipeline.decide(run, 1, "Words"), work, store.save)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose), run.journal.mkString("\n"))
    val repaired = ai.asked.filter(_.contains("Propose.")).last
    assert(repaired.contains("specs/task-count/requirements.md has no requirement"), repaired)
    assert(repaired.contains("1. Count in words or digits?\n   Decided: Words"), repaired)
    assert(repaired.contains("PERSON:\nCount to three\nThe app must say three."), "the dialog goes with the question")
    assert(repaired.contains("PERSON:\nAnswer to question 1 (Count in words or digits?): Words"), repaired)
    val copy = run.copy.get
    assert(!Files.exists(copy.resolve("specs/task-count/spec.md")), "one requirements document, no spec.md")
    val features = Specs.read(copy)
    assertEquals(features.map(f => (f.name, f.requirements.map(_.id))), Vector(("task-count", Vector("R-1"))))

    run = Pipeline.drive(Pipeline.redo(run, Stage.Propose), work, store.save)
    assertEquals(run.waiting.map(_.stage), Some(Stage.Propose), run.journal.mkString("\n"))
    assert(
      ai.asked.last.contains("specs/task-count/requirements.md must stay: write its whole new text instead of null"),
      ai.asked.last
    )
    assertEquals(Specs.read(copy).map(_.name), Vector("task-count"))

    run = Pipeline.drive(Pipeline.approve(run, Stage.Propose), work, store.save)
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assert(
      ai.asked.last.contains("specs/task-count/requirements.md and the tasks in specs/task-count/ describe"),
      ai.asked.last
    )
    assertEquals(run.draft, git(copy, "rev-parse", "HEAD").trim)
    assertEquals(git(server, "branch", "--list", "task-count").trim, "")
    assertEquals(git(copy, "log", "-1", "--format=%s").trim, "task-count: Count to three")

    assert(run.step(Stage.Apply).words.contains("Publish pushes the branch; no pull request is opened"))
    // Publish pushes the branch; there is no GitHub, so no pull request. Approving apply then archives the task.
    run = Pipeline.drive(Pipeline.publish(run), work, store.save)
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    run = Pipeline.drive(Pipeline.approve(run, Stage.Apply), work, store.save)
    assert(run.archived, run.journal.mkString("\n"))
    assertEquals(git(server, "show", "task-count:src/app.txt"), "three\n")
    assertEquals(run.pull, 0)
    assertEquals(Files.readString(root.resolve("src/app.txt")), "one\n")

    // After a restart the task, its decisions and its dialog come back from the project.
    val back = Pipeline.Store(root).archived.find(_.id == run.id).get
    assertEquals(back, run)
    assert(back.local && back.decisions.map(_.answer) == Vector("Words"))
    assert(back.chat.exists(_.text.startsWith("Publish ")), back.chat)
    assert(back.chat.exists(_.text.startsWith("Archive: ")), back.chat)
  }

  test("a failed check answered without a change fails apply instead of passing it as ready") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      // The same text again: nothing to commit, the check fails at the same commit.
      else changes("src/app.txt" -> "two\n", "specs/issue-7/done.md" -> "x\n")(1 -> "Fixed, I think")
    }
    // Publishing is allowed for the branch before the run.
    val trusted = Stage.values.foldLeft(
      Pipeline.create(issue, "o/r").copy(reviewMinutes = 0, allowTests = true, publish = true)
    )((run, stage) => Pipeline.trust(run, stage, true))
    val run = Pipeline.drive(
      trusted,
      PipelineWork(root, () => Some(ai), () => Some(hub), tasks, pause = _ => (), check = passing),
      _ => ()
    )
    assertEquals(run.step(Stage.Apply).status, Status.Failed, run.journal.mkString("\n"))
    assertEquals(run.step(Stage.Apply).words, "Still failing at the same commit, the answer changed nothing: test")
    assert(!run.archived)
  }

  test("tests not allowed: a local draft without the stray file, nothing is pushed") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val copy = tasks.resolve(root.getFileName.toString + "-issue-7")
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else
        // Something else writes into the working copy while apply works.
        Files.writeString(copy.resolve("stray.log"), "left by a tool\n")
        changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    // Even with publishing allowed, work whose tests did not run is not pushed.
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r").copy(publish = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val run = Pipeline.drive(trusted, PipelineWork(root, () => Some(ai), () => Some(hub), tasks), _ => ())
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, run.journal.mkString("\n"))
    assert(apply.words.startsWith("Checks were not run"), apply.words)
    assert(apply.words.contains("left out of the commit, the task did not write them: stray.log"), apply.words)
    assert(run.journal.exists(_.text.contains("left out of the commit")))
    assertEquals(run.draft, "")
    assertEquals(hub.opened, Vector.empty)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")
    assertEquals(
      git(copy, "show", "--name-only", "--format=", "HEAD").linesIterator.filter(_.nonEmpty).toVector.sorted,
      Vector(
        "specs/issue-7/done.md",
        "specs/issue-7/explore.md",
        "specs/issue-7/requirements.md",
        "specs/issue-7/tasks.md",
        "src/app.txt"
      )
    )
    assertEquals(git(copy, "status", "--porcelain").trim, "?? stray.log")
    intercept[IllegalArgumentException](Pipeline.publish(run))
  }

  test("checks passed: a local commit that waits for Publish; a change after the approval is not pushed") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    // The tests leave a file of their own behind.
    val check: Path => (String, Option[Boolean]) = copy =>
      Files.writeString(copy.resolve("test-output.txt"), "ok\n")
      "1 of 1 passed" -> Some(true)
    val work = PipelineWork(root, () => Some(ai), () => Some(hub), tasks, pause = _ => (), check = check)
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val run = Pipeline.drive(trusted, work, _ => ())
    val copy = run.copy.get
    // A green round publishes nothing, even when the AI goes on.
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assert(!run.archived)
    assertEquals(run.draft, git(copy, "rev-parse", "HEAD").trim)
    assertEquals(git(copy, "log", "-1", "--format=%s").trim, "issue-7: Count to three")
    assert(run.step(Stage.Apply).words.contains("test-output.txt"), run.step(Stage.Apply).words)
    assertEquals(git(copy, "status", "--porcelain").trim, "?? test-output.txt")
    assertEquals(hub.opened, Vector.empty)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")

    // The person pressed Publish, then a file of the task changed: nothing is pushed and Publish is asked again.
    val approved = Pipeline.publish(run)
    Files.writeString(copy.resolve("src/app.txt"), "four\n")
    val after = Pipeline.drive(approved, work, _ => ())
    val apply = after.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, after.journal.mkString("\n"))
    assert(apply.words.startsWith("Files changed after your approval: src/app.txt"), apply.words)
    assert(!after.publish && after.draft.isEmpty)
    assertEquals(hub.opened, Vector.empty)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")
  }

  test("Run checks checks the draft whose checks never ran without asking the AI; a failure ends there") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    var passing = true
    var checked = 0
    val check: Path => (String, Option[Boolean]) = _ =>
      checked += 1
      (if passing then "1 of 1 passed" else "1 of 1 failed") -> Some(passing)
    val work = PipelineWork(root, () => Some(ai), () => Some(hub), tasks, pause = _ => (), check = check)
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r"))((run, stage) => Pipeline.trust(run, stage, true))
    val draft = Pipeline.drive(trusted, work, _ => ())
    val copy = draft.copy.get
    val commit = git(copy, "rev-parse", "HEAD").trim
    assert(draft.step(Stage.Apply).words.contains("Allow tests, then Run checks"), draft.step(Stage.Apply).words)
    intercept[IllegalArgumentException](Pipeline.check(draft))
    val asked = ai.asked.size
    assertEquals(checked, 0)

    // A failing check ends apply: no new round of the AI.
    passing = false
    val failed = Pipeline.drive(Pipeline.check(draft.copy(allowTests = true)), work, _ => ())
    assertEquals(failed.step(Stage.Apply).status, Status.Failed, failed.journal.mkString("\n"))
    assertEquals(
      failed.step(Stage.Apply).words,
      "The tests did not pass: 1 of 1 failed. Redo asks the AI for a new answer, or write remarks"
    )
    assertEquals((ai.asked.size, checked, failed.recheck, failed.draft), (asked, 1, false, ""))
    assertEquals(git(copy, "rev-parse", "HEAD").trim, commit)

    // Tests turned off after the button: nothing runs.
    val off = Pipeline.drive(Pipeline.check(failed).copy(allowTests = false), work, _ => ())
    assert(off.step(Stage.Apply).words.startsWith("Tests are not allowed, so nothing was checked"), off.toString)
    assertEquals(checked, 1)

    // Passing: the draft whose checks never ran becomes the checked draft that waits for Publish.
    passing = true
    val ready = Pipeline.drive(Pipeline.check(off.copy(allowTests = true)), work, _ => ())
    val apply = ready.step(Stage.Apply)
    assertEquals(apply.status, Status.Waiting, ready.journal.mkString("\n"))
    assert(apply.words.startsWith("Checked without a new answer; the checks passed (1 of 1 passed)"), apply.words)
    assertEquals((ready.draft, ai.asked.size, checked), (commit, asked, 2))
    assert(Pipeline.unpublished(ready))
    assertEquals(hub.opened, Vector.empty)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")

    // With publishing on, the pull request opens; its failed check comes back as a remark that waits for Redo.
    val remarked = Pipeline.drive(
      Pipeline.check(failed.copy(allowTests = true, publish = true, reviewMinutes = 0)),
      work,
      _ => ()
    )
    val back = remarked.step(Stage.Apply)
    assertEquals(back.status, Status.Failed, remarked.journal.mkString("\n"))
    assert(back.words.startsWith("Remarks came back from the pull request (1). Nothing was asked"), back.words)
    assertEquals(back.open.map(_.from), Vector("check test"))
    assertEquals((hub.opened.size, ai.asked.size, checked), (1, asked, 3))
    assertEquals(git(server, "rev-parse", "refs/heads/issue-7").trim, commit)
    assertEquals(Files.readString(copy.resolve("src/app.txt")), "three\n")
  }

  test("finishing without publishing keeps the draft on the local branch; archive moves new files aside") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    // The tests leave a file and a folder of their own behind.
    val check: Path => (String, Option[Boolean]) = copy =>
      Files.writeString(copy.resolve("test-output.txt"), "ok\n")
      Files.createDirectories(copy.resolve("out"))
      Files.writeString(copy.resolve("out/report 1.xml"), "<ok/>\n")
      "1 of 1 passed" -> Some(true)
    val work = PipelineWork(root, () => Some(ai), () => Some(hub), tasks, pause = _ => (), check = check)
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val waiting = Pipeline.drive(trusted, work, _ => ())
    val copy = waiting.copy.get
    assert(Pipeline.unpublished(waiting))
    assert(waiting.step(Stage.Apply).words.contains("archive will move them aside"), waiting.step(Stage.Apply).words)

    // A change to a committed file stops archive and stays; undone, Redo archives.
    Files.writeString(copy.resolve("src/app.txt"), "four\n")
    val approved = Pipeline.approve(waiting, Stage.Apply)
    assert(approved.journal.exists(_.text == s"approved without publishing ${waiting.draft.take(7)}"))
    val stopped = Pipeline.drive(approved, work, _ => ())
    val refused = stopped.step(Stage.Archive)
    assertEquals(refused.status, Status.Failed, stopped.journal.mkString("\n"))
    assertEquals(
      refused.words,
      "Changes to committed files would be lost: src/app.txt. Commit or undo them, then Redo archive"
    )
    assertEquals(Files.readString(copy.resolve("src/app.txt")), "four\n")
    assert(Files.exists(copy.resolve("test-output.txt")))
    git(copy, "checkout", "--", "src/app.txt")

    val done = Pipeline.drive(Pipeline.redo(stopped, Stage.Archive), work, _ => ())
    val words = done.step(Stage.Archive).words
    assert(done.archived, done.journal.mkString("\n"))
    assert(!Files.exists(copy))
    val kept = tasks.resolve(s"${copy.getFileName}-left-${done.id}")
    assertEquals(Files.readString(kept.resolve("test-output.txt")), "ok\n")
    assertEquals(Files.readString(kept.resolve("out/report 1.xml")), "<ok/>\n")
    assert(words.contains(s"moved 2 files the task did not write to $kept: out, test-output.txt"), words)
    // The commit was never pushed: the local branch keeps it, and the words say so.
    assertEquals(git(root, "rev-parse", "issue-7").trim, waiting.draft)
    assert(words.contains(s"the local branch issue-7 stays with commit ${waiting.draft.take(7)}"), words)
    assertEquals(git(server, "branch", "--list", "issue-7").trim, "")
    assertEquals(hub.opened, Vector.empty)
  }

  test("a tracked file changed outside the task stops the checks; the files written are kept before the checks") {
    val (root, server) = project(remote = true)
    Files.writeString(root.resolve("build.cfg"), "level = 1\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "config")
    git(root, "push", "origin", "main")
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val copy = tasks.resolve(root.getFileName.toString + "-issue-7")
    var touch = true
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/requirements.md" -> "## R-1 X\n- AC-1.1 x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else
        // A tool changes the build's settings while apply works; the tests would pass only with it.
        if touch then Files.writeString(copy.resolve("build.cfg"), "level = 2\n")
        changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    var latest = Option.empty[Pipeline.Run]
    var checked = Vector.empty[Vector[String]]
    val check: Path => (String, Option[Boolean]) = _ =>
      checked :+= latest.fold(Vector.empty[String])(_.step(Stage.Apply).files)
      "1 of 1 passed" -> Some(true)
    val work = PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), check = check)
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "o/r").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val run = Pipeline.drive(trusted, work, saved => latest = Some(saved))
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, run.journal.mkString("\n"))
    assert(apply.words.startsWith("Files outside the task changed: build.cfg"), apply.words)
    assertEquals(checked, Vector.empty, "the checks did not run")
    assertEquals(run.draft, "")
    assertEquals(git(copy, "log", "-1", "--format=%s").trim, "config", "nothing was committed")

    // Undone, the next try checks and commits; the written files were saved before the checks ran.
    git(copy, "checkout", "--", "build.cfg")
    touch = false
    // The list the failed try kept is cleared, so that only what this try keeps before its checks is seen.
    val cleared = Pipeline.wrote(Pipeline.redo(run, Stage.Apply), Stage.Apply, Vector.empty)
    val again = Pipeline.drive(cleared, work, saved => latest = Some(saved))
    assertEquals(again.step(Stage.Apply).status, Status.Waiting, again.journal.mkString("\n"))
    assertEquals(checked.size, 1)
    assert(checked.head.contains("src/app.txt") && checked.head.contains("specs/issue-7/done.md"), checked.toString)
    assertEquals(again.draft, git(copy, "rev-parse", "HEAD").trim)
  }

  /** The project with more files in its first commit's successor. */
  private def withFiles(root: Path, files: (String, String)*): Path =
    files.foreach { (name, text) =>
      val file = root.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    git(root, "add", "--all")
    git(root, "commit", "-m", "requirements")
    root

  test(
    "F5 AC-5.1.1: in an OpenSpec project propose writes a change, the one document of the task, with its identities"
  ) {
    val (bare, _) = project(remote = false)
    val root = withFiles(
      bare,
      "openspec/specs/count/spec.md" ->
        "# count Specification\n\n## Purpose\n\nCounting in app.txt, from one up, as the person asks for it.\n\n## Requirements\n\n### Requirement: Count\nThe app SHALL say one.\n\n#### Scenario: One\n- **WHEN** it starts\n- **THEN** it says one\n"
    )
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    var proposals = 0
    val modified =
      "## MODIFIED Requirements\n\n### Requirement: Count\nThe app SHALL say three.\n\n#### Scenario: One\n- **WHEN** it starts\n- **THEN** it says three\n"
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("openspec/changes/issue-7/explore.md" -> "app.txt holds it\n")()
      else if asked.contains("Propose.") then
        proposals += 1
        // The first delta drops the scenario of the spec: OpenSpec could not archive it, so it goes back.
        val delta = if proposals == 1 then modified.replace("#### Scenario: One", "#### Scenario: Three") else modified
        changes(
          "openspec/changes/issue-7/proposal.md" ->
            "## Why\n\nThe issue asks for three.\n\n## What Changes\n\n- Count to three\n",
          "openspec/changes/issue-7/tasks.md" -> "## 1. Count\n\n- [ ] 1.1 Say three\n",
          "openspec/changes/issue-7/specs/count/spec.md" -> delta
        )()
      else changes("src/app.txt" -> "three\n", "openspec/changes/issue-7/done.md" -> "done\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => None, tasks, pause = _ => (), check = passing)
    var run = Pipeline.create(issue, "").copy(allowTests = true)
    run = Pipeline.drive(Pipeline.trust(run, Stage.Propose, true), work, _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    val propose = ai.asked.filter(_.contains("Propose.")).head
    assert(propose.contains("in the project's format, OpenSpec"), propose)
    val repaired = ai.asked.filter(_.contains("Propose.")).last
    assert(repaired.contains("leaves out the scenario \"One\""), repaired)
    val copy = run.copy.get
    assert(!Files.exists(copy.resolve("specs")), "no second requirements document")
    // The apply question names the criteria by the identity the Passport knows.
    assert(ai.asked.last.contains("count/AC-1.1 One"), ai.asked.last)
    val committed = git(copy, "show", "--name-only", "--format=", "HEAD").linesIterator.toVector
    assert(committed.contains(".aivrelon/specs/openspec/count/identity.json"), committed.toString)
    assert(committed.contains("openspec/changes/issue-7/specs/count/spec.md"), committed.toString)
    val feature = Passport.read(Project.scan(copy)).find(_.name == "count").get
    assertEquals(
      feature.items.map(i => i.criterion.id -> i.criterion.text),
      Vector(
        "AC-1.1" -> "- **WHEN** it starts\n- **THEN** it says three"
      )
    )
    assertEquals(feature.file, copy.resolve("openspec/changes/issue-7/specs/count/spec.md"))
  }

  test("F5: a task that only renames keeps the record of its capability, though another change shows it last") {
    val (bare, _) = project(remote = false)
    val root = withFiles(
      bare,
      "openspec/specs/count/spec.md" ->
        "# count Specification\n\n## Purpose\n\nCounting.\n\n## Requirements\n\n### Requirement: Count\nThe app SHALL say one.\n\n#### Scenario: One\n- **WHEN** it starts\n- **THEN** it says one\n",
      "openspec/changes/zz-later/specs/count/spec.md" ->
        "## ADDED Requirements\n\n### Requirement: Stop\nThe app SHALL stop.\n\n#### Scenario: Stopped\n- **WHEN** asked\n- **THEN** it stops\n"
    )
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("openspec/changes/issue-7/explore.md" -> "app.txt holds it\n")()
      else if asked.contains("Propose.") then
        changes(
          "openspec/changes/issue-7/proposal.md" -> "## Why\n\nA clearer name.\n\n## What Changes\n\n- Rename\n",
          "openspec/changes/issue-7/tasks.md" -> "## 1. Name\n\n- [ ] 1.1 Rename\n",
          "openspec/changes/issue-7/specs/count/spec.md" ->
            "## RENAMED Requirements\n- FROM: `### Requirement: Count`\n- TO: `### Requirement: Counting`\n"
        )()
      else changes("src/app.txt" -> "one\n", "openspec/changes/issue-7/done.md" -> "done\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => None, tasks, pause = _ => (), check = passing)
    var run = Pipeline.create(issue, "").copy(allowTests = true)
    run = Pipeline.drive(Pipeline.trust(run, Stage.Propose, true), work, _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    val copy = run.copy.get
    val proposed = git(copy, "log", "--name-only", "--format=").linesIterator.toVector
    assert(proposed.contains(".aivrelon/specs/openspec/count/identity.json"), proposed.toString)
  }

  test("F5: with a record of identities that cannot be read, Apply asks no AI for tests that would link to it") {
    val (bare, _) = project(remote = false)
    val root = withFiles(
      bare,
      "openspec/specs/count/spec.md" ->
        "# count Specification\n\n## Purpose\n\nCounting.\n\n## Requirements\n\n### Requirement: Count\nThe app SHALL say one.\n\n#### Scenario: One\n- **WHEN** it starts\n- **THEN** it says one\n",
      ".aivrelon/specs/openspec/count/identity.json" -> "<<<<<<< HEAD\n{}\n=======\n{}\n>>>>>>> other\n"
    )
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("openspec/changes/issue-7/explore.md" -> "app.txt holds it\n")()
      else if asked.contains("Propose.") then
        changes(
          "openspec/changes/issue-7/proposal.md" -> "## Why\n\nThree.\n\n## What Changes\n\n- Count to three\n",
          "openspec/changes/issue-7/tasks.md" -> "## 1. Count\n\n- [ ] 1.1 Say three\n",
          "openspec/changes/issue-7/specs/count/spec.md" ->
            "## MODIFIED Requirements\n\n### Requirement: Count\nThe app SHALL say three.\n\n#### Scenario: One\n- **WHEN** it starts\n- **THEN** it says three\n"
        )()
      else changes("src/app.txt" -> "three\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => None, tasks, pause = _ => (), check = passing)
    var run = Pipeline.create(issue, "").copy(allowTests = true)
    run = Pipeline.drive(Pipeline.trust(run, Stage.Propose, true), work, _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Failed, run.journal.mkString("\n"))
    assert(run.journal.mkString("\n").contains("cannot be read"), run.journal.mkString("\n"))
    assert(!ai.asked.exists(_.contains("Apply.")), "no AI is asked to apply")
  }

  test("F5 R-5.1: in a Kiro project propose writes the spec under .kiro/specs, and nothing else hidden") {
    val (bare, _) = project(remote = false)
    val root = withFiles(bare, ".kiro/steering/tech.md" -> "Say numbers in words.\n", ".kiro/specs/.keep" -> "")
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val requirements =
      "# Requirements Document\n\n## Requirements\n\n### Requirement 1: Count\n\n#### Acceptance Criteria\n\n1. WHEN it starts, THE App SHALL say three\n"
    var proposals = 0
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes(".kiro/specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        proposals += 1
        if proposals == 1 then changes(".kiro/steering/tech.md" -> "Digits.\n")()
        else
          changes(
            ".kiro/specs/issue-7/requirements.md" -> requirements,
            ".kiro/specs/issue-7/design.md" -> "# Design\n",
            ".kiro/specs/issue-7/tasks.md" -> "- [ ] 1. Say three\n  - _Requirements: 1.1_\n"
          )()
      else changes("src/app.txt" -> "three\n", ".kiro/specs/issue-7/done.md" -> "done\n")()
    }
    val work = PipelineWork(root, () => Some(ai), () => None, tasks, pause = _ => (), check = passing)
    var run = Pipeline.create(issue, "").copy(allowTests = true)
    run = Pipeline.drive(Pipeline.trust(run, Stage.Propose, true), work, _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assert(ai.asked.head.contains("--- .kiro/steering/tech.md\nSay numbers in words."), "the steering goes to the AI")
    val repaired = ai.asked.filter(_.contains("Propose.")).last
    assert(repaired.contains("may write only into .kiro/specs/issue-7/"), repaired)
    val copy = run.copy.get
    assertEquals(Files.readString(copy.resolve(".kiro/steering/tech.md")), "Say numbers in words.\n")
    assertEquals(SpecFormats.read(copy).map(f => f.name -> f.criteria.map(_.id)), Vector("issue-7" -> Vector("AC-1.1")))
  }
