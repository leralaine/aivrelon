# aivrelon — architecture improvement plan

## Context

aivrelon is a desktop IDE in Scala 3.10 + JavaFX 27 (RichTextFX editor, scala-cli build, JVM 25), one repository
`leralaine/aivrelon` for Mac, Windows and Linux. The owner asked for an architect's list of proposed changes plus
recommendations for writing better code.

**What was reviewed.** `main` at `e4783c3` (aivrelon-132, 29.12.2026). 175 source files (~29,200 lines), 102 test files
(~8,500 lines, 574 tests). Structure, metrics and selected files were read; this is not a line-by-line review.
Tests were not run.

**Already fixed since the review of 27.12.2026** (do not redo): update files without a checksum are refused
(`UpdateSource.scala:49`); `ForgeIde.scala` is split into 20 files; silent catches are mostly gone; dependencies are
updated; `Problems` gives one place for error notes; a shared `Lexer` exists.

**Outcome wanted.** Changes stay local to one feature, the window never freezes, failures are visible, and every change
is checked automatically before it reaches `main`.

---

## Part 1 — Proposed changes, in order

Each item is one task: branch `aivrelon-<n>`, `specs/aivrelon-<n>/`, tests, merge with the owner's approval
(AGENTS.md §3). Phases 0 and 1 are small and make the later ones safe.

### Phase 0 — Guardrails (small, do first)

**0.1 Run tests on every change.** Today tests run only inside `build-linux.sh` on push, weekly on Windows
(`tests-windows.yml`), and never on macOS, the main platform. There is no `pull_request` trigger, so outside
contributions get no checks. `docs/roadmap.md` (Q-01) also says checks do not run because of a spending limit.
- Add a `pull_request` trigger and a separate fast `test` job (Linux, `scala-cli test`), apart from packaging.
- Split suites: 99 of 102 test files need no window. Run those everywhere; run the 3 window suites (`AppSuite`) under
  xvfb only on Linux.
- Run the fast suite on macOS at least on tags, before `installer-mac.yml` builds.
- Give `contents: write` only to the job that publishes; pin scala-cli by checksum; cache Coursier.
- Owner decision needed: the billing limit (Q-01).

**0.2 Turn compiler checks on.** `project.scala` sets no warning options.
- Add `-Wunused:all`, `-Wvalue-discard`, `-Wnonunit-statement`, `-deprecation`, `-feature`, then `-Werror`.
- This removes the 33-line import block copied into every `Ide*.scala` (e.g. `IdeVoice.scala:1-33`, kept alive by
  `@nowarn`).
- Later, file by file: `-Yexplicit-nulls` (283 uses of `null` in `src/`).

**0.3 One formatter.** No `.scalafmt.conf`; 958 lines are longer than 160 characters and 130 longer than 240.
Add scalafmt (`maxColumn = 120`), format once in a single commit, check in CI.

**0.4 Repository hygiene.**
- Untracked work in local checkouts (`examples/angular-python-tasks/`, `specs/aivrelon-102/`,
  `docs/code-review-2026-12-27.md`): commit or drop, after the check of AGENTS.md §3 for a public repository.
- Merged branches `aivrelon-*`, local and on GitHub: delete after the owner confirms.
- Stale documents: `docs/roadmap.md` still says `ForgeIde.scala` is ~5,000 lines; `SUGGESTIONS.md` item 1 is done.
- `UiText.scala` returns its argument. Either make it a real translation boundary or delete it.

### Phase 1 — Shared foundations

**1.1 One way to run background work.** 39 hand-made threads, 6+ private executors and 68 `Platform.runLater` calls
are spread over the code (`Launch.scala`, `PythonDebug.scala`, `NodeDebug.scala`, `IdeProjects.scala:632,666,741`,
`Services.scala:96`). Each chooses its own daemon flag, name and shutdown.
- Add `Background`: `io` (virtual threads), `cpu` (bounded pool), `timer`, and `ui(…)` as the only way back to the
  window thread. All are closed in `Application.stop`.
