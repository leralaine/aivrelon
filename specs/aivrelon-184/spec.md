# aivrelon-184: Return of the agents (F11)

Problem: nobody can see what an agent costs and what it brings. For a swarm, a battle or a second opinion the person
cannot decide whether the extra agents pay off (roadmap F11 of aivrelon-175).

What changes:

- `CliResult.usage`: what a provider reports about a call (tokens in and out, total, cost), or unknown. Claude answers
  as JSON (`--output-format json`) so that it reports tokens and cost; Codex's "tokens used", the `usage` of a local
  or remote model and any `usage` JSON line of Kimi are read too.
- `AgentLedger`: per project, `.aivrelon/agents/ledger.jsonl`, names and numbers only (the Flight Recorder's rule).
  Per task, agent and role: each call (time, usage or unknown), so rounds; outcomes (accepted, rejected, reverted
  later, caught by checks); clarifications; results of independent checks by version; publishing with or without
  the person's permission; lost hand edits.
- Small interfaces for every caller: `AgentLedger.meter(provider, root, tag)` and `AgentLedger.watch(...)`; a call
  nobody tagged (the arena and the second-opinion reviewer until they tag theirs) is still recorded, named after
  the code that asked.
- Hooks: the assistant (chat and debug agent), the pipeline (calls per stage; outcomes, questions, remarks, checks
  and publishing read from the changes of the run in `Pipeline.Store.save`; a file the AI overwrites that changed
  since it was read), Battle, workflow agent and test steps, proposals of ChangeSets made by an agent (applied,
  rejected, taken back).
- `AgentReport`: per project and period, by process, model or role: the person's time to an accepted result, the
  share of tasks that passed independent checks, clarifications, cost (known sum plus "unknown"), calls, agent time
  and outcomes. False green statuses, lost hand edits and publishing without permission are counted apart; a
  non-zero count comes first.
- Tools → Return of the Agents… and `aivrelon --cli <folder> report agents [--days N] [--by process|model|role]`.

How we check: `AgentLedgerTest` (usage parsing, ledger file, the two-task report with stand-in providers, one that
reports tokens and one that does not: the sum and "unknown"; a forced false green shows first; the three zero
counts; period and grouping; no texts kept), `PipelineLedgerTest`-style cases in `AgentLedgerTest` for the run diff,
`CliTest` for `report agents`, `AppAgentsTest` for the window on `AppSuite`. `scripts/check.sh AgentLedgerTest ...`,
then `scripts/check.sh --all`.
