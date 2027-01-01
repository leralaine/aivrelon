# Roadmap

## The next stage (decided on 30.12.2026)

aivrelon is first of all an IDE for work with AI agents: agents do the work, a person watches and approves. Everything
from the earlier plans is merged into `main` (aivrelon-34 – 140; their history is at the end of this page). This stage
was chosen by the owner's answers to questions on 30.12.2026:

- Focus: architecture cleanup, errors in the editor at once, speed, checks on real projects. The code starts with the
  architecture cleanup.
- New: a light base with packs chosen at the first start, an issue-to-PR pipeline with approvals, a real plugin catalog,
  import from IntelliJ and VS Code.
- Order of work: this roadmap first (aivrelon-141), then one branch and one specification per item below.

Every item gets its own task (`scripts/new-task.sh`) and its own `spec.md` before the code. The numbers R1 – R8 are the
order; an item may start earlier only when what it needs is done.

| # | What | Needs first | Size |
| --- | --- | --- | --- |
| R1 | Architecture cleanup (phase 2 of the [architecture plan](architecture-plan.md)) | — | large, several branches |
| R2 | Light base and packs, chosen at the first start (done: aivrelon-144, aivrelon-152) | R1 (2.2 and 2.3) | large |
| R3 | Issue-to-PR pipeline with stages and approvals (done: aivrelon-143, aivrelon-148) | — (better after R1 2.1) | large |
| R4 | Errors in the editor at once | R1 2.3 | medium |
| R5 | A real plugin catalog | R2 (the same delivery) | medium |
| R6 | Checks on real projects (done: aivrelon-146) | — | small, any time |
| R7 | Speed: tree-sitter, rope, native image | R1 | large |
| R8 | Import from IntelliJ and VS Code (done: aivrelon-155) | R2 (the first-start window) | medium |

### R1. Architecture cleanup

Why first: a pack cannot leave the base (R2) while its code is tangled with the window, and every new feature on the
current structure adds races like the one fixed in aivrelon-140.

