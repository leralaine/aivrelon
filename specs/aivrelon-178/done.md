# aivrelon-178: done

F2 (what a run may do), F3 (project recipes) and R-0.4 of F0 (Build and restart) of the roadmap
(`specs/aivrelon-175/roadmap.md`). `requirements.md` holds the criteria in the numbering `Specs` reads; the tests name
them with `spec: aivrelon-178/AC-…`, so the Feature Passport can prove this feature.

What changed:

- **`RunScope`** (F2). A scope: folder, commands, network, environment variables, more writable folders. The sandbox of
  the system is found once: `sandbox-exec` on macOS (tried once, since aivrelon may itself run in a sandbox), `bwrap`
  on Linux when it may make namespaces (tried once), none on Windows. The macOS profile denies writes outside the
  scope and, without `network`, the network beyond this computer (local sockets stay open for build servers); bubblewrap
  binds the same folders over a read-only system and adds `--unshare-net`. Variables are cut to the declared names
  everywhere, with or without a sandbox. `describe` gives the words shown before a run, with a warning when there is no
  sandbox; `blocked` turns a run the sandbox held into words that name `writable` and `network`; `asks` tells
  installing, outside services and publishing apart from the words of a command. `ToolRun`, `AffectedTests.run` and
  `Battle.tests` take a scope, so the tests the pipeline finds run in the sandbox too.
- **`Recipes`** (F3). `.aivrelon/recipes.toml` with `start`, `check`, `check-all`, `format`, `build` and their keys
  (`docs/recipes.md`), read by a small TOML reader that names the line of a mistake. Without the file, commands of
  `AGENTS.md`, `CLAUDE.md`, `README` and `CONTRIBUTING.md` are proposed, one per step, only when their script exists.
  `Approvals` keeps approved recipes one by one per project, by everything the recipe says: a new or changed recipe
  runs nothing before the person approves it, and approving one approves no other (AC-2.3.1). A run: through `Processes` in the given folder, inside the recipe's scope, output into a log under
  `~/.aivrelon/logs`, the exit code decides, the last 40 lines are shown with the log (or the log the recipe names by
  its `log` pattern); it shows in the Tasks panel and can be stopped there, by the window's Stop or by the pipeline's
  Stop; `minutes` ends one that hangs. Full runs (`check-all`, `full = true`) take a file lock per project (a worktree
  or a working copy counts as its main checkout), so two never run at once, also from two aivrelons. A `tests` pattern
  (with `suite`) gives test names and results; the Passport runs the check recipe with `{tests}` and links criteria to
  them.
- **Pipeline**: `Run.scope` is kept in the run's JSON. **Allow tests** first shows the scope (the check recipe's, or the
  found tests'), warns and marks the question as a risk without a sandbox, and keeps the scope; no keeps tests off. A
  run from before shows it at its next Run. Allowing approves the check recipe it shows, and no other. Apply runs the
  check recipe instead of the found tests when the project has one, in the scope the task accepted (writable folders
  inside the project move to the working copy); an unapproved one, one that installs, reaches outside or publishes, or
  one that asks for other rights than the accepted scope stops apply without asking the AI again. The journal says how
  the checks are held. Declared writable folders that are not there yet are made before a sandboxed run.
- **Tools → Project Recipes…** (`RecipesWindow`): proposals to confirm and save, the whole file to approve, a Run
  button per recipe (start asks a title), the question before a recipe that is asked for apart, one warning per window
  without a sandbox, the end of the output and **Open the whole log**.
- **Build → Build and Restart aivrelon…** (`SelfBuild`), only for a checkout of aivrelon (its `project.scala`,
  `src/forge/ForgeIde.scala` and build script). It saves the open files, asks first (the build replaces the app it
  makes), runs the build recipe beside the window (a full check), finds the new program from the build's `Built:` line,
  starts it with `AIVRELON_STARTED` naming a file, and ends this window only once the new build wrote that file after
  showing its window (unsaved changes are asked about as a close does). A failed build, a new build that ends at its
  start or stays silent for 120 s leaves the person in the running one, with the reason in the Output tab.
- **aivrelon's own recipes**: `.aivrelon/recipes.toml` (`scripts/new-task.sh`, `scripts/check.sh {tests}`,
  `scripts/check.sh --all`, `scripts/format.sh`, `./build.sh`/`build.cmd`). `.aivrelon/.gitignore` is now
  `*` and `!recipes.toml` wherever aivrelon writes it, and saving recipes adds the second line to an older one.
  `scripts/check.sh` passes `-v` to munit when it runs named suites, so the log names every test for the Passport; its
  printed summary filters those lines out and stays as before.
- `docs/recipes.md` (new) and `docs/guide.md` (Tools of a task, Build).

Checks:

- `scripts/check.sh RunScope Recipes RecipesWindow SelfBuild PipelineWork PipelineWindow AppRecipes`: exit 0.
  `RunScopeTest` ran the real macOS sandbox: a write beside the copy failed and was named.
- `sandbox-exec` with the profile of aivrelon's check recipe around `scripts/check.sh Recipes`: exit 0 (the warm build
  server and the caches work inside it).
- `scripts/check.sh --all` under the shared lock on b36b13b: exit 0, 182 suites, 15 skipped. (A first run on 8cde42c had
  one failure in `NewWindowTest`, in session memory kept in Java prefs: another session's tests wrote the prefs at the
  same time. It passed when run alone, and passed again in the full run above.)

Codex review of 8cde42c (three remarks, all fixed): approval per recipe instead of the whole file; writable folders
made before the sandbox starts; the task's accepted scope enforced for recipe checks.

Codex review of 9c1d190 (three remarks, all fixed): turning Allow tests off forgets the accepted scope, so turning it on
again shows the scope as it is then; recipe programs are found in the tool folders aivrelon knows (as `ToolRun` finds
them) and get that PATH; the Passport asks before it runs a recipe where there is no sandbox. Checked with
`scripts/check.sh RunScope Recipes RecipesWindow PipelineWork PipelineWindow AppRecipes SelfBuild`: exit 0 (one run
had `RecipesWindowTest` lose a Java prefs write while other worktrees ran tests; it passed alone). Review rounds stop
here.

Not checked:

- Build and Restart with the real `./build.sh` (it runs every test and replaces the app in `release/`): the test drives
  it with a stand-in build and a stand-in new program. Whether the whole Mac build (swiftc, jpackage, codesign) works
  inside the sandbox profile was not tried; `writable` of the build recipe names the folders it is known to write.
- bubblewrap on Linux: this Mac has none; the Linux CI has none either, so `RunScopeTest` checks the no-sandbox words
  there and the real sandbox only on macOS.
- A build server started inside the sandbox keeps that sandbox for later runs (written in `docs/recipes.md`).