- Every task takes a cancellation token; results reach the window only if the token is still current (the
  `ticket == generation` idea already used for diagnostics, made general).
- Reuse `Jobs.scala` (queued, cancellable work) as the user-visible layer on top.

**1.2 One way to start external programs.** `ProcessBuilder` is used in 18 files. Timeouts, output draining,
environment and Windows quoting are solved again in each.
- Extend `Checks.scala` (it already has input writing, a watchdog and a reader) into a single `Processes` runner:
  timeout, cancel, kill of the process tree, bounded output, scrubbed environment (`JAVA_TOOL_OPTIONS`, see
  `SUGGESTIONS.md` item 2).
- Move callers over one file at a time; debuggers and `Shell.scala` keep their own streams but start through it.

**1.3 Finish the error rule.** `Problems.note` is called 5 times, while about 100 statements are a bare `Try(...)`
whose result is dropped.
- With `-Wvalue-discard` on (0.2), each one must become `Problems.note`, a user message, or a commented
  `Problems.ignore("why")`.
- Work the person asked for returns `Either[Problem, A]` to the caller that owns the UI; no dialogs from deep code.

**1.4 Typed settings.** About 90 string-keyed `preferences.get/put` calls, 65 of them in `IdeAppearance.scala`.
- Add `Setting[A](key, default, codec)` in one registry; bind each to its property in `IdeState.scala`.
- One place for renames and migrations between versions; tests keep using `aivrelon.prefs`.

### Phase 2 — Structure

**2.1 Turn the 20 mixins into components.** The split of `ForgeIde` is by file, not by dependency:
`final class ForgeIde extends Application, IdeProjects, IdeSides, … IdeAppearance` (`ForgeIde.scala:44-64`) is still
one object with 511 `private[forge]` members and 74 `var`s. `IdeProjects.scala` alone (43 KB) holds 42 `var`s and
nearly every widget of the window, so any part can still read and change any other.
- Target: each part is a class with its dependencies in the constructor and a small public surface, e.g.
  `VoiceController(state, ui, background)`.
- Order: leaves first — `IdeVoice`, `IdeDownloads`, `IdeAppearance`, `IdeSettings` — then running/debugging, then
  editor, and `IdeProjects` last.
- Move window-independent state (`project`, open files, generation counters) into a `Workbench` model with no JavaFX
  import; parts talk through it and through events, not through each other's fields.
- Rule from now on: no new member is added to `IdeProjects.scala` or `ForgeIde.scala`.
- `AppSuite` window tests are the safety net; add one per component before moving it.

**2.2 Packages with enforced direction.** 174 files sit in the single package `forge`.
- Target packages: `core` (model, text, no JavaFX), `lang.{java,kotlin,python,web,dotnet}`, `run`, `debug`, `vcs`,
  `ai`, `plugin`, `ui`.
- Allowed direction: `ui → features → core`. Enforce it with aivrelon's own `Firewall.scala`
  (`architecture.rules`) as a test — the IDE checks itself.
- Split grab-bag files: `Models.scala`, `Services.scala` (CLI lookup + AI context + debug state),
  `BuildAndThemes.scala`.
- Optional, last: rename `forge` to `aivrelon` (the plugin API is already `aivrelon.plugin`).

**2.3 One contract per language.** `Language.X` is matched 166 times in 32 files, so a new language means editing
most of them.
- Add `LanguageSupport` (lexing, completion, diagnostics, formatting, imports, run, debug, tests) with one
  implementation per language and a registry keyed by `Language`.
- `CodeServer.scala` (language-server client) and `Lexer.scala` become shared services behind it.
- Finishes item 5 of the old review: `DiagnosticsEngine` works on `Lexer` tokens for every language.
- Keep compiler internals behind one adapter each (`JavaCode.scala` for javac `--add-exports`, `KotlinParser.scala`
  for `kotlin-compiler-embeddable`), so a JDK or Kotlin upgrade touches one file.

