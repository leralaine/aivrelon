# aivrelon-183: done

What changed (roadmap F10, criteria in `requirements.md`):

- The branch merges the wave-1 branches it builds on: `aivrelon-173` (local task), `aivrelon-178` (recipes, run scope),
  `aivrelon-179` (change groups) and `aivrelon-180` (locked criteria, limits). Conflicts between 173, 178 and 180 were
  resolved by keeping both sides. Where 178 and 180 met in `PipelineWork`, the guards' trial now runs the check recipe
  inside the run scope. A run of chosen test files (the lock, flaky tests run again) runs those tests in the scope
  (`Guards.Trial.real` takes an optional scope). `Pipeline.local` takes the level of control like `Pipeline.create`.
- `Swarm`: roles and their tools, subtasks, the plan (the coordinator's JSON checked against the feature: every
  criterion served by a subtask that writes, files inside the project, needs known and without circles), independence
  (no needs, files apart) and the one-agent plan below two independent subtasks. It also has the supply, the board,
  its store in the task store (`.aivrelon/pipelines/swarm/<id>.json`), the brief a worker reads (the board without
  other dialogs), and the approval text that lists every part.
- `SwarmEngine`: the scheduler and the integration. Workers run on `Threads`, one `git worktree` and branch each, and
  show in the Tasks panel. Parts that share a file never run at once. A spent supply starts no one new, lets the running
  ones finish and marks the rest "Not started". Changes are checked against the role and the files. Each finished part
  is merged into the integration branch at once. A conflict aborts the merge: a fixer gets the merge in its own copy, or
  the part waits for the person (Merged, Try Again, Drop). When every part is in, the checks run on the integration
  copy in the task's scope (check recipe, else found tests), and then the Passport. Approve needs passed checks on the
  current revision; Publish pushes the branch as a separate step.
- `SwarmAgents`: the assistant as coordinator and as worker. It gets no tools, as in Battle: an explorer answers with
  facts, a reviewer with `Guards` findings, and the writers with whole files of their subtask. It is told once why a
  file is refused.
- `SwarmView`: the component for the AI screen. It shows a table of subtasks (state, role, cost, criteria, files, words),
  the supply and the subtasks left, the integration line, and the board. Its buttons are Plan, Start, Stop, Run Checks,
  Approve, Publish, Try Again, Merged and Drop. Tools → Swarm… shows it in a window until the AI screen places it.
- `docs/guide.md`: Tools → Swarm.

Checks that ran:

- `scripts/check.sh Swarm SwarmView SwarmAgents`: 15 tests passed (SwarmTest 11, SwarmViewTest 2, SwarmAgentsTest 2).
- `scripts/check.sh Pipeline PipelineWork Guards` after the merges: 49 passed.
- `scripts/check.sh --all` under the shared lock: 190 suites, 4 failed, all in suites that use Java preferences or
  the app window, which this change does not touch: SpeedTest, AppAgentChatRestoreTest and AppProjectAnalysisTest
  (beforeAll: the project is not opened) and NewWindowTest (session memory). Other sessions ran their checks at the
  same time. Run alone under the lock right after, they passed: `scripts/check.sh Speed AppAgentChatRestore
  AppProjectAnalysis NewWindow Swarm SwarmView SwarmAgents`, 25 tests.

Review: the ChatGPT Codex connector answered PR 55 with "usage limits reached" and gave no review. In its place the
repository's own code review (high) ran on the swarm files. Its one important finding is fixed: the view could show an
older board when the engine's notices came out of order, so now it reads the board as it is when it redraws. Its smaller
remarks, kept for later: a part may start beside a part waiting in Conflict that shares its file; a fixer of a branch
already merged by hand fails; a conflict in a dot file cannot go to a fixer; the integration worktree is not removed
after publishing; some expected errors are dropped with `Try` instead of `Problems.ignore`; the Passport's
`verification.json` is left uncommitted in the integration copy; an explorer with an answer that cannot be read counts
as done with no facts.

Not checked or not done:

- The window was not opened on screen and no real assistant was asked. The AI workers were tested with a played
  provider.
- The AI screen (aivrelon-174) is not on this branch. `SwarmView` is ready for it, and the note in the shared notes
  says how to place it.
- Workers use `git worktree` copies like the pipeline, not Battle's plain `Copies`: a part must be a branch to be merged.
- A check recipe gives no results per test, so with a recipe the lock and flaky detection of apart see only its verdict.
- The minutes of the supply count from each Start. The tokens add up over every start of the board.
- Conflicts can only come from changes outside the swarm (the person or another tool on the integration branch),
  because parts that share a file never overlap and each starts from the latest integration head. The tests make one
  that way.
