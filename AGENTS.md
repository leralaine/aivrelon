# Rules for AI assistants

Read this before any work in the repository. Each rule saves time or prevents a mistake that already happened here.

## 1. Start a task

- One task, one session, one worktree on fresh `origin/main`: `scripts/new-task.sh "Short title"`. It fetches, takes the
  next free number (branches here and on GitHub, folders in `specs/`), makes `.claude/worktrees/aivrelon-<number>` with the
  branch and `spec.md`, and adds the row to `specs/README.md`. Do not work in the main checkout: it may stand on an old
  branch far behind `main`.
- Fill in `spec.md` before the code: the problem, what changes, which tests check it. Five lines are enough.
- If the person names no number or branch, do not ask: the script picks them.

## 2. Check a change

- `scripts/check.sh` compiles and runs the tests related to the changed files (about 5 s once warm).
  `scripts/check.sh Keymap Theme` runs these suites; `scripts/check.sh --all` runs everything (one to two minutes). It
  prints only compile errors, failed tests and the totals; the last line names the full log.
- Full runs in several worktrees may go at the same time: tests keep Java preferences in the memory of their JVM
  (`forge.MemoryPreferencesFactory`, aivrelon-185) and never write the store of the system.
- Do not call `scala-cli` with other flags. It keeps one warm build per set of flags: `--server=false`, a new
  `--test-only` pattern or any new flag compiles the whole project again (10–35 s instead of 1–5 s).
- `./build.sh`, `./setup.sh` and `installer.sh` are not checks: they run every test without the compile server and
  replace the app. Run them only when the person asks for a new app.
- Run long commands in the background and let them report back; do not wait with `sleep`.
- `scripts/format.sh` brings the Scala code into the shape of `.scalafmt.conf`; CI fails when a file is out of shape
  (`scripts/format.sh --test`).
- Java is `.tools/jdk25` of the main checkout (`scripts/check.sh` finds it from a worktree too). Without it
  `/usr/libexec/java_home -v 25` quietly answers with Java 24 and the build fails later with `UnsupportedClassVersionError`.
- There is no Mac CI for branches: GitHub checks Linux on every push of `aivrelon-*` and Windows once a week. A green
  `scripts/check.sh --all` is the Mac check before asking to merge.

## 3. Find code without reading everything

- `src/forge/ForgeIde.scala` is the window; its parts are traits `src/forge/Ide*.scala`, one per feature (`IdeEditor`,
  `IdeProjects`, `IdeAssistant`, `IdeRunning`, `IdeMenus` ...). Error marks and completion: `EditorIntelligence.scala`.
  Languages: `JavaCode`, `JavaLazy`, `KotlinLazy`, `WebCode`, `CSharp`, `CodeServer`. Plugins: `src/aivrelon/plugin/`,
  `Plugin*.scala`, `plugin-kit/`, `docs/plugins/`.
- Shared foundations: a thread or a pool only through `Threads`, a program only through `Processes`, a setting only
  through `Settings`, an error that may be dropped only through `Problems.ignore` with its reason. Tests fail otherwise.
- Tests are munit in `test/src/forge/`, usually `<Name>Test.scala` for `src/forge/<Name>.scala`.
- Dependencies and JVM options: the `//> using` lines of `project.scala`.
- Search first (`git grep -n 'def openFile'`), then read the part of the file you need.
- `SPEC.md` is the first prototype and is out of date (for example it still calls Claude with the plan mode). What the
  program does now: the code, `docs/guide.md` and `specs/`.

## 4. Finish a task

- One commit holds the code, the tests, `done.md` and the row in `specs/README.md`. Nothing of the task stays
  uncommitted in the main checkout.
- `done.md`: what changed, the check that ran (command and result), what was not checked.
- Commit titles are in English and start with the branch name: `aivrelon-140: Keep the cursor after Replace`.
- Specifications, documents and plans are in English. The one page in Russian is `README.ru.md`.
- In a worktree, if fetch or push fails with `Host key verification failed`, copy `github_known_hosts` from the main
  `.git` into the worktree's git folder (`scripts/new-task.sh` does it).

## 5. aivrelon itself and IntelliJ IDEA

- Code, tests and Git go through ordinary tools. The person usually uses the screen, and every screenshot costs tokens
  and stays in the conversation.
- Open the aivrelon window only when the task changes something seen in it, and only when the person says the screen is
  free. Prefer a test on `AppSuite`, which starts the window invisibly (see `AppEditingTest`), to pictures.
- What got in the way while using aivrelon goes into one row of [docs/ide-gaps.md](docs/ide-gaps.md): what, what happened,
  status. Working outside aivrelon is normal and is not written down.
- Compare with IntelliJ IDEA only when the person asks. Then: a separate trial project; do not touch or capture the
  person's windows; write only what you saw into [docs/intellij-comparison.md](docs/intellij-comparison.md) and mark
  what you did not check; change no IntelliJ settings; trust a folder only with permission; do not fix a difference
  on your own.

## 6. Repository rules

- Every change of `main` is published as a rolling release by itself ([docs/releases.md](docs/releases.md)), so merging
  is publishing: say so when you ask for permission to merge.
- Merge into `main` and publish a release only with the person's permission.
- `aivrelon` and `aivrelon-plugin-studio` are public (Apache License 2.0): put no passwords, keys, personal data (user
  names in paths included) or other people's files into them. Changes of others come through pull requests and are
  merged only with the owner's approval.
- The other repositories are private: do not make them public. Invite nobody to any of them.
- Mac, Windows and Linux share this one repository, `leralaine/aivrelon`: common code in `src/`, a build script for every
  system (`build-mac.sh`, `build-linux.sh`, `build.cmd`) and checks in `.github/workflows/`. Plugin Studio lives in
  `aivrelon-plugin-studio` (it takes some files from here; run its tests after `sync.sh`).
