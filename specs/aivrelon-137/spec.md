# aivrelon-137: Honest diagnostics: one list of problems, visible checker state, safe Quick Fix

Widened on 30.12.2026: the task fixes every finding of the UI/UX audit, the smallest too. AC-137.1–137.6 are the
first stage; AC-137.7–137.13 the rest, finding by finding in [plan.md](plan.md).

## Why

The UI/UX audit of `main` (30.12.2026, `docs/ui-ux-audit.md` in the main checkout, findings 1–3, 8, 9) followed one
Java task in the window and the loop "see the error → fix it → build" failed at every step:

- In a Spring project without Java Code Help a file with fields outside the class, a method inside a constructor and an
  unknown name showed "No problems found". Only brackets are checked (`IdeEditor.scala:550-566` falls back to
  `plainProblems`), and nothing says so: the offer to install Java Code Help appears only on Go to Definition
  (`IdeCodeNavigation.scala:22`) and in the Tools menu.
- The javac parser already reads every Java file (`JavaCode.parse`), but its syntax errors are thrown away by a silent
  listener (`JavaCode.scala:49`).
- Quick Fix for "Unclosed bracket" adds the closing bracket at the end of the line that opened it
  (`EditorIntelligence.scala:441-449`): `public class Customer {` became `public class Customer {}`, the members fell
  outside the class, and Problems said "No problems found". `ServicesTest` pins this fix (`func main() {}`).
- Quick Fix in the Problems tab fixes the line of the caret or the first fix in the file, not the selected row
  (`IdeCompletion.scala:204-226`), and stays enabled on an empty list (`IdeBottomPanel.scala:76`).
- A run that failed to compile (Maven, `Exit 1`) left Problems empty: the errors were only in the raw log of Services.
  Compiler output is read for TypeScript, .NET and Scala (`Checks.compiler`, `Checks.scalac`), not for Maven, Gradle,
  javac or kotlinc.
- An error line in the editor is marked only by a dim red background.

## What

- AC-137.1 Java syntax errors without a server. The errors of the javac parser for the open Java file are problems
  with their line, column and words, source `javac`. With them the bracket check of the same file is not shown twice.
- AC-137.2 No unsafe bracket fix. "Unclosed bracket" carries no ready fix (it cannot know where the block ends); its
  words say where the block starts and that its end is missing. Other plain fixes stay.
- AC-137.3 The state of the check is seen. When the open file's language is checked only by aivrelon itself (Java or
  Kotlin without their server), the Problems tab says so above the list, for example
  "Java: only syntax is checked. Types and names need Java Code Help (N MB)", with an Install button that starts the
  existing download. "Not now" hides the line for that language until the next start. An empty list says who looked:
  "No problems found by javac" rather than "No problems found".
- AC-137.4 Failed builds fill Problems. When a run, a Build panel task or a test run ends with a non-zero exit, lines of
  Maven (`[ERROR] /path/A.java:[16,38] words`), javac and Gradle (`/path/A.java:16: error: words`) and kotlinc
  (`e: file:///path/A.kt:16:38 words`) become problems of their files, source `Maven`, `javac`, `Gradle` or `kotlinc`;
  the Problems tab opens and the status says "Build failed: N errors". When no line can be read the status says
  "Build failed, the output is in <tab>" and that tab opens. The next successful build clears these problems.
- AC-137.5 Quick Fix acts on what is chosen. In the Problems tab the button fixes the selected row and names it
  ("Fix line 16"); it is disabled when the list is empty or the selected row has no fix. Alt+Enter in the editor keeps
  working on the caret line.
- AC-137.6 An error is not only a colour. Lines with an error get a mark in the line numbers with the words of the
  problem as a tooltip; warnings a different mark. The place of the error is underlined at its columns.
- AC-137.7 Diagnostics read alike: one row format in Problems; the completion list stays inside the editor
  (findings 30, 31).
- AC-137.8 The build tool comes from the project, presets keep Tests and Debug, two presets do not decide silently,
  Debug finds `main` as Run does, the Build panel speaks plainly (findings 4, 6, 7, 15, 27).
- AC-137.9 A find bar with a count, marks, Match case shared by Find and Replace, Replace with a number; ⌘K clears its
  filter and says "Nothing found"; Go to Line works by key and says when a line is past the end; Find in Files groups
  by file (findings 11, 12, 16, 18, 34).
- AC-137.10 Text has 4.5:1 in every theme (terminal, link buttons); a tab's close target is 24×24; nothing is cut at
  1100×700; "…" is drawn as one glyph; tree and Git names are cut with "…" and the path gives way first (findings 5,
  10, 13, 14, 23, 28, 29).
- AC-137.11 Words and names say the truth and say it once: Logs one record per line, the start page tells the real
  state of the assistant, one name for Settings and for Open Project, macOS key names, start cards with a title and a
  line, About and Settings in the macOS application menu, appearance controls explained, applying a preset does not
  stall the window (findings 19, 20, 21, 24, 25, 26, 32, 35).
- AC-137.12 No dead ends: the empty plugin catalog says why and what to do; the task tools stand apart on the rail
  with icons of their own; Commit is off with an empty message (findings 17, 22, 33).
- AC-137.13 The documents follow: the audit in the branch with the stage of each finding, ide-gaps, the guide.

## Not in this task

What the audit did not check (its section 7); syntax errors of Kotlin without its server; fixes offered by javac.

## How we check

- `JavaCodeTest` (new): "syntax errors of the parser are problems" — the broken `Customer.java` of the audit gives
  javac errors at the right lines; a correct file gives none.
- `EditingFixTest`: "an unclosed bracket has no ready fix"; `ServicesTest` "Diagnostics produce a deterministic quick
  fix" changes to a fix that stays safe (the old one pinned `func main() {}`).
- `ChecksTest` (new): Maven, javac, Gradle and kotlinc lines give problems with file, line, column and source; lines
  of other tools give none; the words of the checker state.
- `RunPanelTest`: the window hears the exit code and the last words of a program that failed.
- `AppProblemsTest` on `AppSuite` (new): a Java file without the server shows the checker line and Install; a broken
  file shows javac rows; Quick Fix is disabled on an empty list and fixes the selected row, not the first one; the
  output of a failed Maven run, fed to the run's end, fills Problems and the status; the gutter mark has the tooltip.
- `scripts/check.sh JavaCode Checks AppProblems RunPanel EditingFix Services`, then `scripts/check.sh --all` before merging.
- The tests of each later finding are named in [plan.md](plan.md).
- In the window (only when the screen is free): repeat the audit steps on a copy of `examples/spring-hibernate`.
