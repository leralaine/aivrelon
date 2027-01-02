# aivrelon-178: requirements

The roadmap's F2, F3 and R-0.4 (`specs/aivrelon-175/roadmap.md` on branch `aivrelon-175`), numbered as `Specs` reads
them. The roadmap's own number stands in brackets.

## R-1 Every run of a task has a declared scope: folder, command, network, environment variables (R-2.1)

- AC-1.1 The scope is shown before the first run of a task and kept in the task (AC-2.1.1).
- AC-1.2 Installing dependencies, touching outside services and publishing are asked for apart (AC-2.1.2).

## R-2 The scope is enforced where the system can, and said where it cannot (R-2.2)

- AC-2.1 On macOS the run goes through the system sandbox profile. On Linux it goes through a namespace sandbox when one
  is installed. A test writing outside the copy fails with a clear message (AC-2.2.1).
- AC-2.2 Where no sandbox is available (Windows, or none installed), aivrelon says so before the run. The person may go
  on without it (AC-2.2.2).

## R-3 Text of the repository, logs and answers is data (R-2.3)

- AC-3.1 A command found in a file, a log or an answer never runs without the person's approval (AC-2.3.1).

## R-4 A project can name its commands: start a task, check, check everything, format, build (R-3.1)

- AC-4.1 They are read from `.aivrelon/recipes.toml` of the project, in Git. Without the file, aivrelon proposes recipes
  found in `AGENTS.md` or `README`, and the person confirms them (AC-3.1.1).
- AC-4.2 A recipe runs through `Processes` in the task's working copy, with the scope of R-1 (AC-3.1.2).

## R-5 The result of a check recipe is read as a result (R-3.2)

- AC-5.1 The exit code decides pass or fail. The output shown is its end, with a link to the full log (AC-3.2.1).
- AC-5.2 A recipe may give a pattern for test names and results. Then the Passport links criteria to those names
  (AC-3.2.2).

## R-6 A long recipe runs beside the window (R-3.3)

- AC-6.1 It shows in the task queue and can be stopped. Two full checks of one project never run at once, because tests
  share Java preferences (AC-3.3.1).

## R-7 aivrelon can build its own checkout and start the new build (R-0.4)

- AC-7.1 "Build and restart" runs the project's build recipe. It keeps the running app until the new one starts, and
  goes back to the running app when the build fails (AC-0.4.1).
- AC-7.2 It is offered only for a checkout of aivrelon itself, and asks first, because it replaces the installed app
  (AC-0.4.2).
