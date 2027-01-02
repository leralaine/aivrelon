# aivrelon-184: done

Roadmap F11 (aivrelon-175), built on aivrelon-176 (what the AI saw) and aivrelon-173 (local task), both merged in:
this branch merges after PRs #48 and #43. Requirements in `requirements.md`.

What changed:

- R-1, AC-1.1, AC-1.2. `CliResult.usage` holds what a provider reports: `Usage.read` takes Claude's `total_cost_usd`
  and `usage` (cache tokens count as input), a chat completion's `usage`, any JSON line with `usage` (Kimi, Codex
  `--json`) and Codex's "tokens used" line. Claude now answers with `--output-format json` so that it reports them;
  `CliKind.answer` still gives its text. Nothing reported is `Usage.unknown`, shown as "unknown", never as zero.
- R-1. `AgentLedger`: `.aivrelon/agents/ledger.jsonl` per project, written like the Flight Recorder (a lock for the
  window, `--cli` and `--mcp`, no links, cut to half above 4 MiB, entries older than a year dropped then). Entries:
  call (time, usage, how it ended), outcome, clarified, checked (passed, version), published (with or without
  permission), incident, started. Each carries the task, process, agent and role. Rounds are the calls.
- AC-1.3. Outcomes: the assistant (an edit or command allowed or refused, the debug agent's action taken or skipped);
  the pipeline (a stage approved is accepted, done again or given remarks is rejected, tests or a check of the pull
  request that failed caught it, all read from the changes of the run in `Pipeline.Store.save` or written where the
  checks run); Battle (failed tests in a contender's copy caught it, the others are rejected when one is chosen);
  proposals of ChangeSets written by an agent (`Proposal.by`): applied is accepted, rejected is rejected, taken back
  is reverted later (Battle's chosen answer and workflow agent steps).
- AC-1.4. Callers: the assistant (chat, one task per message, and the debug agent), the pipeline (per stage:
  explorer, planner, implementer), Battle (contenders), workflow agent steps (and test steps as checks) are metered
  with `AgentLedger.meter` / `AgentLedger.watch`. The arena (PR #46) and the second-opinion reviewer (PR #51) are not
  on this branch: every request of `AiProvider.Cli` and `AiProvider.Local` goes through `AgentLedger.untagged`, which
  records a call that no caller tagged in the project of the window used last (or the folder of `--cli`), with its
  process named after the code that asked (`Arena*` is the arena, `PipelineWork.second` or `*Review*` the reviewer,
  `Swarm*` the swarm), so they are recorded whichever lands first. Small hooks wait for them:
  `AgentLedger.reviewer(provider, root, run)` and `reviewed(root, run, reviewer, findings)`;
  `AgentLedger.arena(root, id, agent, role, ask)` and `decided(root, id, taken, left)`.
- AC-1.5. Names, numbers, versions and file paths only; every text field goes through `FlightRecorder.clean`.
- R-2. `AgentReport.of(entries, from, until, by)`: groups by process, model or role; per group the tasks, the
  person's time to an accepted result (start of the task to its first accepted outcome, less the agents' time in
  between, averaged), independent checks (a task passed when the last check of one of its agents passed), the
  clarifications (questions of the AI, remarks and messages of the person), the cost (the known tokens and dollars
  plus the number of calls that reported nothing), rounds, the agents' time and the outcomes.
- AC-2.3. Tools → Return of the Agents… (`AgentsWindow`: period, grouping, Refresh, Copy) and
  `aivrelon --cli <folder> report agents [--days N] [--by process|model|role] [--json]`.
- R-3. False green statuses: a commit whose checks passed and that a later check of the same task failed (the local
  tests of the pipeline against the checks of its pull request), and incidents. Lost hand edits: a pipeline answer
  written over a file whose version differs from the one its question carried (`Step.context`). Publishing without
  permission: a push of the pipeline without `run.publish`. A non-zero count comes first in the window and the
  text, and `report agents` ends with 3.

Checks that ran:

- `scripts/check.sh AgentLedgerTest AppAgentsTest PipelineWorkTest PipelineTest CliTest ChangeSetsTest BattleTest
  WorkflowTest ServicesTest AppContextViewTest` — green.
- `scripts/check.sh --all` under the shared lock: 183 suites, 3 failures. `LiveAiTest` expected Claude's old text
  format (updated). `AppAppearanceTest` (beforeAll: the project did not open) and `SettingsTest` (a value read back)
  are the shared Java preferences of parallel runs: `scripts/check.sh LiveAiTest AgentLedgerTest PipelineWorkTest
  PipelineTest SettingsTest AppAppearanceTest` alone afterwards — green.

Not checked or not done:

- No real provider was asked: the usage formats are those of the providers' documentation and the stand-ins in
  `AgentLedgerTest`. A Claude version whose JSON output lacks `result` would show the raw JSON as the answer.
- The window was not seen on screen; `AppAgentsTest` drives it on `AppSuite`.
- The arena and the reviewer are recorded by the fallback until their PRs call the hooks above; whichever PR merges
  second should put in those calls (see the PR description). The swarm (F10) should tag its workers with
  `AgentLedger.meter(provider, root, Tag(feature, "swarm", name, role))`.
- A lost hand edit is counted, not prevented, in the pipeline; the assistant, Battle and workflows already refuse an
  answer whose files changed meanwhile.
- The pilot scenarios of the roadmap were not run.
