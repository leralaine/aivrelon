# aivrelon-48: what was done

aivrelon understands Java and Kotlin by the meaning of code (items 1–3, 8, 12, 13 of the [list of differences](../../docs/intellij-comparison.md)).

## What there is

- For this two analysis programs are downloaded: Eclipse JDT LS 1.64.0 (51 MB) and Kotlin Language Server 271.6135.0 from
  JetBrains (371 MB, alpha, part of the code is closed, about 1.1 GB on disk). aivrelon asks before downloading, verifies
  SHA-256 and puts them into `~/.aivrelon`. Items **Tools → Install … Code Help**. No statistics are sent.
- Errors before running, method suggestions, Go to Definition, Find Uses, renaming by meaning.
- **Refactor → Refactor This…**: in Java — extract to variable, field, constant, method, parameter and more.
- **Navigate → Who Calls This** and **Class Hierarchy**.
- Parameter name and type hints for the current line (**View → Line Hints**).
- A project with a build (Maven, Gradle) is analyzed only after "Turn on": the server may execute build code.

## Differences from IntelliJ and what is missing

- Hints are written after the end of the current line, not inside each line: the editor cannot push text apart.
- The servers do not offer Change Signature. In Kotlin the server cannot extract a method or variable: only small transformations.
- Kotlin without Maven or Gradle shows only syntax errors. With Maven an installed Maven is needed (the one
  built into IntelliJ IDEA will do); at the first analysis the server downloads Maven plugins into `~/.m2`.
- Jumping inside libraries and the JDK does not work.

## How it was checked

- Tests and the build on a Mac. Both programs were run on small trial projects: errors, suggestions, jumps,
  renaming, extraction, calls, classes.
- In the window: Java — errors, method suggestions, jump, rename, extract to variable, calls, line hint;
  Kotlin with Maven — the trust question and highlighting of errors.
- Not checked: Gradle projects and large projects (Spring), Windows and Linux (only compilation there), comparison with IntelliJ
  IDEA was not done in this task.
