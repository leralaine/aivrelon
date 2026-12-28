# Spec Mode: requirements

A feature in the IDE links requirements, decisions, plan, code, tests and acceptance criteria. Read the words "must" and "when" literally: tests are written from them.

## R-1. A specification is ordinary project files
- AC-1.1. A feature is a folder `specs/<name>/` with `requirements.md`, `design.md`, `tasks.md`.
- AC-1.2. The files are read and edited without aivrelon and kept in Git.
- AC-1.3. A new feature with starters of the three files can be created from the window.

## R-2. Requirements and criteria
- AC-2.1. The IDE shows a list of features, their requirements `R-N` and criteria `AC-N.M`.
- AC-2.2. A repeated or skipped number is shown as a problem with file and line.

## R-3. Link with code and tests
- AC-3.1. A test is linked to a criterion if its name or comment contains `AC-N.M` and the feature name.
- AC-3.2. A task in `tasks.md` names the criteria and the files it touches.
- AC-3.3. From a criterion one can go to its tests and files, and back.

## R-4. Coverage and state
- AC-4.1. Coverage is the share of criteria that have at least one test and all their tests passed in the last run.
- AC-4.2. The Validated state only at 100% coverage and with no changes after the run.
- AC-4.3. A skipped or never run test does not count as passed.
- AC-4.4. Beside the number it is said that this is a link with tests, not a proof of correctness.

## R-5. What a change will affect
- AC-5.1. When the text of a criterion is changed, the IDE marks it and shows linked files and tests.
- AC-5.2. The mark is removed after a successful run of these tests and the developer's confirmation.
- AC-5.3. All of this works without AI.

## R-6. AI help
- AC-6.1. AI may propose requirements, design or tasks; the proposal is visible as differences.
- AC-6.2. Files do not change without the developer's consent.
- AC-6.3. AI receives only what is allowed in the access settings.

## Not part of the first version
Agent team, architecture map, cost, voice, link with external trackers.

## Questions the owner decides
1. Is the `AC-N.M` mark in the name or comment of a test enough? Proposed so: it works in all languages.
2. Are three files needed or is one enough? Three are proposed.
3. Should the old `specs/aivrelon-N/` be moved to the new form? Proposed no.
