# aivrelon-161: Debugging as a component of the window (R1 2.1)

Problem: `IdeDebugging` was a mixin of `ForgeIde` that reached into the window's fields; the demo debugger's state
(`debugSession`, `debugTimeline`) and its view (label, buttons, variables) were scattered over `ForgeIde`,
`IdeProjects`, `IdeBottomPanel` and `IdeAssistant`.

What changes: a class `Debuggers` holds the project's `DebugPanel`, the demo's `DebugSession` with its timer and view,
and the actions (start, pause or resume, step, stop, breakpoint, debug a file or a Java program, the AI agent's
actions). It knows the window only through `Debuggers.Window`. `IdeDebugging` becomes its holder.

How we check: `AppDebuggersTest` (new, on `AppSuite`), `AppBuildTest` (Debug finds main as Run does),
`WindowRuleTest` (the component is read by the rule), `LanguageSupportTest` (no language named in it);
`scripts/check.sh --all`.
