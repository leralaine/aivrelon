# aivrelon-173: done

What changed:

- `Pipeline.local(message)` makes a local task: a `Run` with `local = true`, no repository, the message as its
  request (first line the title), the branch `task-<words>-<four letters of the time>` and the id `task-<time>`. The
  Flight Recorder names it by its branch (`Run.short`). It runs the usual stages in its own working copy.
- `Run.decisions` (`Pipeline.Decision`: question, stage, options, answer, time). `Pipeline.ask` keeps at most three new
  questions of an answer and never repeats an open one; `finished` makes a stage with an open question wait even when
  it is trusted; `approve` refuses while one is open; `decide` keeps the answer (a changed answer leaves the old one in
  the journal) and passes a trusted explore or propose whose last question it answered; `redo` drops the stage's open
  questions.
- `Run.chat` is the dialog of the run: the request, the AI's words of each stage, questions, answers, remarks,
  approvals, Publish, Run checks, Redo, the person's messages (`Pipeline.message`) and failures. `ChatHistory.transcript`
  is now a function of the object too, and the prompt of a local task carries the last 30 000 characters of the
  dialog (4 000 a message) and the decisions.
- `PipelineWork` for a local task: its own wording of the task (the person's request, not an issue of others), the
  `questions` field in the answer of explore and propose (`PipelineWork.questions`), propose writes
  `requirements.md` and `tasks.md` and no `spec.md`, and requirements that `Specs` cannot read whole go back to the AI
  with the reason (`requirementsProblem`); apply builds on them. The words after a checked commit say that Publish
  only pushes the branch when there is no pull request to open.
- `Pipeline.Store` writes and reads `local`, `decisions` and `chat`; older files read as issue runs without them.
- The Issue to Pull Request window: a Task field with Start task (no GitHub asked), the open questions with a button
  per option and an answer field (Approve is off meanwhile), the dialog and a Send field for a message (off while a
  stage works, so its save cannot drop the message). `PipelineWindow.content(start = …)` and
  `PipelineWindow.startTask` start a task in a new or an open window.
- The assistant takes `/task <message>`: it opens (or brings up) the window of the project and starts the task there.
- `docs/guide.md` describes local tasks.

- After the Codex review: an answer of the AI that deletes a file its stage must write (null content for
  `requirements.md` on a redo of propose) goes back to it with the reason instead of deleting the document.
- After the second Codex review: a run from a GitHub issue also carries the dialog in its prompts once the person
  has sent a message, so a message sent with Send while a stage waits reaches the next question to the AI, as on a
  local task; the issue itself stays data.

Checks that ran:

- `scripts/check.sh PipelineTest PipelineWorkTest PipelineWindowTest AppLocalTaskTest`: passed (new tests: "a local
  task is made from a message…", "a question of the AI makes even a trusted stage wait…", "an untrusted stage with a
  question…", "a local task with its decisions and dialog is saved…", "a local task: questions, one requirements
  document…" on a real Git repository with a remote, "a task from a message: its question waits…", "a task handed to
  an open window…", and `AppLocalTaskTest` for `/task`).
- `scripts/check.sh --all`: passed, 178 suites run, 15 skipped, 298 s, with no other full run on the machine.
- After the first Codex fix, a locked `scripts/check.sh --all` failed only in Java Preferences tests (`ProjectTest`,
  `AppCatalogTest`, `AppRailNamesTest`), which break when other sessions' test processes write preferences at the same
  time; none touches this change. CI on Linux passed on 9db1dc9.
- After the second Codex fix: `scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest AppLocalTaskTest`,
  under the shared lock, passed (9, 16, 6 and 1 tests).
- `scripts/format.sh --test`: clean.

Not checked or not done:

- The aivrelon window was not opened on screen; the window and `/task` are checked by tests only.
- A real AI was not asked: the prompts and the `questions` field are checked with stand-ins.
- A decision does not record which version of `requirements.md` the person saw, and changing a decision after propose
  does not yet mark propose and apply as needing an update (the review's "Needs update" state).
- The project's own assistant dialog (`.aivrelon/chat.json`, aivrelon-166) is not copied into a task started with
  `/task`; the task starts its own dialog.
- A local task opens no pull request on Publish, also in a project on GitHub; the person opens it with Git or the
  Pull Requests tab.
