# aivrelon-178: Run scope, project recipes and Build and restart

Problem: a task made in aivrelon runs code that may do anything the person can, finds tests by itself instead of the
project's own commands, and cannot build aivrelon itself. F2, F3 and R-0.4 of the roadmap
(`specs/aivrelon-175/roadmap.md` on branch `aivrelon-175`).

What changes:

- `RunScope` (F2): the declared scope of a run (folder, commands, network, environment variables), the sandbox of the
  system (`sandbox-exec` on macOS, `bwrap` on Linux when it can make namespaces, none on Windows) and the words that
  show it. `ToolRun`, `AffectedTests.run` and `Battle.tests` take a scope; the pipeline keeps the scope in the run.
- `Recipes` (F3): `.aivrelon/recipes.toml` with start, check, check-all, format and build; proposals from `AGENTS.md`,
  `CLAUDE.md` and `README`; approval of the file's text; a run through `Processes` in the working copy, inside the
  scope, in the Tasks panel, stoppable, one full check per project at a time; the exit code decides; the end of the
  output is shown and the whole log is linked; a test pattern gives the Passport its test names.
- `RecipesWindow`: Tools → Project Recipes…
- `SelfBuild` (R-0.4): Build → Build and Restart aivrelon…, only for a checkout of aivrelon.
- `.aivrelon/recipes.toml` of aivrelon itself; `.aivrelon/.gitignore` lets the recipes into Git.

Requirements (copied from the roadmap; every one is implemented here):

- R-2.1 Every run of a task has a declared scope: folder, command, network, environment variables.
  - AC-2.1.1 The scope is shown before the first run of a task and kept in the task.
  - AC-2.1.2 Installing dependencies, touching outside services and publishing are asked for apart.
- R-2.2 The scope is enforced where the system can, and said where it cannot.
  - AC-2.2.1 On macOS the run goes through the system sandbox profile. On Linux it goes through a namespace sandbox when
    one is installed. A test writing outside the copy fails with a clear message.
  - AC-2.2.2 Where no sandbox is available (Windows, or none installed), aivrelon says so before the run. The person may
    go on without it.
- R-2.3 Text of the repository, logs and answers is data.
  - AC-2.3.1 A command found in a file, a log or an answer never runs without the person's approval.
- R-3.1 A project can name its commands for these steps: start a task, check, check everything, format, build.
  - AC-3.1.1 They are read from `.aivrelon/recipes.toml` of the project, in Git. Without the file, aivrelon proposes
    recipes found in `AGENTS.md` or `README`, and the person confirms them.
  - AC-3.1.2 A recipe runs through `Processes` in the task's working copy, with the scope of F2.
- R-3.2 The result of a check recipe is read as a result.
  - AC-3.2.1 The exit code decides pass or fail. The output shown is its end, with a link to the full log.
  - AC-3.2.2 A recipe may give a pattern for test names and results. Then the Passport links criteria to those names.
- R-3.3 A long recipe runs beside the window.
  - AC-3.3.1 It shows in the task queue and can be stopped. Two full checks of one project never run at once, because
    tests share Java preferences.
- R-0.4 aivrelon can build its own checkout and start the new build.
  - AC-0.4.1 "Build and restart" runs the project's build recipe (F3). It keeps the running app until the new one
    starts, and goes back to the running app when the build fails.
  - AC-0.4.2 It is offered only for a checkout of aivrelon itself, and asks first, because it replaces the installed app.

How we check (tests by name, `scripts/check.sh RunScope Recipes RecipesWindow SelfBuild PipelineWork PipelineWindow`):

- `RunScopeTest`: a check that writes beside the copy; with the sandbox the file is not written and the run names the
  reason (AC-2.2.1); without one the words say so before the run (AC-2.2.2); variables are cut to the declared ones;
  install, outside and publish commands are told apart (AC-2.1.2); the scope goes through JSON (AC-2.1.1).
- `RecipesTest`: parse and refuse a recipes file; proposals from `AGENTS.md`; a shell-script recipe that passes, fails
  and hangs (stopped), with its tail and log; two full checks never at once; test names from a pattern; the check of a
  working copy refused before approval (AC-2.3.1); the recipes file of aivrelon itself reads.
- `PipelineWorkTest`: apply uses the check recipe instead of the found tests; an unapproved recipe stops apply without
  asking the AI again; the scope is in the journal.
- `PipelineWindowTest`: allowing tests shows the scope first and keeps it in the run; no keeps tests off.
- `RecipesWindowTest` (UiSuite): proposals saved and approved, a changed file asked again, a run shows its tail and log.
- `SelfBuildTest`: only a checkout of aivrelon; the program from the build's words; a failed build keeps the running
  app; a new build that starts says so; one that ends at its start is reported.
