# aivrelon-161: done

What changed:
- `src/forge/Debuggers.scala` (new): the debuggers as a class. It holds the debugger of the open project
  (`DebugPanel`), the demo's `DebugSession` with its timer, and the demo's view (state, Pause/Step/Stop, Breakpoint,
  AI Debug Agent, the output and the variables table), built as `area`, which the Debug tab shows. Its surface:
  `debuggable`, `program` (Node.js), `file` (the open file with the debugger of its language), `java`, `start`,
  `pauseOrResume`, `step`, `stop`, `toggleBreakpoint`, `render`, `snapshot` (what the AI reads), `apply` (what the AI
  Debug Agent chose, moved from `IdeAssistant.applyDebugAgentAction`), `close`. It knows the window only through
  `Debuggers.Window` (the project, the open file, its text and caret line, the editor's breakpoints and conditions by
  file name, opening a file at a line, finding and choosing programs, saving first, the status, the log, the AI agent),
  like `DebugPanel.Ide`. The name `Debugging` was taken by the language contract (`LanguageSupport.debugging`).
- `IdeDebugging` is now the holder: `debuggers` with the window's side of `Debuggers.Window`, `debugger` as a short
  name for `debuggers.debugger`, and `IdeDebugging.debuggable` (the languages, as a person reads them).
- Gone from the window: `debugSession` (`ForgeIde`), `debugTimeline` and the demo's widgets (`IdeProjects`), the
  demo's view (`IdeBottomPanel`), `stringColumn` (`ForgeIde`, only the variables table used it) and
  `applyDebugAgentAction` (`IdeAssistant`). `VariableRow` moved to `Debuggers.scala`. The menu, the side bar, the
  terminal's `debug`, the editor's gutter and the Node.js panel call `debuggers.*`; closing the window calls
  `debuggers.close()`, which stops both debuggers.
- The demo's Pause/Step/Stop are made with `Ui.button` now (as every other button of the window): they keep their
  width and show an underscore as a letter.
- `WindowRuleTest`: `Debuggers.scala` is a component read by the rule. `LanguageSupportTest`: `Debuggers` names no
  language.
- `AppDebuggersTest` (new, on `AppSuite`): the Debug tab shows the component's area and, with a project, the project's
  debugger in front of the demo's; without a project the demo stops at a breakpoint set at the caret, steps, stops,
  and its buttons and state follow; the AI agent's actions land on the demo and say what happened; with a project a
  breakpoint goes to the editor and a file without a debugger is refused by name. The window given to the component
  there starts no program.

Checks:
- `scripts/check.sh AppDebuggersTest AppBuildTest WindowRuleTest LanguageSupportTest`: exit 0.
- `scripts/check.sh --all`: 162 suites, 12 skipped, all passed (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: the real window (rules); a real debug session of Java, Python or Node.js through the component (the
debuggers themselves have their own tests: `ScalaDebugTest`, `PythonDebugTest`, `BrowserDebugTest`; `AppBuildTest`
starts Debug from the window).

## Map for the next branch of R1 2.1

Done as components: `VoiceInput` (156), `Downloads` (157), `Appearance` (158), `SettingsPages` (159), `Debuggers`
(161). Next is `IdeRunning` (371 lines): `jvm` (`JvmPanel`), the terminal commands (`configureTerminal`,
`executeTerminal`, `runTerminalProcess`), Run (`runCurrentFile`, `runProgram`, `withMain`, `choose`, `run`,
`runScript`, `runDotnet`, `runWorksheet`, `debugInBrowser`), the project's checks (`analyze`, `offerProjectChecks`,
`installChecks`, `analyzeNow`, `checkProject`) and the texts beside the window (`programs`, `textOf`, `textsBeside`,
`textOrNone`). Its state lives elsewhere: `tests` (`TestPanel`), `runs` (`RunPanel`) and `activeBuild` are in
`IdeProjects`. Split it in two: a `Running` component (Run, the terminal commands, `jvm`, `activeBuild`) and the
checks; `textsBeside`/`textOrNone` belong to the `Workbench` model of `IdeProjects` and may stay on the window until
then. `Debuggers.Window.programs/choose` are forwarded to `IdeRunning` today and will point at the new component.
Then the editor group (`IdeCompletion`, `IdeCodeNavigation`, `IdeRefactoring`, `IdeEditor`), then `IdeProjects` with
a `Workbench` model without JavaFX.
