# aivrelon-181: Arena: proposals, a judge and the person's decision

Problem: design questions are decided by an arena run by hand in another app (F9 of `specs/aivrelon-175/roadmap.md`).
Agents and Battle compares code answers only: it has no judge and nothing for decisions.

What changes: `Arena` beside `Battle`. A brief (questions, files, stances) goes to one contestant per stance, each in a
read-only copy of its own and without the others' answers. Every claim names a file, a line and the text of that line;
the arena checks it against the code, a judge rules on the rest and writes a verdict per question (proposal, why, which
contestants, the judge's picks marked). Points that rest on a false premise are dropped. The person approves (one
`specs/<name>/requirements.md` per independent part, with the record), rejects with a reason (the arena runs again with
it in the brief) or edits points. The record lives in `.aivrelon/arena/` without secrets. Tools → Arena… and
`--cli <folder> arena <brief>` with `approve`, `reject`, `edit`, `show`.

How we check: `ArenaTest` (wrong fact marked with file and line and not used; reject runs again with the reason; approve
makes one task per part; nothing is written before approval; secrets cleaned), `ArenaWindowTest`, `CliTest`;
`scripts/check.sh Arena Cli`, then `scripts/check.sh --all`.
