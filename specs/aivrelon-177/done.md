# aivrelon-177: done

F5 of the AI-first roadmap (`specs/aivrelon-175/roadmap.md`): one source of requirements, with adapters. The branch
contains aivrelon-173 (the local task, PR 43), merged in because propose builds on it: merge PR 43 first.

## What changed

- `SpecFormats`: one model of features, requirements and criteria, read through an adapter per format, with
  - **stable identities** `AC-N.M`: matched with the record `.aivrelon/specs/<format>/<feature>/identity.json` by the
    same text, then the same name (where the format keeps names), then the likeness of the words, then the position;
    renames of OpenSpec (`RENAMED`) carry the identity; a number is never given twice. `.aivrelon/.gitignore` gets
    `!specs/` so the record is in Git. For `Specs` the identity is in the document and a record is made only when it
    matters (a Passport run, a change through aivrelon), so reading a project leaves no files behind;
  - **outside edits** (`added`, `changed`, `removed`, each with its diff) against the text aivrelon last saw;
    `acknowledge` takes them as seen, `change` writes a criterion through the adapter and takes only that one as seen;
  - **losses**: what a format holds but is no criterion is named, never dropped;
  - **the format of the project**: detected from the disk, offered, chosen by the person when there are several
    (`.aivrelon/specs/format`).
- Adapters, none of which runs an outside program:
  - `Specs` (built in);
  - `OpenSpec`: reads `openspec/specs` (capabilities may be paths) and the deltas of active changes, shows a capability as
    the changes leave it (a criterion of a change points into its delta), writes a change (`proposal.md`, `tasks.md`,
    deltas), changes a scenario of the main spec as a `MODIFIED` requirement of the task's change, and archives a change
    as OpenSpec does: RENAMED → REMOVED → MODIFIED → ADDED, exact trimmed names, the same errors and warnings, all or
    none, the skeleton of a new spec, `archive/<date>-<change>`;
  - `SpecKit`: user stories with their acceptance scenarios, `FR-###`, `SC-###`; `[NEEDS CLARIFICATION]` and edge cases
    named; numbered feature folders; the constitution as rules;
  - `Kiro`: `### Requirement N[: Title]`, user story, EARS criteria (a criterion without SHALL is told); `bugfix.md`
    (expected and unchanged behaviour are criteria, the defect is named); the steering as rules.
- `Passport` reads its features through `SpecFormats`; its runs of an outside format are kept in the feature's record
  folder; a mark may name a capability path (`spec: identity/user-auth/AC-1.1`).
- Pipeline (`PipelineWork`): explore, propose and apply use the layout of the project's format. Propose writes the
  requirements there (issue runs too: `requirements.md` instead of `spec.md` for `Specs`), the adapter checks them and
  the AI repairs what is wrong (for OpenSpec: whether the deltas could be archived), the records of a format whose
  identities are not in the document go into the task's commit, the rules of the format go to the AI, and apply is told
  the criteria by their identity. `ChangeSets.hidden` lets `.kiro/specs/<feature>/` be written, nothing else hidden.
- Spec Workbench (Feature Passport): the format line with **Use This Format**, "edited outside" on a criterion and the
  diff and losses in its details, **Take Edits as Seen**, **Archive Change…** (asks first).
- `docs/guide.md`: "Formats of requirements".

Versions followed (read on 2027-01-02): OpenSpec tag v2.5.0 (`schemas/spec-driven`, `src/core/specs-apply.ts`,
`archive.ts`, `parsers/requirement-blocks.ts`, `validation/`); GitHub Spec Kit tag v1.5.1 (`templates/spec-template.md`,
`plan-template.md`, `tasks-template.md`, `commands/clarify.md`, `scripts/bash/create-new-feature.sh`); Kiro, which is not
open: kiro.dev/docs/specs pages of 2026-11 and 2026-12, and files written by Kiro in public repositories.

## Checks

- `scripts/check.sh SpecAdaptersTest OpenSpecTest SpecKitTest KiroTest PassportTest PipelineWorkTest PipelineTest
  PipelineWindowTest ProposalPassportWindowTest`: passed.
- `SpecAdaptersTest` runs the same scenario on all four formats: a change in aivrelon and an edit outside keep the
  identity, only the checks of that criterion are out of date, the text stands in one document, a criterion put before
  it gets a new identity.
- `scripts/check.sh --all` (under the shared lock, 182 suites, 337 s): all passed but `AppCatalogTest` (4 tests: a
  plugin shown as NeedsApproval) and `AppLocalTaskTest` (the project did not open in time). Both passed when run alone
  on this branch right after, and `AppCatalogTest` passed on `origin/main` and `origin/aivrelon-173`; another
  session's tests were running at the same time, and they share the Java preferences where plugin consents are kept.
- After the review rounds, `scripts/check.sh --all` on 845acd1 (182 suites): all passed but `ModelCommandTest` (the
  window did not open in time) and `SettingsTest` (a preference read back); both passed alone right after. Another
  session ran `check.sh --all` without the shared lock at the same time. The earlier runs of the rounds failed in the
  same way only in `LaunchTest`, `AppLocalTaskTest`, `AppPackWindowTest` and `PluginTest`, each green alone.
- Linux CI on GitHub: green on 845acd1.

## Review

- Codex, round 1 (commit 787e48e): requirements of Kiro and Spec Kit were paired by position before likeness, so one
  put before another could take its identity — positions now count last; the Workbench could archive only a change
  with a surviving criterion — it now lists every active change. Both fixed with tests; checked with
  `scripts/check.sh SpecAdaptersTest OpenSpecTest SpecKitTest KiroTest PipelineWorkTest PassportTest
  ProposalPassportWindowTest`.
