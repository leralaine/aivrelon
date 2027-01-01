# aivrelon-163: Project analysis as a component of the window (R1 2.1)

Problem: `IdeRunning` still holds the project's analysis (Analyze Code, the project checks, the compiler's check of a
language, the analyzer before a start) as part of the window trait, so it cannot be made or tested without the window.

What changes: a component `ProjectAnalysis` with the code of `IdeRunning`, held by `IdeRunning.analysis`, window through
`ProjectAnalysis.Window` (it writes `analyzerProblems`/`projectProblems` through setters until the `Workbench` model owns
them). The Code menu and the launcher's `whenClear` call it. The terminal's commands are the next branch.

How we check: `AppProjectAnalysisTest` (new, on `AppSuite`), `WindowRuleTest`, `LanguageSupportTest`, `AppLauncherTest`,
`AppProblemsTest`, `AppMenuTest`; `scripts/check.sh --all`; `scripts/format.sh --test`.
