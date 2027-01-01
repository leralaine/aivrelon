# aivrelon-162: Running as a component of the window (R1 2.1)

Problem: `IdeRunning` (371 lines) mixed Run, the project's analysis and the terminal's commands into the window, with
direct access to every field of it.

What changes: Run moves into a class `Launcher`: the open file or the program of the project, the programs found
beside the window, the program chosen and remembered, the scripts of Node.js, a .NET project, a Scala worksheet, a page
in the browser, and the JVM tab. It knows the window only through `Launcher.Window`. `IdeRunning` holds it and keeps
the analysis and the terminal's commands, which move in the next branch.

How we check: `AppLauncherTest` (new, on `AppSuite`), `AppDebuggersTest` (Debug finds programs through the launcher),
`AppBuildTest`, `WindowRuleTest` (the component is read by the rule); `scripts/check.sh --all`.
