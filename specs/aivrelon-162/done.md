# aivrelon-162: done

What changed:
- `src/forge/Launcher.scala` (new): Run as a class, with the Run panel (`RunPanel`), `Ui` and the preferences in its
  constructor and the window behind `Launcher.Window` (the project, the open file, the files and the modules turned
  on, the texts beside the window, the Node.js packages and .NET projects, saving, the analyzer's go-ahead, the .http
  request, the browser and the debugger of a page, the folder typed for a Flight Recorder file, the AI's look at the
  JVM, the tabs and the status). Its surface: `current` (the window's Run: the open file or the program of the
  project), `program`, `programs`, `withMain`, `choose`, `script`, `dotnet`, `run`, `models`, `inBrowser`,
  `worksheet`, `jvm` (the JVM tab), `close`. The code is that of `IdeRunning`; `runCurrentFile`, `runProgram`,
  `runScript`, `runDotnet`, `debugInBrowser`, `runWorksheet` and `projectModels` got the shorter names above. The
  names `Running` and `Debugging` are taken by the language contract, hence `Launcher`.
- `IdeRunning` holds `launcher` and keeps, for the next branch, the project's analysis (`analyze`, the project checks,
  `analyzeNow`, `whenClear`, `checkProject(language)`), the terminal's commands and the texts beside the window
  (`textOf`, `textsBeside`, `textOrNone`, which belong to the `Workbench` model of `IdeProjects`).
- Callers: the Run menu, the side bar, the editor's context menu, the terminal's `run`, the .NET panel's Run, the JVM
  tab, the AI Debug Agent (`launcher.jvm.text`) and `Debuggers.Window.programs/choose` call `launcher.*`; closing the
  window calls `launcher.close()` (the JVM tab's work).
- `WindowRuleTest`: `Launcher.scala` is a component read by the rule. `LanguageSupportTest`: `Launcher` names no
  language (it checked `runProgram`, `run` and `runWorksheet` of `IdeRunning` before).
- `AppLauncherTest` (new, on `AppSuite`): the window's launcher finds the programs of the project beside the window;
  of several programs the one remembered for the project starts, one alone without a question (preferences in
  `MemoryPreferences`); a file that is no program in a project with none says so after the analyzer; a request file
  is sent, not run; without a project or with the module off nothing starts and the status says why. The window given
  to the component there starts no program and saves nothing.

Checks:
- `scripts/check.sh AppLauncherTest WindowRuleTest AppDebuggersTest AppBuildTest`: exit 0.
- `scripts/check.sh --all`: the first run failed one test of `LanguageSupportTest` (it read `runProgram` from
  `IdeRunning`); after the fix 163 suites, 12 skipped, all passed (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: the real window (rules); the question "Which program?" with several programs and nothing remembered (a
dialog that waits; the branch kept its code as it was); a real program started through the launcher (`RunPanelTest`
runs programs of the Run panel).

## Map for the next branch of R1 2.1

Done as components: `VoiceInput` (156), `Downloads` (157), `Appearance` (158), `SettingsPages` (159), `Debuggers`
(161), `Launcher` (162). Next: the rest of `IdeRunning` as two components:
- the project's analysis (`analyze`, `installedChecks`, `analyzed`, `projectChecks`, `offerProjectChecks`,
  `installChecks`, `analyzeNow`, `whenClear`, `checkProject(language)`): it writes `analyzerProblems` and
  `projectProblems` (vars of `IdeProjects`, also written by `IdeEditor`) and calls `showProblems`, `inspections`,
  `trust`, `help.restart`, `scheduleDiagnostics`, `runChecks`; give it setters for the two lists in its window trait
  until the `Workbench` model owns them;
- the terminal's commands (`configureTerminal`, `executeTerminal`, `runTerminalProcess`), best together with the
  terminal part of `IdeBottomPanel` (`terminalOutput`, `terminalInput`, `appendTerminal`).
Then `IdeRunning` holds only the components and `textsBeside`/`textOf`/`textOrNone`. After that the editor group
(`IdeCompletion`, `IdeCodeNavigation`, `IdeRefactoring`, `IdeEditor`), then `IdeProjects` with a `Workbench` model
without JavaFX.
