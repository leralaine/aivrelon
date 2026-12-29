# Features from the list of differences with IntelliJ

Item numbers are from [intellij-comparison.md](intellij-comparison.md). Every feature: a branch, tests, push, merge into `main`
(allowed on 26.12.2026; a release is separate).

| Branch | What | Items | Needs downloading |
| --- | --- | --- | --- |
| aivrelon-34 (merged) | Push of a branch started from `origin/main`; line numbers | faults | no |
| aivrelon-35 (merged) | Recent files and bookmarks | 11 | no |
| aivrelon-36 (merged) | Who changed a line and when | 15 | no |
| aivrelon-37 (merged) | Search and replace over the project | 5 | no |
| aivrelon-38 (merged) | `.editorconfig` | 14 | no |
| aivrelon-39 (merged) | Local file history | 17 | no |
| aivrelon-40 (merged) | HTTP requests from `.http` files | 19 | no |
| aivrelon-41 (merged) | Hints for Spring settings | 18 | no |
| aivrelon-42 (merged) | Test tree for Java, Kotlin and Python | 6 | no |
| aivrelon-43 (merged) | Two files side by side | 10 | no |
| aivrelon-44 (merged) | Several cursors | 9 | no |
| aivrelon-45 (merged) | Git conflict resolution window | 16 | no |
| aivrelon-49 (merged) | A real terminal (Mac and Linux) | 7 | no |
| aivrelon-50 (merged) | Test coverage (Java, Kotlin, Python) | 20 | no |
| aivrelon-51 (merged) | Python debugger | — | no |
| aivrelon-52 (merged) | Fixes from the check report | — | no |
| aivrelon-54 (merged) | Limits for long lines and messages | — | no |
| aivrelon-55 (merged) | Project walk and large files | — | no |
| aivrelon-56 (merged) | Code outline without window delays | — | no |
| aivrelon-57 (merged) | Own tabs for every project | — | no |
| aivrelon-58 (merged) | Conditional breakpoints | — | no |
| aivrelon-59 (merged) | Stash, cherry-pick and pull with rebase | — | no |
| aivrelon-60 (merged) | Single-editor mode and language search | — | no |
| aivrelon-62 (merged) | Vulnerability plugin | — | no |
| aivrelon-63 (merged) | Go version in the vulnerability plugin | — | no |
| aivrelon-64 (merged) | Remarks about speed and order in the code | — | no |
| aivrelon-65 (merged) | Report of the comparison with IntelliJ on a Java project | — | no |
| aivrelon-66 (merged) | Underlines on buttons | — | no |
| aivrelon-67 (merged) | Warnings, skipped tests and .gitignore | — | no |
| aivrelon-68 (merged) | Real Database and Docker | — | no |
| aivrelon-69 (merged) | Python debugging: child processes, pytest, changing values | — | no |
| aivrelon-70 (merged) | Scala debugger and worksheet | — | no |
| aivrelon-71 (merged) | Debugging a page in a browser | — | no |
| aivrelon-72 (merged) | Structural code search and Safe Delete | — | no |
| aivrelon-73 (merged) | Watching plugins that hold the window | — | no |
| aivrelon-74 (merged) | Start of splitting ForgeIde | — | no |
| aivrelon-75 (merged) | Window and accessibility tests | — | no |
| aivrelon-76 (merged) | Checks on Windows and the list of what is left | — | no |
| aivrelon-77 (merged) | Note about the comparison with IntelliJ | — | no |
| aivrelon-78 (merged) | Exception filters and changing values for Java and Node.js | — | no |
| aivrelon-79 (merged) | Source maps in the debugger | — | no |
| aivrelon-80 (merged) | Changing a Java method signature | — | no |
| aivrelon-81 (merged) | Search for duplicated code | — | no |
| aivrelon-82 (merged) | List of what is left | — | no |
| later | Test tree (6), two files side by side (10), several cursors (9), conflicts (16) | 6, 9, 10, 16 | no |
| aivrelon-46 (merged) | Java and Kotlin debugger | 4 | no |
| aivrelon-48 (merged) | Code understanding for Java and Kotlin | 1–3, 8, 12, 13 | yes |
| later | Breakpoints with a condition (21), replacing code in a running program (22) | 21, 22 | no |

## What is left after the check report `1300c17` (27.12.2026)

Done in aivrelon-54 – 60 and 67 – 81. Left:

| What | Remark | What is in the way |
| --- | --- | --- |
| Done: `ForgeIde.scala` is split into `Ide*.scala` parts (aivrelon-109; 381 lines left) | A-01 | — |
| Plugins run on the window thread (now they are watched) | A-06 | otherwise all plugins break |
| Buttons look disabled to the accessibility service | UX-02 | a new JavaFX is needed (download) |
| Checks on GitHub do not run: payment or spending limit | Q-01 | the account owner decides |
| MySQL (done in aivrelon-136); check PostgreSQL, MySQL and a running Docker (tests are written, `DatabaseTest`) | D-02 | Docker Desktop here asks for the administrator password at its first start |
| Done in aivrelon-136: Code → Check Scala Project shows the errors and warnings of the compiler (scala-cli, or sbt for build.sbt) in Problems | 12.5 | — |

## Requests for later

- **One repository and updates** (request of 27.12.2026) — done: aivrelon-83 – 85, [release rules](releases.md).
  Still to be checked on the first real release.

- **Vulnerability plugin** (request of 27.12.2026) — done in aivrelon-62: `examples/plugins/vulnerabilities`;
  `pyproject.toml` (PEP 621 and Poetry, with `poetry.lock` or `uv.lock`), yarn and pnpm lock files and .NET (NuGet,
  central versions, `packages.lock.json`) in aivrelon-136. Left: a check on real Maven, Gradle, Go and Cargo projects.
