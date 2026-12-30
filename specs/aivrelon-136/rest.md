# aivrelon-136: what else goes into this release

Asked on 29.12.2026: everything that was left goes in before the merge, because the next long-term release is far away.
Marked here when it is done and checked.

## Agents
- [x] The report on the speed and cost of agents: `scripts/check.sh`, `scripts/new-task.sh`, new `AGENTS.md` and `CLAUDE.md`,
  `.claude/settings.json` and commands, out of date documents, CSS warnings of the tests, the flaky `PluginPanelViewTest`

## The speed plan
- [ ] tree-sitter for highlighting, folds, outline, names and imports
- [ ] An own text model (rope) behind the editor
- [ ] A native image (GraalVM)
- [x] Kotlin files parsed in parallel (100 large files: about 960 ms one after another, 250 ms side by side)
- [x] Plugins read at start beside the window (the folders are read while the window is built)

## New features
- [x] The new design on every screen (30.12, second pass against `AIVRELON_PRISM_DESIGN.html`: Settings as a list of sections with Find setting, tiles with the numbers of a test run, quiet tabs of the lower panel underlined in the accent, the status bar on glass; the icon stays; pictures of the main window, the Tasks panel, the start page, Settings and every tool window, made invisibly on 30.12; fixed: the missing tools of the rail, the dark start page, the workflow graph, the row of Flight Recorder; every window goes through Ui, a test keeps it)
- [x] The task queue shown in the window (the Tasks panel: builds, answers of an AI, downloads, a generated theme and voice, with their time and Stop)
- [x] Battle: an assistant may read more files and repair its answer (up to two reads of files of the project; an answer that cannot be used or whose tests fail goes back once with the reason)
- [x] Workflows: steps drawn with the mouse, steps for agents (a row of kinds to add, drag to link, a menu to remove; `agent "task"` makes a proposal)
- [x] Feature Passport: history of the assistant's decisions, a mark of drift inside one file (only the part a mark names counts; the window lists proposals made, applied, rejected and taken back for its files)
- [x] Architecture rules: public API changes, blocking calls in reactive chains, new dependencies, marks in the diff (against the base of the branch in Git; marks above the diff of proposals and of Source Control)
- [x] Live backend map checked with a real program (`TracesRealTest`: a Java server with the OpenTelemetry agent 2.34.0; `tools/FetchOtel.scala` gets the agent)

## The plan for the code (docs/architecture-plan.md)
- [x] 0.2 the remaining unused-code warnings (`-Wunused` for everything but parameters; value-discard goes with 1.3)
- [x] 0.3 one formatter (scalafmt, same bytecode, checked in CI)
- [x] 0.4 repository hygiene (aivrelon-102 brought in, old documents fixed, `UiText` removed; merged branches: see done.md)
- [x] 0.1 a fast test job apart from packaging (Linux `tests` and `format` jobs; write access only for the job that publishes)
- [x] 1.1 one way to run background work (`Threads`: virtual threads for waiting work, named daemons, pools that end with the program; `ProcessesTest` keeps it so)
- [x] 1.2 one way to start programs (`Processes`: every start and the end of a program with its children; `ProcessesTest` keeps it so)
- [x] 1.3 no dropped errors (every bare Try has a reason, `Problems.ignore`; a failed put-back keeps the journal entry)
- [x] 1.4 typed settings (`Setting[A]` and the registry `Settings`; the keys stay, a renamed key keeps its old name)
- [ ] 2.1 components instead of mixins  - [ ] 2.2 packages with one direction
- [ ] 2.3 one contract per language — begun: `LanguageSupport` holds the comments, imports, debugger and promises of each language, and the lexer, the imports, the debugger and the settings read it; running, completion and diagnostics still name languages (about 300 places)
- [x] 2.4 one contract for AI providers (`AiProvider`: programs of makers and local models, found in one place for the assistant, Battle and plugins; the switches of AI Access stay at each kind of request)
- [x] 3.1 plugins off the window thread (`"thread": "background"`, API 1.6; old plugins unchanged and told about it by the check)
- [x] 3.2 a versioned plugin API (`aivrelon.plugin.Api`, `docs/plugins/api-changes.md`, `PluginApiTest` compiles the examples)
- [x] 3.3 the two open security remarks (checked: a secret in an allowed command is named before it is saved, `SecretLook`; every installer shows its command and asks first)

## The older list (docs/roadmap.md)
- [x] MySQL; PostgreSQL and a running Docker checked — MySQL and MariaDB are done; `DatabaseTest` ran on 30.12 against real `postgres:17` and `mysql:8.4` containers in Docker 28.3.2 (6 tests, none skipped, 8 s)
- [x] Compiler hints for Scala (Code → Check Scala Project: scala-cli or sbt; the three ways the compiler writes are read; checked with a real compilation)
- [x] The vulnerability plugin: pyproject.toml, yarn and pnpm lock files, .NET (checked by `VulnerabilityPluginTest` on written files)

## Left for later (Codex on PR 9, 30.12.2026)
Small remarks of the last review round, written down instead of another round:
- [ ] Vulnerability plugin, `Python.changedPyproject`: a forced version goes into the first dependency table found; when
  `[project.optional-dependencies]` or a Poetry dev group stands before the main table, it lands there instead of the
  runtime dependencies. Choose the runtime table by its name, not by order.
- [ ] Vulnerability plugin, `Python.apply`: `poetry.lock` and `uv.lock` are not refreshed after an update, so the next
  scan still reads the old version from the lock. Regenerate the lock and add it to `files()` so undo covers it.