- 2.3 one contract per language (done: aivrelon-142, aivrelon-147, aivrelon-151, aivrelon-153, aivrelon-154): finish
  `LanguageSupport`. Running, completion and diagnostics named languages in about 300 places; each language became one
  implementation behind the contract, and no file of the window names a language.
  - Done in aivrelon-142: `LanguageSupport` is a trait with one implementation per language in `src/forge/languages/`
    and a registry keyed by `Language`; running (`Running`: `main`, commands alone, in the project, several files, the
    JVM main class, a .NET project, the worksheet) moved there from `Launch`, `FindMain`, `IdeRunning` and the editor's
    Run entry.
  - Done in aivrelon-147: debugging (`Debugging`: the engine, the condition hint, the JVM build in `JavaProgram`) and
    lexing (`Lexing` for the shared `Lexer`, web kinds, C#'s own reader, folds, Java's outline, `#` comments in
    `commentMark`, `Replacement`, `Structural` and `inText`).
  - Done in aivrelon-151: diagnostics and code servers (`Diagnostics`: brackets, naming conventions, the `;` check,
    the compiler's parser, the analyzer's reader and its JVM dialect, the code help to download, the code server of
    the open file with `CodeServer` as the shared service, the notice before it runs, Go to Definition, the linter and
    how its problems merge, the project checks of Python, the compiler check of Scala and the package syntax of the
    architecture checks). `Analyzer`, `CheckerState`, `Naming`, `JvmHelp`, `Firewall`, `ArchitectureChanges`,
    `IdeCodeNavigation`, `IdeMenus`, `IdeRunning` and the named parts of `IdeEditor`, `IdeProjects`, `Cli` and
    `Workflow` ask the registry; `Analyzer.reads` replaces the three written-out language sets.
  - Done in aivrelon-153: completion (`Completing`: words, short names, whether the shared words and guesses fit,
    the language's own guess, whether the list opens while typing, the pieces for Node.js libraries) and imports
    (`Importing`: whether there are any, what carries an import on, Go's lists, imports that keep their place, the
    sort order, where a first import goes, one-class imports with stars and `;`, the family of languages that see each
    other's classes, the standard classes, the names a language brings by itself, how a file is read for the class
    index, what every file of a project sees, the missing names, how an import is added and which unused ones go).
    The tables moved into the language objects; `EditorIntelligence`, `IdeCompletion`, `WebSnippets`, `Imports` and
    `EditorImports` ask the registry.
  - Done in aivrelon-154: formatting and refactoring (`Refactoring`: the layout of Reformat Code and of the save, the
    declarations read by the compiler for the symbol index and the rename question, Safe Delete, Change Signature,
    which files count in Find Duplicates; `Importing.removesUnused` for the imports on save), which tests Run Tests
    starts for the file in front, the languages a trace names by the path of the file, and the order in which files
    open with a project. Renames reach the languages that see each other's classes (`LanguageSupport.related`).
    `Reformat`, `SymbolIndex`, `JavaCode` and every `Ide*.scala` file name no language; `LanguageSupportTest` checks
    it.
- 2.1 components instead of mixins: leaves first (`IdeVoice`, `IdeDownloads`, `IdeAppearance`, `IdeSettings`), then
  running and debugging, then the editor, `IdeProjects` last. Window-independent state moves to a `Workbench` model
  without JavaFX. One `AppSuite` test per component before it moves.
- 2.2 packages with one direction: `core`, `lang.*`, `run`, `debug`, `vcs`, `ai`, `plugin`, `ui`; the direction
  `ui → features → core` is kept by aivrelon's own `Firewall` as a test.
- Done when: a language can be added without editing the window, and the Firewall test fails on a wrong import.

### R2. Light base and packs

Done in [aivrelon-144](../specs/aivrelon-144/spec.md) (the packs, their tools and the first-start window) and
[aivrelon-152](../specs/aivrelon-152/spec.md) (the base without the Kotlin compiler, ktfmt, google-java-format and
scala-cli; the packs of aivrelon's code as packages of the kind `pack`). What was asked:

Today the Mac app is 467 MB in one piece: `aivrelon.jar` 162 MB (the Kotlin compiler, JavaFX, google-java-format), the
bundled `scala-cli` 123 MB, the Java runtime 108 MB, the AOT cache 73 MB. A person who only edits text downloads all of it.

- The base is the editor only: files, highlighting, search, as in the Notepad profile.
- At the first start a person chooses one of four:
  1. Editor only.
  2. Editor, Git, terminal and AI (assistant, MCP, the pipeline of R3).
  3. Full: everything, every language with its build, debugger and tests.
  4. Custom.
  In every choice the packs are checkboxes, so any of them can be added or taken away; the window can be opened again
  later from Settings.
- For every checked pack aivrelon checks what is already on the computer (the `Need` checks in `Presets.scala` are the
  start) and offers to download the rest with one button. It sets things up as well, not only downloads: for Python that
  is the interpreter, a virtual environment, pip, the debugger and the test runner.
- Where tools go is asked each time: by default into aivrelon's own folder (no administrator rights, removed with one
  button, as `.tools/jdk25` today), or through the system manager (Homebrew, winget, apt or dnf). What is already
  installed is found and not installed again. Every download shows its address and command first (as `Installer` does).
- Packs come from the GitHub releases of aivrelon, with the same rolling releases and self-update.
- To decide in the specification: the exact list of packs, how the base starts without a pack's classes, the target size
  of the base, how a pack is checked after download.

### R3. Issue-to-PR pipeline

Done in [aivrelon-143](../specs/aivrelon-143/spec.md) (the stages, approvals and GitHub) and
[aivrelon-148](../specs/aivrelon-148/spec.md) (the window, Tools → Issue to Pull Request); the decisions below are made
in the specification of aivrelon-143.

A window in the IDE that runs a feature made from a GitHub issue, drawn as stages one after another, as in Jenkins.

- Stages follow spec-driven development: explore → propose → apply → archive. Archive comes when the pull request is
  ready: the task's working copy, journal and branch are put away.
- Each stage has a switch: the AI is trusted there and goes on by itself, or the stage waits for the person's approval.
- A stage that waits shows three buttons:
  1. Approve: go on to the next stage.
  2. Redo: the AI does the stage again from the start.
  3. Remarks: the person writes remarks; the AI must answer each one and fix it before it may ask again.
- Built on what exists: `Workflow` (steps, `approval` and `agent` kinds), Battle and isolated working copies, the Flight
  Recorder journal, GitHub without the browser (aivrelon-133). Merging stays a person's decision.
- To decide in the specification: what each stage writes (`spec.md`, a plan, code, `done.md`), how review remarks of a
  bot on the PR come back into the pipeline, the default switches.

### R4. Errors in the editor at once

The five open rows of the [IntelliJ comparison](intellij-comparison.md) say that a wrong type and a call of a missing
method in Java show only after a run, unused variables are not marked, and there is no error counter by the scroll bar
and no "no usages" hint. The table is from 29.12; first check which rows still hold after aivrelon-137, then close them.
Agents gain too: they see errors without a build.

### R5. A real plugin catalog

Today the catalog is empty. Publishing, versions, updates and a check of a plugin before it is installed. Packs of R2
may be catalog entries; the specification of R2 decides whether the two share one delivery.

### R6. Checks on real projects

Done in [aivrelon-146](../specs/aivrelon-146/done.md): the vulnerability plugin ran on public Maven, Gradle, Go and
Cargo projects and on uv and Poetry projects, and every fault it met is fixed with a test; both Codex remarks;
pytest 9.2.0 in the example; the update check against the real rolling release; the find bar's look in every theme.

- The vulnerability plugin on real Maven, Gradle, Go and Cargo projects.
- Two remarks of Codex on PR 9: `Python.changedPyproject` must choose the runtime table by name; `Python.apply` must
  refresh `poetry.lock` and `uv.lock` and let undo cover them.
- Self-update on the first real release.
- The look of what aivrelon-137 changed, in the window (for example Go to Line).
- Dependabot alert 1 (medium): `pytest==8.3.4` in `examples/angular-python-tasks/backend/requirements.txt`; raise the
  version in the example.

### R7. Speed

tree-sitter for highlighting, folds, outline, names and imports; an own text model (rope) behind the editor; a native
image (GraalVM). After R1, because each of them replaces a part that R1 separates. The native image also helps the size
of R2.

### R8. Import from IntelliJ and VS Code

Done in [aivrelon-155](../specs/aivrelon-155/spec.md): the window of packs brings the keys, the theme, the text size,
two habits and the recent projects of VS Code (and Insiders, VSCodium, Cursor) or of a JetBrains IDE. What was asked:

At the first start (the window of R2): hotkeys, themes, settings and recent projects. The VS Code and IntelliJ keymaps
exist (`Keymap.scala`) and JetBrains plugins can already be ported (`JetBrainsImport.scala`); settings, themes and
recent projects are new.

### Waiting on others

- Buttons look disabled to the accessibility service on a Mac (UX-02): a JavaFX bug, needs a newer JavaFX.

---

## History: features from the list of differences with IntelliJ (all merged)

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

### What was left after the check report `1300c17` (27.12.2026)

Done in aivrelon-54 – 60 and 67 – 81. Left:

| What | Remark | What is in the way |
| --- | --- | --- |
| Done: `ForgeIde.scala` is split into `Ide*.scala` parts (aivrelon-109; 381 lines left) | A-01 | — |
| Done in aivrelon-136: plugins may run off the window thread (`"thread": "background"`, API 1.6) | A-06 | — |
| Buttons look disabled to the accessibility service (moved to "Waiting on others") | UX-02 | a new JavaFX is needed |
| Done: the Linux checks run on GitHub on every push of a branch | Q-01 | — |
| Done in aivrelon-136: MySQL, and PostgreSQL and MySQL checked in real Docker containers (`DatabaseTest`) | D-02 | — |
| Done in aivrelon-136: Code → Check Scala Project shows the errors and warnings of the compiler (scala-cli, or sbt for build.sbt) in Problems | 12.5 | — |

### Requests of 27.12.2026

- **One repository and updates** (request of 27.12.2026) — done: aivrelon-83 – 85, [release rules](releases.md).
  Still to be checked on the first real release.

- **Vulnerability plugin** (request of 27.12.2026) — done in aivrelon-62: `examples/plugins/vulnerabilities`;
  `pyproject.toml` (PEP 621 and Poetry, with `poetry.lock` or `uv.lock`), yarn and pnpm lock files and .NET (NuGet,
  central versions, `packages.lock.json`) in aivrelon-136. Left: a check on real Maven, Gradle, Go and Cargo projects.
