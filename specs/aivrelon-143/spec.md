# aivrelon-143: Issue-to-PR pipeline: stages, approvals and GitHub

Item R3 of [the roadmap](../../docs/roadmap.md). This branch is the pipeline itself (model, work of each stage, GitHub);
the window that draws it is the next branch of R3, built on this one.

## Problem

An agent can already answer a task (`Battle`, the `agent` step of `Workflow`), but turning a GitHub issue into a pull
request still needs a person at every step: make a branch, ask, read the answer, write the spec, run tests, push, open
the pull request, read the bots' review, ask again. Nothing joins these into one run that can be trusted step by step.

## Decisions

- Stages follow spec-driven development, one after another: **explore → propose → apply → archive**.
  - Explore reads the issue and the project and writes `specs/<branch>/explore.md`: the files concerned, how it works
    now, open questions.
  - Propose writes `specs/<branch>/spec.md` (problem, what changes, which tests check it) and `specs/<branch>/tasks.md`
    (the steps). Explore and propose may write only into `specs/<branch>/`.
  - Apply writes the code, the tests and `specs/<branch>/done.md`, runs the tests in the working copy when they are
    allowed, commits, pushes and opens the pull request (`Closes #<issue>`), then waits for its checks and for the
    review of bots. A failed check and an inline review comment of a bot come back into apply as remarks, and apply
    works again, at most three rounds before it stops for the person.
  - Archive comes when the pull request is ready (apply approved): the working copy (a `git worktree`) is removed, the
    local branch is deleted when the remote one has its last commit (the pull request keeps living on GitHub), and the
    run's journal moves to `.aivrelon/pipelines/archive/`.
- Every task runs in its own `git worktree` with its own branch (default `issue-<number>`), under
  `~/.aivrelon/tasks/`, made from the default branch of the remote. The project the person works in is never touched.
- Each stage has a switch: trusted (the AI goes on by itself) or waits for the person. For explore, propose and apply it
  is checked when the stage has done its work; for archive, before it starts. Default: explore trusted, **propose
  waits**, **apply waits** (this is the wait before merge), archive trusted.
- A stage that waits offers:
  1. Approve: go on to the next stage.
  2. Redo: the stage starts again from the beginning; its remarks are dropped.
  3. Remarks: the person writes remarks; the AI must answer every one and say it fixed it. An answer missing, or a
     remark not fixed, goes back to the AI once; if it is still not answered and fixed, the stage fails with the reason,
     and the person decides again. The stage cannot ask for approval while a remark is open.
- Archive that waits has only Approve (there is nothing to redo in putting away); archive that failed, for example
  over a file left in the working copy, can be tried again with Redo.
- A run owns its branch and working copy: a branch or folder that is already there (another run of the same issue,
  the person's own branch) is refused, and a name of its own is asked for.
- A failed check that was answered but fails again at the same commit (the answer changed nothing) fails apply.
- Merging stays a person's decision: the pipeline never merges by itself. `Pipeline.merge` is offered only on the
  person's word and only when `Check.blocker` finds nothing against it and no remark is open.
- Bots' review: inline review threads whose first comment is by a bot (a login that ends with `[bot]`, or `Copilot`)
  and that were not seen before become remarks of apply, while apply works and while it waits for approval. The AI's
  answer is posted as a reply in that thread.
- The AI is asked as in Battle: through `AiProvider`, without tools; it may ask to read files twice and repair a broken
  answer once; it answers with whole files in JSON. Its changes go into the working copy through `ChangeSets`, which
  refuses paths outside it and files whose name starts with a dot, so `.github/workflows` cannot be changed by an
  issue's text.
- The code apply writes is pushed, so the checks of the repository run it before a person reads it (that is how they
  and the bots can review it). Start a pipeline only for an issue whose text you trust; the issue's author is kept in
  the run and shown.
- Nothing a person typed or the AI answered goes into the Flight Recorder; only stage names and results do. The run's
  own journal (`.aivrelon/pipelines/<id>.json`, ignored by Git) keeps the remarks and answers.

## What changes

- `src/forge/Pipeline.scala`: the model (stages, switches, remarks, journal), the transitions (`approve`, `redo`,
  `remark`, `review`), the driver that runs stages until one waits, fails or the run is stopped, saving and loading runs.
- `src/forge/PipelineWork.scala`: what each stage does: worktree, prompts and answers of the AI, tests, commit, push,
  pull request, checks and bots' remarks, archive, merge.
- `src/forge/CodeHost.scala`: open issues and one issue with its comments (GitHub).

## How we check

- `PipelineTest`: default switches; a trusted stage goes on and an untrusted one waits; Approve, Redo and Remarks; a
  remark left unanswered or not fixed fails the stage; bots' remarks reopen apply; archive needs apply approved; merge
  is refused with an open remark or a failed check; a run is saved and read back.
- `PipelineWorkTest`: on a real Git repository with a bare remote and a stand-in AI and GitHub: explore and propose
  write only into `specs/<branch>/`, apply commits, pushes and opens the pull request, a failed check and a bot's
  comment come back as remarks and are answered in the thread, archive removes the worktree and the branch.
- `CodeHostTest`: issues are read and pull requests are left out of them.
- `scripts/check.sh Pipeline CodeHost`, then `scripts/check.sh --all`.
