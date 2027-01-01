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
