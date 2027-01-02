# aivrelon-181: done

What changed:

- `Arena` (beside `Battle`, reusing its copies, its rounds of reading and repair, and the providers): a brief
  (`# title`, `## Questions`, `## Files`, `## Stances`, `## Rejected`) goes to one contestant per stance. Each answers
  from a read-only copy of its own (files marked not writable, removed after the run) and is never shown another's
  answer. Its answer is JSON: proposals per question and claims, each with file, line and the text of the line.
- Every claim is compared with the file (the quote may stand two lines away); a missing file, a line out of range or
  other text is a false premise with file and line. The judge gets the answers, the results and the code around each
  line; it may find false what the file seemed to confirm, never the other way. Its points name their contestants and
  premises; a point that rests on a false premise is not used and the verdict says why; a source that is no contestant
  makes the point the judge's own; picks are marked. Points are grouped into independent parts.
- The person edits or removes points, rejects with a reason (the arena runs again with the reason in the brief, for the
  contestants and the judge; the old verdict is marked rejected only when the new one is there), or approves: each
  part becomes `specs/<name>/requirements.md` (`R-N` per point with its criteria, `AC-N.M`) and `arena.md` with the
  whole record, made as one change set. The local task of the other session is not on `main` yet, so specifications
  stand in for it; `Arena.approve` takes the maker of tasks as a parameter.
- The record (brief, answers, checked claims, verdict, decision) is kept in `.aivrelon/arena/<id>.json`, cleaned by
  `FlightRecorder.clean`; the journal gets only counts and ids.
- Tools → Arena… (`ArenaWindow`) and `--cli <folder> arena <brief.md> [--with <assistant>]... [--judge <assistant>]`,
  `arena list | show | approve | edit | reject` (`ArenaCli`). The CLI uses the installed programs (Claude, Codex,
  Kimi), not the local models of the window's settings.
- `specs/aivrelon-181/requirements.md`: F9 numbered from 1; `docs/guide.md`.

Checks:

- `scripts/check.sh Arena ArenaWindow Cli`: 3 suites passed (ArenaTest 12 tests, ArenaWindowTest, CliTest).
- `scripts/check.sh --all` (under the shared lock): 179 suites, 6 failed, all in suites that use the shared Java
  preferences while other sessions ran app tests at the same time (ModelCommand, AppRailNames, AppCatalog, AppBuild,
  AppDebuggers). Run again apart (`scripts/check.sh ModelCommand AppRailNames AppCatalog AppBuild AppDebuggers`, then
  `scripts/check.sh ModelCommand` alone): all passed.
- `scripts/format.sh --test`: formatted.

Not checked:

- A real arena with Claude, Codex or Kimi: the tests use stand-in contestants and judges.
- The window on screen (tested invisibly on `UiSuite`).

Review (ChatGPT Codex, four rounds): fixed reading claims outside the copy, premises that are no holding claim,
secrets in edited points and in claim and brief file names, local models for `--cli`, and approving a verdict that
another window or `--cli` already decided. Left, as minor:

- Two programs that approve the same verdict at the very same moment are not locked against each other: each checks
  the kept record first, so only a race of milliseconds makes two sets of tasks (they get different folder names and
  can be taken back from the journal of changes).
- A brief kept with a cleaned file name (one that holds something like a key) cannot be rejected from `--cli`: the run
  again names a file the project does not have, and says so.
