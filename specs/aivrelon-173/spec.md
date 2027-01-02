# aivrelon-173: Local AI task from a plain message

Problem (P0 item 3 of the AI review of 2027-01-02): the pipeline of Tools → Issue to Pull Request starts only from a
GitHub issue, so a project without GitHub, or a person who just says "Add search to the settings", cannot start it. It
has no place for the person's decisions: the AI cannot ask a question and wait for the answer. Its stages write
`spec.md` and `tasks.md`, while `Specs` and the Feature Passport read `requirements.md`, so a feature has two
descriptions. The dialog about a feature lives only in the assistant's one dialog of the project, not with the feature.

What changes:

- R1. A local task. `Pipeline.local(message)` makes a run from a plain message: its first line is the title, the
  whole message the request; `local` is true, it has no GitHub repository and no issue number (`repo` is empty), and
  its branch is `task-<words of the title>-<four letters of the time>`. It runs the same stages (explore, propose,
  apply, archive) in its own working copy; publishing stays the separate Publish step, which pushes the branch and
  opens no pull request (there is no issue to close). The Flight Recorder names it by its title.
- R2. One requirements document. Propose of a local task writes `specs/<branch>/requirements.md` in the form `Specs`
  reads (`## R-N` with `- AC-N.M` criteria) and `tasks.md`, no `spec.md`; an answer whose requirements `Specs` cannot
  read (none, or criteria with wrong numbers) goes back to the AI with the reason. Apply builds on it.
- R3. Decisions. The AI of a local task may answer with `"questions": [{"question": "...", "options": ["..."]}]`; they
  are kept as open decisions of the run, and while one is open the stage waits (also a trusted one) and cannot be
  approved. `Pipeline.decide` keeps the person's answer with its time; when the last open question of a trusted stage
  that waited only for answers is answered, the stage passes and the run goes on. Every later question to the AI shows
  the decisions.
- R4. The dialog of the task. A run keeps its own dialog (`ChatTurn`s): the request, the AI's words of each stage, its
  questions, the person's answers, remarks, approvals and messages (`Pipeline.message`), and failures. The questions to
  the AI of a local task carry it (newest kept first, within the limits of `ChatHistory`).
- R5. It survives a restart: everything is in the run, which `Pipeline.Store` keeps in the project's
  `.aivrelon/pipelines/<id>.json`; runs saved before this change read as issue runs with an empty dialog.
- R6. Where the person types it: the Issue to Pull Request window gets a "Task" field with Start task (no GitHub sign-in
  needed), questions with an answer field, and the dialog; the assistant panel takes `/task <message>`, which makes
  the task and opens that window on it.

How we check: `PipelineTest` (new tests: a local run, its branch and title; questions make a stage wait and block
approval; answering the last one passes a trusted stage; the dialog; JSON round trip with old files),
`PipelineWorkTest` (new: a local task on a repository without a remote: explore asks a question, propose writes
`requirements.md`, broken requirements go back to the AI, the prompts carry the request, the decisions and the dialog,
apply commits locally; a new `Store` reads it back), `PipelineWindowTest` (new: Start task with a message, answering a
question), `AppAgentChatTest` or a new `AppLocalTaskTest` (`/task` in the assistant makes the task).
`scripts/check.sh PipelineTest PipelineWorkTest PipelineWindowTest`, then `scripts/check.sh --all`.
