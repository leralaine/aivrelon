# Return of the agents

## R-1 Each task keeps a ledger per agent and role

- AC-1.1 Each call of an agent is kept with its task, process, agent and role: the time it took and the tokens or the
  cost as the provider reports them; the number of calls is the number of rounds.
- AC-1.2 A provider that reports nothing is shown as unknown, not as zero.
- AC-1.3 Each task keeps the outcome of an agent's work: accepted, rejected, reverted later, or caught by the checks.
- AC-1.4 Every AI caller records: the assistant, the pipeline, Battle, the arena, workflow agent steps and the
  second-opinion reviewer.
- AC-1.5 The ledger keeps no text of files, questions or answers and no secrets.

## R-2 A report per project and period compares processes, models and roles

- AC-2.1 The report covers one project and a period, grouped by process, model or role.
- AC-2.2 Each group shows the person's time to an accepted result, the share of tasks that passed independent
  checks, the number of clarifications and the cost.
- AC-2.3 The report is shown in a window under Tools and by `--cli <folder> report agents`.

## R-3 Three counts must stay at zero

- AC-3.1 False green statuses, lost hand edits and publishing without permission are counted apart.
- AC-3.2 A non-zero count is shown first.
