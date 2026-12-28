# aivrelon-131: Spec Workbench and Feature Passport

Stage 4 of [the plan](../aivrelon-128/spec.md).

- Criteria are those of `specs/<feature>/requirements.md`, as Spec Mode reads them. Nothing has to be moved.
- Code and tests name a criterion with `spec: <feature>/AC-1.2`. Links are only those written down.
- A run of the linked tests is kept in `specs/<feature>/verification.json` with the revision, the time, the counts and
  checksums of the criterion and the linked files. A change of any of them makes the proof out of date.
- No test, not run, failed, out of date and verified are told apart.
- Tools, Feature Passport; `--cli passport`, `report`, `verify`; MCP tool `passport`; report as Markdown or JSON.
