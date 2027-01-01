# aivrelon-163: done

What changed:
- `src/forge/ProjectAnalysis.scala` (new): the project's analysis as a class, with the Run panel (`RunPanel`, to
  install project checks) and `Ui` in its constructor and the window behind `ProjectAnalysis.Window` (the project, the
  files and the modules turned on, the texts beside the window, the setting "analyze before a start", the trust of the
  folder, the two lists `analyzerProblems` and `projectProblems` with setters, Problems, the inspections, saving, the
  restart of the code help after an install, the compiler's check, the tabs and the status). Its surface: `analyze`,
  `now` (Analyze Code), `whenClear` (a start that waits for the analyzer), `offer`, `install` (project checks), `check`
  (the compiler's check of a language). The code is that of `IdeRunning`; `analyzeNow`, `offerProjectChecks`,
  `installChecks` and `checkProject(language)` got the shorter names above. `install` says "Open a project folder
  first" itself, which the Code menu said before.
- `IdeRunning` holds `analysis`; the Code menu (Analyze Code, Check <language> Project, Install <name> Checks) and the
  launcher's `whenClear` call it. `IdeRunning` keeps the terminal's commands (next branch) and the texts beside the
  window.
- `WindowRuleTest`: `ProjectAnalysis.scala` is a component read by the rule. `LanguageSupportTest`: it names neither a
  language nor the extension of its files.
- `AppProjectAnalysisTest` (new, on `AppSuite`): Analyze Code lists the analyzer's leak through the window, shows
  Problems and says how much it found; a start goes at once with the analyzer off or without a project, and after the
  analyzer when it found nothing; what was found for a project that is no longer open is dropped (the test counts the
  window's reads of the project instead of waiting for a time); the compiler's check of a language needs a project
  with files of it. The window given to the component keeps the problems in its own lists and runs no check.
- Merged `origin/aivrelon-162` at `a2352bf` (the stack with `main`, R2+R8): `specs/README.md` keeps every row.

Checks:
- `scripts/check.sh AppProjectAnalysisTest AppLauncherTest WindowRuleTest LanguageSupportTest AppProblemsTest
  AppMenuTest` after the merge: exit 0.
- `scripts/check.sh --all` after the merge: 172 suites, 15 skipped, all passed (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: the real window (rules); the question "likely problems before the start" and the offer to install project
checks (dialogs that wait; the code is as it was); a real install or run of project checks or of a compiler's check
(the test window runs none).

## Map for the next branch of R1 2.1

Next: the Output tab with the aivrelon shell as one component (`OutputTab`; the names `Shell`, `TerminalView`,
`TerminalParser` and `TerminalCommand` are taken): `terminalOutput`/`terminalInput` (vals of `IdeProjects`), their
set-up in `IdeBottomPanel.createBottomPanel`, `appendTerminal` (in `ForgeIde`, called by `Downloads`, `IdeSides`,
`IdeProjects.runChecks`, the start message), and from `IdeRunning` `configureTerminal`, `executeTerminal`,
`runTerminalProcess`. `IdeAssistant` reads the output's text (give it `text`). After that `IdeRunning` holds only the
components and `textsBeside`/`textOf`/`textOrNone`; then the editor group, then `IdeProjects` with `Workbench`.