- Codex, round 2 (commit 5fc06a6): a rename of an OpenSpec delta was taken again on every read, so a new requirement
  under the old name took the identity — a rename now counts only while the record lacks the new name; a branch with
  a slash (`feature/login`) made nested, moving feature folders — the task's folder is now one name (`feature-login`,
  in lower case for an OpenSpec change). Both fixed with tests; checked with `scripts/check.sh OpenSpecTest SpecKitTest
  SpecAdaptersTest KiroTest PipelineWorkTest PipelineTest`.
- Codex, round 3 (commit cc36f3e): a Kiro or Spec Kit criterion that goes on in indented lines was read by its first
  line only, so an edit there was not found and the old proof stayed — the indented lines are now part of it, and a
  change through aivrelon replaces them all; a scenario of a requirement an active change renames could not be
  changed through the adapter — it is found under its old name and written under the new. Both fixed with tests;
  checked with `scripts/check.sh OpenSpecTest KiroTest SpecKitTest SpecAdaptersTest PipelineWorkTest PassportTest`.
- Codex, round 4 (commit 152963e): a deleted criterion came back before a living one was paired, so of two scenarios
  with the same text the second took the identity of the deleted one — living criteria are now paired first, deleted
  ones come back only after; an OpenSpec scenario's proof did not cover its requirement's SHALL text, so a change of
  that text left the proof fresh — a criterion's checked text now holds its requirement's body too, and Passport
  hashes that. Both fixed with tests; checked with `scripts/check.sh OpenSpecTest KiroTest SpecKitTest
  SpecAdaptersTest PassportTest PipelineWorkTest`.
- Codex, round 5 (commit 20c3ee1): a rename to a name with `$` or `\` went through a regex replacement and failed or
  lost the backslash — the name is now quoted; a `#### Scenario:` line in a fenced example inside a requirement was
  read as a scenario — scenarios and the requirement's text now skip fenced lines. Both fixed with tests; checked with
  `scripts/check.sh OpenSpecTest SpecAdaptersTest PassportTest PipelineWorkTest`.
- Codex, round 6 (commit ed533fa): OpenSpec names were matched without case, so `Admin` and `admin` swapped their
  identities when they swapped places — names, scenario names and renames now count with their case first, and
  without it only after. Fixed with a test; checked with `scripts/check.sh OpenSpecTest SpecAdaptersTest KiroTest
  SpecKitTest PassportTest`.
- Codex, round 7 (commit a1f73a3): the messages of an issue run were not in its prompts — fixed on aivrelon-173
  (65370c9) and merged here; with two formats and no choice, Run Its Tests checked the first feature of that name
  — the Workbench now passes the format of the selected row. Fixed with a test; checked with `scripts/check.sh
  SpecAdaptersTest PassportTest ProposalPassportWindowTest PipelineWorkTest PipelineTest ChangeSetsTest`.
- Codex, round 8 (commit ed8b753): a record of identities that could not be read (a merge conflict) was taken as
  none and written over — it is now kept as it is, named in the Workbench and the notes, and a run or a change is
  refused until it is mended; a criterion of Kiro could not open its document, for `.kiro` is not in the project's
  index — the Passport adds the file to the index before it opens it. Both fixed with tests; checked with
  `scripts/check.sh SpecAdaptersTest OpenSpecTest KiroTest SpecKitTest PassportTest PipelineWorkTest
  ProposalPassportWindowTest`.
- Codex, round 9 (commit 741507e): Apply told the AI the numbers of a feature whose record could not be read — it now
  stops before asking; a feature with no criterion left dropped out of the Workbench, so its removal could not be
  seen or taken — it keeps a row of its own. Both fixed with tests; checked with `scripts/check.sh PipelineWorkTest
  SpecAdaptersTest OpenSpecTest KiroTest SpecKitTest PassportTest PipelineTest ProposalPassportWindowTest`.
- Codex, round 10 (commit f822bd5): an archive that failed after writing the specs (the archive folder could not be
  made or the change not moved) left them half applied — the folder is made first, and on a failure the specs are
  put back as they were, new ones removed. Fixed with a test; checked with `scripts/check.sh OpenSpecTest`.
- Codex, round 11 (commit b570697): a spec or delta that could not be read (not UTF-8) was taken as missing, so an
  archive could write over it or leave it out — archive now refuses it by name, and reading notes it with
  `Problems.noteOnce`; a criterion of a Kiro bugfix spec was read by its first line only — indented lines go on it as
  in the requirements. Both fixed with tests; checked with `scripts/check.sh KiroTest OpenSpecTest SpecAdaptersTest
  SpecKitTest PassportTest`.
- Codex, round 12 (commit b570697): a change through aivrelon wrote a new delta over one that could not be read — it
  now refuses it; a task whose change only renamed or removed, on a capability another change showed last, left its
  record out of its commit — the task's capabilities now come from its own delta files. Both fixed with tests (the
  second one fails without the fix); checked with `scripts/check.sh PipelineWorkTest OpenSpecTest SpecAdaptersTest`.

## Not checked or not done

- Codex did not review the last two commits, bfb479f (round 11) and 845acd1 (round 12): the connector answered that
  its usage limit for reviews was reached. Every thread it opened, 24 in 12 rounds, is answered and resolved.

- Not seen on screen: the Workbench was opened only by `ProposalPassportWindowTest` on `AppSuite`.
- No real AI and no real OpenSpec, Spec Kit or Kiro program was run; the formats come from their sources and documents.
- Kiro's `.config.kiro` and OpenSpec's `.openspec.yaml` are not written (both start with a dot, and neither tool needs
  them for reading); `skip_specs: true` of `.openspec.yaml` is honoured by archive.
- BMad has no adapter (R-5.4: only if someone asks).
- The AI screen of aivrelon-174 (not on this branch) should show its Requirements through `SpecFormats` when both are in.
