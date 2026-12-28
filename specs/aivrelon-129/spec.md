# aivrelon-129: changes of several files as one, tests, a task queue

Stage 2 of [the plan](../aivrelon-128/spec.md).

- A proposal holds new texts of several files; nothing changes until a person applies it in the window (Tools, Proposed
  Changes) after reading the difference.
- All files or none. A file that differs from what the proposal was written for, or has unsaved edits, stops it.
- What was applied can be taken back while the files are still as it left them.
- Nothing outside the project, hidden or behind a link.
- `aivrelon --cli <folder> test --allow-run` runs Maven, Gradle or pytest tests; `--changed` only those the changes
  need, unless a file that can change dependency versions changed (asked on 28.12.2026).
- A queue runs long work one at a time, with cancel and bounded output.
