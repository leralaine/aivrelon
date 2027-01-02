# aivrelon-172: Run checks on the draft without asking the AI

Problem (the judge's verdict on question 4 of the arena of 2027-01-02, approved): tests are not allowed by default, so
most runs end apply with "Checks were not run" and a local draft. The only way on is Redo, which asks the AI for a new
answer; nothing runs the checks on the draft already committed. The same dead end follows "Files outside the task
changed … then redo apply".

What changes:

- A **Run checks** button, shown when apply failed with work in its working copy, enabled only with Allow tests and no
  open remark. `Pipeline.check` puts apply back to Pending with `Run.recheck` (saved, false when missing); Redo and
  remarks clear it.
- Apply with `recheck` never asks the AI: it runs the guard against changed files outside the task, the checks, and
  commits the task's files (or keeps HEAD). Passing goes the usual way (waits with the draft for Publish, pushes when
  publishing was allowed, or no remote). Failing ends apply: "The tests did not pass: …. Redo asks the AI for a new
  answer, or write remarks". Tests turned off in between: nothing runs.
- The words of "Checks were not run" and of the guard name Run checks; `docs/guide.md` describes it.

How we check: `PipelineWorkTest` "Run checks checks the draft whose checks never ran without asking the AI; a failure
ends there", `PipelineTest` "Run checks is for an apply that failed…", `PipelineWindowTest` "Run checks shows…".
`scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest`, then `scripts/check.sh --all`.