**2.4 One contract for AI providers.** `AiRequest` (`LocalAI.scala:12`) is implemented by CLI and local models
separately. Define `AiProvider` (ask, stream, cancel, capabilities) and route `IdeAssistant.scala`, `Mcp.scala` and
plugins through it, with `AccessUI` permissions checked in that one place.

### Phase 3 — Plugins and trust

**3.1 Take full-access plugins off the window thread** (roadmap A-06). They run in-process on the UI thread
(`PluginModules.scala:10,87`); `PluginWatch` only reports a hang.
- New API version: plugin code runs on `Background`, and touches the window only through `host.ui { }`.
- Keep the old behaviour for existing plugins behind the manifest's API version; warn in `PluginCheck`.
- Script plugins (`PluginScript.scala`, separate process, JSON lines) stay the recommended, isolated tier.

**3.2 Version the plugin API.** Treat `aivrelon.plugin` and `plugin-kit/plugin.schema.json` as public: semantic
version, a compatibility test that compiles `examples/plugins/*` against it, and a changelog line per change.

**3.3 Re-check open security items of the 27.12 review** (not re-verified here):
- #4 arguments of AI-allowed commands are saved and sent to the model (`AccessUI.scala`): mask likely secrets or show
  exactly what is sent.
- #10 `curl | bash` installers (`Installer.scala`, `AiSetup.scala`): show the command and address, ask before running.

---

## Part 2 — Recommendations for writing the code

1. **The window thread only draws.** No file, network or process call on it. Anything that can take over ~16 ms goes
   through `Background` and returns through `ui`.
2. **Logic without JavaFX.** New logic goes into a plain class or object that a test can call without a window; the
   UI class only wires it. Most of the code already follows this (99 of 102 test files need no window) — keep it so.
3. **Dependencies in the constructor.** No new `private[forge]` members shared across traits, no global `var`s.
   If a class needs something, it is a parameter.
4. **Immutable by default.** `val` and case classes; a `var` needs a comment saying which thread owns it. Shared
   mutable state uses `Atomic*`/`@volatile` or stays on the window thread.
5. **No dropped results.** Never a bare `Try(...)` statement. Handle, note with `Problems`, or return
   `Either`/`Option`. Avoid `.get` and `.head` on values that can be empty.
6. **Every external call has a timeout and a cancel.** Processes, sockets, HTTP. Arguments are passed as a vector,
   never joined into a shell string.
7. **Everything opened is closed.** `Using.resource` for streams; anything with a thread or process is
   `AutoCloseable` and is closed by its owner.
8. **`Option` instead of `null`.** Wrap Java results with `Option(...)` at the boundary.
9. **One concept per file, under ~400 lines; lines up to 120 characters.** Long one-line expressions (there are many
   over 240 characters) become named steps.
10. **Paths and platforms.** Only `java.nio.file.Path`; platform differences live in `PlatformTools`, not in `if`s
    across features.
11. **Untrusted input stays untrusted.** Archives, plugin manifests, project files, AI output: validate paths
    (as `PluginStore` does), forbid DOCTYPE in XML, never run text from them.
12. **A test with every fix.** First the failing test, then the fix. Tests must not depend on the machine's
    environment, installed tools or network; those that do are tagged and run separately.
13. **Comments say why.** The current style (short plain-English reason above a declaration) is good — keep it.
14. **Small commits, one change per branch**, as AGENTS.md already requires; refactoring and behaviour change never
    in the same commit.

---

## Verification

For every task:
- `scala-cli compile .` with the new warning flags gives no warnings.
- `scala-cli test . --jvm system --server=false` passes (window suites under xvfb on Linux, locally on Mac).
- `./build.sh`, then start the built app: open a Java and a Python project, edit, run, debug, commit; compare with
  the previous build (AGENTS.md §1–2).
- For 2.1–2.2: the `Firewall` rule test passes and the member count of `ForgeIde`/`IdeProjects` goes down.
- For 1.1–1.2: `grep` finds no `new Thread`, `Thread.of…` or `ProcessBuilder` outside `Background`/`Processes` and
  the listed exceptions.
- CI: a pull request shows the test job; a tag builds installers only after tests pass.

