# aivrelon-183: Swarm: one feature split between many agents

Problem (roadmap F10 of aivrelon-175): a feature with independent parts waits for one agent to do them one after
another. Outside tools (agent teams, one worktree per subtask) do not know the criteria or the checks of aivrelon.

What changes (the criteria are in `requirements.md` of this folder):

- `Swarm` (new): the plan (a graph of subtasks, each with a role, its criteria, the files it may change and the
  subtasks it needs), read from the coordinator's JSON answer and checked against the feature of `Specs` and the
  project's files. Fewer than two independent subtasks (no needs, files apart) give one subtask for one agent.
- Roles: explorer, implementer, test writer, reviewer, fixer, each with its tools. What a worker changed in its copy is
  checked against its role and its files; an explorer or a reviewer that changed a file fails, a test writer may change
  test files only (`Guards.split`).
- The board is kept in the task store (`.aivrelon/pipelines/swarm/<id>.json`): facts with their source, the person's
  decisions (also those of a local task), each subtask's state, role, cost and branch, the merges, checks and approval.
  A worker gets a brief made of its subtask and the board, never another worker's dialog.
- The supply: workers at once, tokens, minutes. Workers run on `Threads`, one `git worktree` and branch each, and show
  in the Tasks panel (`TaskQueue`) where they can be stopped. Reaching the supply starts no new worker, lets the running
  ones finish, and names the subtasks left.
- Integration: each finished subtask is merged into the task's integration branch at once. A conflict aborts that merge
  and goes to a fixer (a worker in a copy with the merge in progress), or waits for the person when no fixer may run.
  When every part is in, the checks (the check recipe, else the tests found, inside the task's scope) and
  `Passport.verify` run on the integration copy. Approve lists every part and needs passed checks; Publish (push of the
  integration branch) is its own step after it.
- `SwarmView` (new): the component for the AI screen (subtask table, supply, integration, Plan, Start, Stop, Approve,
  Publish); Tools → Swarm… shows it in a window for now. Real workers ask the chosen assistant (like Battle: answers
  with changes, facts or findings, no tools).

How we check: `SwarmTest` with stand-in workers on a real Git repository (three independent subtasks run at once, two at
most with a supply of two, then merged and checked; a subtask touching a file of another waits; a conflict goes to the
fixer, or to the person; one subtask is done without a swarm; roles are enforced; the board is what workers read; the
token supply stops new workers), `SwarmViewTest` on `UiSuite`; `scripts/check.sh Swarm SwarmView`, then `--all`.
