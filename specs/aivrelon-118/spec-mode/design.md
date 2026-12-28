# Spec Mode: design

## Parts

| Part | What it does | What it rests on |
| --- | --- | --- |
| `Specs` | reads `specs/` folders, parses numbers, finds errors | ordinary Markdown parsing |
| `SpecLinks` | looks for `AC-N.M` marks in tests, reads links from `tasks.md` | walking the project with `.gitignore` |
| `SpecState` | run results and fingerprints of criteria | the test tree (`ProjectTests`) |
| `SpecPanel` | side panel: features, criteria, coverage, jumps | side panels of the window |

`Specs`, `SpecLinks` and `SpecState` know nothing about JavaFX and are checked by ordinary tests.

## State

Everything that can be computed from files is not stored. Only the fingerprint of a criterion's text and the result of its tests at the time of checking are stored, in `.aivrelon/specs.json` inside the project. The file can be deleted: features will just become unchecked.

## Decisions

- Markdown, not an own database: specifications are visible in Git and in any other program.
- Link by a mark, not by code analysis: the same for all languages and without guessing.
- AI only proposes: the foundation works without it.

## Risks

- There is a mark but the test checks nothing: coverage will not see it (AC-4.4).
- Test names in reports of different languages are arranged differently: parsing has to be checked on Java, Kotlin, Python and Scala.
- `.aivrelon/specs.json` may conflict when branches are merged: one record per line.
