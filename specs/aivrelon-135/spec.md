# aivrelon-135: Architecture plan

A review of the structure of `main` at `e4783c3` and a plan of changes: [docs/architecture-plan.md](../../docs/architecture-plan.md).

- Part 1 lists the proposed changes in order, in four phases: guardrails, shared foundations, structure, plugins and trust.
  Each item becomes a task of its own with its own branch and specification.
- Part 2 lists the rules for writing code that the plan relies on.
- The owner then asked to carry the plan out in this task, starting with the first phase.

## Taken so far (phase 0)

- AC-135.1 A compiler warning about an unused import or a deprecated call fails the build.
- AC-135.2 A pull request from a copy of the repository is checked too.
