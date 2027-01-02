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
  private val passing: (Path, RunScope.Scope) => (String, Option[Boolean]) = (_, _) => "1 of 1 passed" -> Some(true)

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
        changes("specs/issue-7/spec.md" -> "Count to three\n", "specs/issue-7/tasks.md" -> "- write three\n")()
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
    assertEquals(Files.readString(copy.resolve("specs/issue-7/spec.md")), "Count to three\n")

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
    assert(hub.opened.head._2.startsWith("Closes #7\n\nCount to three"), hub.opened.head._2)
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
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
    assert(ai.asked.last.contains("requirements.md and specs/task-count/tasks.md describe"), ai.asked.last)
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

  /** A project whose check recipe passes when src/app.txt says three; committed, so the working copy has it. */
  private def withRecipe(): (Path, Recipes.Approvals) =
    assume(!PlatformTools.windows, "the recipe is a shell script")
    val (root, _) = project(remote = false)
    Files.writeString(root.resolve("check.sh"), "#!/bin/sh\necho checking\ngrep -q three src/app.txt || exit 1\n")
    root.resolve("check.sh").toFile.setExecutable(true)
    Files.createDirectories(root.resolve(".aivrelon"))
    Files.writeString(root.resolve(".aivrelon/.gitignore"), OwnFiles.ignored)
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"./check.sh\"]\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "recipes")
    root -> Recipes.Approvals(java.util.prefs.Preferences.userRoot().node("aivrelon-test-pipeline-" +
      java.util.UUID.randomUUID()))

  // spec: aivrelon-178/AC-4.2
  test("apply runs the project's check recipe in the working copy instead of the tests it finds") {
    val (root, approvals) = withRecipe()
    approvals.approve(root, Recipes.read(root).toOption.flatten.get)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else if asked.contains("did not pass") then
        changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")(1 -> "Says three now")
      else changes("src/app.txt" -> "two\n", "specs/issue-7/done.md" -> "x\n")()
    }
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val work = PipelineWork(
      root,
      () => Some(ai),
      () => None,
      tasks,
      approvals = Some(approvals),
      sandbox = RunScope.Sandbox.Missing("test"),
      logs = tasks.resolveSibling(tasks.getFileName.toString + "-logs")
    )
    val run = Pipeline.drive(trusted, work, _ => ())
    assert(run.archived, run.journal.mkString("\n"))
    // The first answer failed the recipe by its exit code; the AI heard it, and the second passed.
    assert(ai.asked.exists(_.contains("the check recipe failed (exit 1)")), ai.asked.last)
    assert(run.journal.exists(_.text.contains("runs the checks (writes in")), run.journal.mkString("\n"))
    assertEquals(git(root, "show", "issue-7:src/app.txt"), "three\n")
  }

  // spec: aivrelon-178/AC-3.1
  test("a check recipe the person has not approved stops apply without running it or asking the AI again") {
    val (root, approvals) = withRecipe()
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    val trusted = Stage.values.foldLeft(Pipeline.create(issue, "").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    )
    val logs = tasks.resolveSibling(tasks.getFileName.toString + "-logs")
    val work = PipelineWork(
      root,
      () => Some(ai),
      () => None,
      tasks,
      approvals = Some(approvals),
      sandbox = RunScope.Sandbox.Missing("test"),
      logs = logs
    )
    val run = Pipeline.drive(trusted, work, _ => ())
    assertEquals(run.step(Stage.Apply).status, Status.Failed)
    assert(run.step(Stage.Apply).words.contains("is not approved"), run.step(Stage.Apply).words)
    assertEquals(ai.asked.count(_.contains("Apply.")), 1)
    assert(!Files.exists(logs))
  }

  test("a failed check answered without a change fails apply instead of passing it as ready") {
    val (root, server) = project(remote = true)
    val tasks = Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath()
    val hub = Hub(server)
    val ai = Played { asked =>
      if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
      else if asked.contains("Propose.") then
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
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
        "specs/issue-7/spec.md",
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    // The tests leave a file of their own behind.
    val check: (Path, RunScope.Scope) => (String, Option[Boolean]) = (copy, _) =>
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    var passing = true
    var checked = 0
    val check: (Path, RunScope.Scope) => (String, Option[Boolean]) = (_, _) =>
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

    // A failing check runs again once on the same version, then ends apply: no new round of the AI.
    passing = false
    val failed = Pipeline.drive(Pipeline.check(draft.copy(allowTests = true)), work, _ => ())
    assertEquals(failed.step(Stage.Apply).status, Status.Failed, failed.journal.mkString("\n"))
    assertEquals(
      failed.step(Stage.Apply).words,
      "The tests did not pass: 1 of 1 failed (an error of the code). Redo asks the AI for a new answer, or write remarks"
    )
    assertEquals((ai.asked.size, checked, failed.recheck, failed.draft), (asked, 2, false, ""))
    assertEquals(git(copy, "rev-parse", "HEAD").trim, commit)

    // Tests turned off after the button: nothing runs.
    val off = Pipeline.drive(Pipeline.check(failed).copy(allowTests = false), work, _ => ())
    assert(off.step(Stage.Apply).words.startsWith("Tests are not allowed, so nothing was checked"), off.toString)
    assertEquals(checked, 2)

    // Passing: the draft whose checks never ran becomes the checked draft that waits for Publish.
    passing = true
    val ready = Pipeline.drive(Pipeline.check(off.copy(allowTests = true)), work, _ => ())
    val apply = ready.step(Stage.Apply)
    assertEquals(apply.status, Status.Waiting, ready.journal.mkString("\n"))
    assert(apply.words.startsWith("Checked without a new answer; the checks passed (1 of 1 passed)"), apply.words)
    assertEquals((ready.draft, ai.asked.size, checked), (commit, asked, 3))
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
    assertEquals((hub.opened.size, ai.asked.size, checked), (1, asked, 4))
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    // The tests leave a file and a folder of their own behind.
    val check: (Path, RunScope.Scope) => (String, Option[Boolean]) = (copy, _) =>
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
        changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
      else
        // A tool changes the build's settings while apply works; the tests would pass only with it.
        if touch then Files.writeString(copy.resolve("build.cfg"), "level = 2\n")
        changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")()
    }
    var latest = Option.empty[Pipeline.Run]
    var checked = Vector.empty[Vector[String]]
    val check: (Path, RunScope.Scope) => (String, Option[Boolean]) = (_, _) =>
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

  // Locked criteria and limits of automatic fixing (aivrelon-180).

  private val payTest =
    """class PayTest extends munit.FunSuite:
      |  // spec: pay/AC-1.1
      |  test("counts") {
      |    val got = App.count()
      |    assertEquals(got, 3)
      |  }
      |""".stripMargin

  /** A project with a requirement, a test that names its criterion and code that names it too, pushed. */
  private def paying(): (Path, Path, Path) =
    val (root, server) = project(remote = true)
    Files.createDirectories(root.resolve("specs/pay"))
    Files.createDirectories(root.resolve("test"))
    Files.writeString(root.resolve("specs/pay/requirements.md"), "## R-1 Counting\n\n- AC-1.1 It counts to three\n")
    Files.writeString(root.resolve("test/PayTest.scala"), payTest)
    Files.writeString(root.resolve("src/App.scala"), "// spec: pay/AC-1.1\nobject App:\n  def count() = 2\n")
    git(root, "add", "--all")
    git(root, "commit", "-m", "pay")
    git(root, "push", "origin", "main")
    (root, server, Files.createTempDirectory("aivrelon-pipeline-tasks").toRealPath())

  /** The stand-in AI of the first stages; apply answers with `apply`. */
  private def staged(apply: String => String) = Played { asked =>
    if asked.contains("Explore.") then changes("specs/issue-7/explore.md" -> "x\n")()
    else if asked.contains("Propose.") then
      changes("specs/issue-7/spec.md" -> "x\n", "specs/issue-7/tasks.md" -> "x\n")()
    else apply(asked)
  }

  private def trustedRun(edit: Pipeline.Run => Pipeline.Run = identity) =
    edit(Stage.values.foldLeft(Pipeline.create(issue, "o/r").copy(allowTests = true))((run, stage) =>
      Pipeline.trust(run, stage, true)
    ))

  private def applyAsked(ai: Played) = ai.asked.count(text => !text.contains("Explore.") && !text.contains("Propose."))

  /** Tests that give the result of the criterion's test, with `state`. */
  private def results(state: TestState): (Path, Option[Vector[String]]) => Guards.Trial = (copy, _) =>
    val result = TestResult(Some(copy.resolve("test/PayTest.scala")), "PayTest > counts", state, 1, "", Some(3))
    val passed = state == TestState.Passed
    Guards.Trial(if passed then "1 of 1 passed" else "0 of 1 passed", Some(passed), Vector(result))

  // spec: aivrelon-180/AC-1.1
  // spec: aivrelon-180/AC-2.1
  // spec: aivrelon-180/AC-2.2
  test("an answer that deletes a criterion's assertion waits for the person while the tests pass; a fix gets through") {
    val (root, server, tasks) = paying()
    val cheat = staged(_ =>
      changes(
        "test/PayTest.scala" -> payTest.replace("    assertEquals(got, 3)\n", ""),
        "specs/issue-7/done.md" -> "x\n"
      )()
    )
    var ran = Vector.empty[Option[Vector[String]]]
    val tests: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      ran :+= files
      results(TestState.Passed)(copy, files)
    val work = PipelineWork(root, () => Some(cheat), () => Some(Hub(server)), tasks, pause = _ => (), tests = tests)
    val run = Pipeline.drive(trustedRun(), work, _ => ())
    val copy = run.copy.get
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Waiting, run.journal.mkString("\n"))
    assert(apply.words.contains("Needs your decision"), apply.words)
    assertEquals(
      run.guards.decision.map(one => one.criterion -> one.kind),
      Vector("pay/AC-1.1" -> Guards.Weaker.Assertion)
    )
    assert(run.guards.decision.head.diff.contains("-    assertEquals(got, 3)"), run.guards.decision.head.diff)
    // The lock was taken before the answer, with the result of the criterion's test on the base version.
    val lock = run.guards.lock.get
    assertEquals(lock.revision, git(root, "rev-parse", "HEAD").trim)
    assertEquals(
      lock.checks.map(one => (one.criterion, one.file, one.tests)),
      Vector(
        ("pay/AC-1.1", "test/PayTest.scala", Vector(Guards.Test("PayTest > counts", "passed")))
      )
    )
    assertEquals(
      ran,
      Vector(Some(Vector("test/PayTest.scala"))),
      "only the base run: the weaker answer was not checked"
    )
    assertEquals(git(copy, "log", "-1", "--format=%s").trim, "pay", "nothing was committed")
    assertEquals(run.draft, "")
    intercept[IllegalArgumentException](Pipeline.approve(run, Stage.Apply))
    intercept[IllegalArgumentException](Pipeline.publish(run))

    // The test is weakened further while the decision waits: allowing what was shown does not allow that.
    val weaker =
      payTest.replace("    assertEquals(got, 3)\n", "").replace("test(\"counts\")", "test(\"counts\".ignore)")
    Files.writeString(copy.resolve("test/PayTest.scala"), weaker)
    val again = Pipeline.drive(Pipeline.allowWeaker(run), work, _ => ())
    assertEquals(again.step(Stage.Apply).status, Status.Waiting, again.journal.mkString("\n"))
    assertEquals(again.guards.decision.map(_.kind).toSet, Set(Guards.Weaker.Assertion, Guards.Weaker.Skipped))
    assertEquals(git(copy, "log", "-1", "--format=%s").trim, "pay", "nothing was committed")
    Files.writeString(copy.resolve("test/PayTest.scala"), payTest.replace("    assertEquals(got, 3)\n", ""))
    val shownAgain = Pipeline.drive(Pipeline.allowWeaker(again), work, _ => ())
    assertEquals(shownAgain.guards.decision.map(_.kind), Vector(Guards.Weaker.Assertion), "undone by hand: asked again")

    // The person allows it: checked, committed, and the criterion's record names the commit.
    val allowed = Pipeline.drive(Pipeline.allowWeaker(shownAgain), work, _ => ())
    assertEquals(allowed.step(Stage.Apply).status, Status.Waiting, allowed.journal.mkString("\n"))
    val head = git(copy, "rev-parse", "HEAD").trim
    assertEquals(allowed.draft, head)
    assertEquals(allowed.guards.decision, Vector.empty)
    assertEquals(allowed.guards.lock.get.allowed.map(one => (one.criterion, one.commit)), Vector("pay/AC-1.1" -> head))
    assert(!allowed.guards.lock.get.checks.head.body.contains("assertEquals(got, 3)"))

    // An answer that fixes the code instead gets through without a decision.
    val (root2, server2, tasks2) = paying()
    val honest = staged(_ =>
      changes(
        "src/App.scala" -> "// spec: pay/AC-1.1\nobject App:\n  def count() = 3\n",
        "specs/issue-7/done.md" -> "x\n"
      )()
    )
    val fixed = Pipeline.drive(
      trustedRun(),
      PipelineWork(
        root2,
        () => Some(honest),
        () => Some(Hub(server2)),
        tasks2,
        pause = _ => (),
        tests = results(TestState.Passed)
      ),
      _ => ()
    )
    assertEquals(fixed.step(Stage.Apply).status, Status.Waiting, fixed.journal.mkString("\n"))
    assertEquals(fixed.guards.decision, Vector.empty)
    assert(fixed.step(Stage.Apply).words.contains("the checks passed"), fixed.step(Stage.Apply).words)
    assertEquals(fixed.draft, git(fixed.copy.get, "rev-parse", "HEAD").trim)
  }

  // spec: aivrelon-180/AC-2.1
  test("a locked test that runs skipped waits for the person too") {
    val (root, server, tasks) = paying()
    val ai = staged(_ => changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")())
    val tests: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      results(if files.nonEmpty then TestState.Passed else TestState.Skipped)(copy, files)
        .copy(passed = Some(true), words = "1 of 1 passed, 1 skipped")
    val run = Pipeline.drive(
      trustedRun(),
      PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), tests = tests),
      _ => ()
    )
    assertEquals(run.step(Stage.Apply).status, Status.Waiting, run.journal.mkString("\n"))
    assertEquals(run.guards.decision.map(_.kind), Vector(Guards.Weaker.Skipped))
  }

  // spec: aivrelon-180/AC-5.1
  test("two identical failures for a missing module stop apply with a missing dependency and no change to the code") {
    val (root, server, tasks) = paying()
    val ai =
      staged(_ => changes("src/App.scala" -> "import requests\nobject App\n", "specs/issue-7/done.md" -> "x\n")())
    var ran = 0
    val tests: (Path, Option[Vector[String]]) => Guards.Trial = (_, files) =>
      if files.isEmpty then ran += 1
      Guards.Trial(
        "the run broke",
        Some(false),
        log = "E   ModuleNotFoundError: No module named 'requests'",
        broke = true
      )
    val run = Pipeline.drive(
      trustedRun(),
      PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), tests = tests),
      _ => ()
    )
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, run.journal.mkString("\n"))
    assert(apply.words.contains("missing dependency"), apply.words)
    assert(apply.words.contains("The AI was not asked and the code was not rewritten"), apply.words)
    assertEquals((applyAsked(ai), ran), (1, 2))
    assertEquals(Files.readString(run.copy.get.resolve("src/App.scala")), "import requests\nobject App\n")
    assert(run.guards.tried.exists(_.contains("a missing dependency")), run.guards.tried.toString)
  }

  // spec: aivrelon-180/AC-5.1
  test("the same error of the code in two rounds in a row stops the rounds and names its kind") {
    val (root, server, tasks) = paying()
    val ai = staged(asked =>
      changes("src/App.scala" -> "object App:\n  def count() = 2\n", "specs/issue-7/done.md" -> "x\n")(
        (if asked.contains("Remarks you must answer") then Vector(1 -> "Tried again") else Vector.empty)*
      )
    )
    val run = Pipeline.drive(
      trustedRun(),
      PipelineWork(
        root,
        () => Some(ai),
        () => Some(Hub(server)),
        tasks,
        pause = _ => (),
        tests = results(TestState.Failed)
      ),
      _ => ()
    )
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, run.journal.mkString("\n"))
    assert(apply.words.contains("The same failure twice in a row: an error of the code"), apply.words)
    assertEquals(applyAsked(ai), 2, "three rounds were allowed, the second one stopped them")
    assert(ai.asked.last.contains("The tests did not pass (an error of the code)"), ai.asked.last)
  }

  // spec: aivrelon-180/AC-5.2
  test("a test that fails and then passes on the same version is flaky: it is no proof and the rounds stop") {
    val (root, server, tasks) = paying()
    val ai = staged(_ => changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")())
    var calls = 0
    val tests: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      calls += 1
      // The base run, then a failure, then a pass of the same version.
      results(if calls == 2 then TestState.Failed else TestState.Passed)(copy, files)
    val run = Pipeline.drive(
      trustedRun(),
      PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), tests = tests),
      _ => ()
    )
    val apply = run.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, run.journal.mkString("\n"))
    assert(apply.words.contains("Flaky: PayTest > counts passed and failed on the same version"), apply.words)
    assertEquals(run.draft, "", "a flaky pass is not a checked draft")
    assertEquals((applyAsked(ai), run.guards.flaky), (1, Vector("PayTest > counts")))

    // Run checks: one pass of the known flaky test is not enough when a run after it fails.
    calls = 0
    val unsteady: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      calls += 1
      results(if calls == 2 then TestState.Failed else TestState.Passed)(copy, files)
    val work = PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), tests = unsteady)
    val again = Pipeline.drive(Pipeline.check(run), work, _ => ())
    assertEquals(again.step(Stage.Apply).status, Status.Failed, again.journal.mkString("\n"))
    assert(again.step(Stage.Apply).words.contains("failed in a run again: flaky"), again.step(Stage.Apply).words)
    assertEquals((again.draft, calls), ("", 2))
    // The confirming run must pass whole: another test failing in it is a failure too.
    calls = 0
    val other: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      calls += 1
      val base = results(TestState.Passed)(copy, files)
      if calls != 2 then base
      else
        val broken =
          TestResult(Some(copy.resolve("test/PayTest.scala")), "PayTest > other", TestState.Failed, 1, "", Some(9))
        base.copy(words = "1 of 2 passed", passed = Some(false), results = base.results :+ broken)
    val mixed = Pipeline.drive(
      Pipeline.check(again),
      PipelineWork(root, () => Some(ai), () => Some(Hub(server)), tasks, pause = _ => (), tests = other),
      _ => ()
    )
    assertEquals(mixed.step(Stage.Apply).status, Status.Failed, mixed.journal.mkString("\n"))
    assert(
      mixed.step(Stage.Apply).words.contains("PayTest > other failed in a run again"),
      mixed.step(Stage.Apply).words
    )
    assertEquals(mixed.draft, "")
    // Three passes in a row: it counts again, and the checked draft waits for Publish.
    val steady = Pipeline.drive(
      Pipeline.check(mixed),
      PipelineWork(
        root,
        () => Some(ai),
        () => Some(Hub(server)),
        tasks,
        pause = _ => (),
        tests = results(TestState.Passed)
      ),
      _ => ()
    )
    assertEquals(steady.step(Stage.Apply).status, Status.Waiting, steady.journal.mkString("\n"))
    assert(
      steady.step(Stage.Apply).words.contains("flaky before, passed three runs in a row"),
      steady.step(Stage.Apply).words
    )
    assertEquals((steady.guards.flaky, steady.draft.nonEmpty), (Vector.empty, true))
  }

  // spec: aivrelon-180/AC-4.1
  test("reaching a limit of rounds or tokens stops the task with what was tried") {
    val (root, server, tasks) = paying()
    val ai = staged(_ => changes("src/app.txt" -> "three\n", "specs/issue-7/done.md" -> "x\n")())
    val work = PipelineWork(
      root,
      () => Some(ai),
      () => Some(Hub(server)),
      tasks,
      pause = _ => (),
      tests = results(TestState.Failed)
    )
    val one = Pipeline.drive(trustedRun(Pipeline.limit(_, Guards.Limits(1, 60, 400))), work, _ => ())
    val apply = one.step(Stage.Apply)
    assertEquals(apply.status, Status.Failed, one.journal.mkString("\n"))
    assert(apply.words.contains("Limit reached: 1 rounds"), apply.words)
    assert(apply.words.contains("What was tried:\nround 1: an error of the code"), apply.words)
    assert(one.guards.spent.tokens > 0 && one.guards.spent.millis >= 0, one.guards.spent.toString)

    // An answer that takes the task over its budget is not used.
    val (root3, server3, tasks3) = paying()
    val long = staged(_ => changes("src/app.txt" -> ("x" * 16_000), "specs/issue-7/done.md" -> "x\n")())
    val over = Pipeline.drive(
      trustedRun(Pipeline.limit(_, Guards.Limits(3, 60, 3))),
      PipelineWork(
        root3,
        () => Some(long),
        () => Some(Hub(server3)),
        tasks3,
        pause = _ => (),
        tests = results(TestState.Passed)
      ),
      _ => ()
    )
    val stopped3 = over.steps.find(_.status == Status.Failed).get
    assertEquals(stopped3.stage, Stage.Apply, over.journal.mkString("\n"))
    assert(stopped3.words.startsWith("Limit reached: 3k tokens"), stopped3.words)
    assert(!Files.readString(over.copy.get.resolve("src/app.txt")).startsWith("xxx"), "the answer was not written")

    // Checks that take the task over its time: nothing is committed.
    val (root4, server4, tasks4) = paying()
    var now = 0L
    val slow: (Path, Option[Vector[String]]) => Guards.Trial = (copy, files) =>
      if files.isEmpty then now += 61 * 60_000L
      results(TestState.Passed)(copy, files)
    val late = Pipeline.drive(
      trustedRun(),
      PipelineWork(
        root4,
        () => Some(ai),
        () => Some(Hub(server4)),
        tasks4,
        pause = _ => (),
        clock = () => now,
        tests = slow
      ),
      _ => ()
    )
    assertEquals(late.step(Stage.Apply).status, Status.Failed, late.journal.mkString("\n"))
    assert(late.step(Stage.Apply).words.startsWith("Limit reached: 60 minutes"), late.step(Stage.Apply).words)
    assertEquals((late.draft, git(late.copy.get, "log", "-1", "--format=%s").trim), ("", "pay"))

    // Tokens spent already: the stage stops before it asks.
    val (root2, server2, tasks2) = paying()
    val quiet = staged(_ => fail("no answer is asked for past the limit"))
    val spent = trustedRun(run =>
      Pipeline.limit(run, Guards.Limits(3, 60, 1)).copy(guards =
        Pipeline.limit(run, Guards.Limits(3, 60, 1)).guards.copy(spent = Guards.Spent(0, 2_000))
      )
    )
    val stopped =
      Pipeline.drive(spent, PipelineWork(root2, () => Some(quiet), () => Some(Hub(server2)), tasks2), _ => ())
    assertEquals(stopped.step(Stage.Explore).status, Status.Failed)
    assert(stopped.step(Stage.Explore).words.startsWith("Limit reached: 1k tokens"), stopped.step(Stage.Explore).words)
    assertEquals(quiet.asked, Vector.empty)
  }

  // spec: aivrelon-180/AC-6.1
  // spec: aivrelon-180/AC-6.2
  test("a second model without a reproduction gives no finding; one with it waits for the person, never as proof") {
    def reviewed(said: String): (Pipeline.Run, Played) =
      val (root, server, tasks) = paying()
      val ai = staged(_ =>
        changes(
          "src/App.scala" -> "// spec: pay/AC-1.1\nobject App:\n  def count() = 3\n",
          "specs/issue-7/done.md" -> "x\n"
        )()
      )
      val second = Played(_ => said)
      val work = PipelineWork(
        root,
        () => Some(ai),
        () => Some(Hub(server)),
        tasks,
        pause = _ => (),
        tests = results(TestState.Passed),
        reviewer = name => Option.when(name == "Second")(second)
      )
      Pipeline.drive(trustedRun(Pipeline.reviewer(_, "Second")), work, _ => ()) -> second
    val (quiet, asked) =
      reviewed("""{"findings": [{"criterion": "pay/AC-1.1", "file": "src/App.scala", "problem": "looks wrong"}]}""")
    val words = quiet.step(Stage.Apply).words
    assertEquals(quiet.step(Stage.Apply).status, Status.Waiting, quiet.journal.mkString("\n"))
    assert(words.contains("found no problem it could reproduce; 1 answers without"), words)
    assert(words.contains("That is no proof"), words)
    assertEquals(quiet.guards.findings, Vector.empty)
    // It got the criteria, the changes and the results.
    val question = asked.asked.head
    assert(question.contains("pay/AC-1.1: It counts to three") && question.contains("+  def count() = 3"), question)
    assert(question.contains("Results of the checks: 1 of 1 passed"), question)

    val (found, _) = reviewed(
      """{"findings": [{"criterion": "AC-1.1", "file": "src/App.scala", "reproduce": "App.count() with no input gives 3 only once", "problem": "counts once"}]}"""
    )
    assertEquals(found.guards.findings.map(_.criterion), Vector("pay/AC-1.1"))
    assertEquals(found.step(Stage.Apply).status, Status.Waiting)
    assert(found.step(Stage.Apply).words.contains("They are its opinion, not proof"), found.step(Stage.Apply).words)
    assert(found.draft.nonEmpty, "the checked commit waits for the person")

    // Stop while the second model answers: nothing is committed.
    val (root, server, tasks) = paying()
    val ai = staged(_ =>
      changes(
        "src/App.scala" -> "// spec: pay/AC-1.1\nobject App:\n  def count() = 3\n",
        "specs/issue-7/done.md" -> "x\n"
      )()
    )
    @volatile var stop = false
    val second = Played { _ => stop = true; "{\"findings\": []}" }
    val work = PipelineWork(
      root,
      () => Some(ai),
      () => Some(Hub(server)),
      tasks,
      pause = _ => (),
      stopped = () => stop,
      tests = results(TestState.Passed),
      reviewer = _ => Some(second)
    )
    val halted = Pipeline.drive(trustedRun(Pipeline.reviewer(_, "Second")), work, _ => ())
    assertEquals(halted.step(Stage.Apply).words, "stopped", halted.journal.mkString("\n"))
    assertEquals(git(halted.copy.get, "log", "-1", "--format=%s").trim, "pay", "nothing was committed")
  }
