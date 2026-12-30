# aivrelon-137: the plan for every finding of the UI/UX audit

Asked on 30.12.2026: this task fixes every finding of the UI/UX audit of `main` (`docs/ui-ux-audit.md`, 35 findings:
1 blocker, 4 critical, 17 serious, 13 minor), the smallest ones too. Stage 1 is done; the others follow in this
order, one commit each, `scripts/check.sh <suites>` after each and `scripts/check.sh --all` before asking to merge.
A box is ticked when its finding is fixed and checked.

Every finding gets a test first where a test can see it (munit for logic, `AppSuite` for the window, as
`AppProblemsTest` does). What only an eye can judge (colour, clipping, a glyph) gets a number in a test where there is
one (contrast through `Theme.contrast`, sizes from the scene graph) and a look in the window in stage 9, only when the
person says the screen is free.

Places are those of this branch on 30.12.2026; read them again before editing.

## Stage 1. Honest diagnostics (findings 1, 2, 3, 8, 9 in part) — done, not committed

- [x] 1 No ready fix for "Unclosed bracket" (`EditorIntelligence.scala`). `EditingFixTest`, `ServicesTest`.
- [x] 2 Syntax errors of javac without Java Code Help; the checker line with Install… and Not now; an empty list says
  who looked (`JavaCode.syntax`, `CheckerState`). `JavaCodeTest`, `ChecksTest`, `AppProblemsTest`.
- [x] 3 Errors of Maven, javac, Gradle and kotlinc from a failed run, Build task or test run go to Problems
  (`Checks.jvm`, `buildEnded`); Quick Fix is off on an empty list. `ChecksTest`, `RunPanelTest`, `AppProblemsTest`.
- [x] 8 Quick Fix fixes the selected row and says "Fix line N"; Alt+Enter only the caret line.
- [x] 9 (part) A mark before the line number with the words of the problem.
- [x] Commit stage 1 before stage 2 starts (12834ce).

## Stage 2. The rest of diagnostics (findings 9, 30, 31)

- [x] 9 The place of an error is underlined, not only its line: the column range of each problem is laid over the
  code's colours with the overlay that already underlines names (`Naming.overlay`, applied at `IdeEditor.scala:413`),
  classes `error-underline` and `warning-underline`. Test: `AppProblemsTest` "an error is underlined at its column".
- [x] 30 One format for every row of Problems (`IdeBottomPanel.scala:54-65`): `file:line:column  message —
  suggestion  (source)`, the open file named too, the column always there. The text moves into a pure function. Test:
  unit test of the row of a plain, a server, a build and a lint problem.
- [x] 31 The completion list stays inside the editor (`CompletionList.scala:63-67` shows its `Popup` at the caret and
  never limits it): it moves left or above the caret when it would cross the editor's right or bottom edge, so it
  does not cover the assistant panel. The placement is a pure function of the caret, the list's size and the editor's
  bounds. Test: `CompletionTest` for the placement near each edge.

## Stage 3. The build tool comes from the project (findings 4, 6, 7, 15, 27)

- [x] 4 The Build panel takes the tool of the open project. Detection exists already
  (`IdeViews.scala:420`: `BuildTool.values.find(BuildService.descriptorExists(_, root))`, `BuildAndThemes.scala:42`)
  but runs only when a task starts from the menu; the panel shows `state.tool` (`IdeSides.scala:313-314`) and a
  listener copies every change of it in (`IdeAppearance.scala:208`). One function `projectTool` used by the panel,
  the menu and a project being opened; the preset's tool only when the project has none; a tool chosen by hand in the
  panel is kept for that project. The setting "Usual tool" then says the truth (`IdeSetup.scala:357`). Tests: unit
  test of `projectTool` on folders with `pom.xml`, `build.gradle.kts`, `pyproject.toml`, `package.json`, `*.csproj`,
  `project.scala`, none; `AppSuite` on a Maven project with the Python preset shows Maven.
- [x] 6 No preset puts away Tests and Debug: the tabs of a preset are the 7th argument of `make`
  (`Presets.scala:183`), `always` (`:180`) has neither, so every preset loses them, also those that promise tests
  (Python developer `:216-225`, Scala developer `:303-312`, Java · Backend `:325-335`). Tests and Debug go into
  `always`. Test: `PresetsTest` "every preset keeps Tests and Debug".
- [x] 7 With two presets checked the tool, framework and starter are not taken silently from the first
  (`Presets.scala:565-567`, `headOption`): when they differ the presets window shows the choice in its right column
  ("Build tool: Maven, from Java · Backend" with a menu of the others), and an open project decides first (finding 4).
  `PresetsTest:74` pins the old way and changes. Test: `PresetsTest` on two presets with different tools.
- [x] 15 Debug finds the program the way Run does: `debugFile` (`IdeDebugging.scala:57` refuses without an open file
  that has `main`) uses `programs` (`IdeRunning.scala:196`, `FindMain.in`, then `choose`) as `runProgram`
  (`IdeRunning.scala:183`). Test: `AppSuite` on a project whose open file has no `main`: Debug picks the same target
  as Run (the start of the debugger is stubbed).
- [x] 27 Build panel words without jargon (`IdeSides.scala:341-344`): "Runs the project's own tool. It needs its
  project file: pom.xml, build.gradle, pyproject.toml…". "Project directory" (`:351`, a separate `projectPathInput`)
  shows the open project and is cut at its start, so the project's name stays seen, the whole path as a tooltip.
  Test: `AppSuite` reads the words and the field.

## Stage 4. Search and navigation (findings 11, 12, 16, 18, 34)

- [x] 11 A find bar above the editor instead of the modal prompt (`IdeFiles.scala:125-146`, `findInFile`) and the
  Replace dialog (`:147-164`): it stays open, counts "3 of 7", marks every match, Enter and Shift+Enter go to the next
  and the previous, Esc closes it and keeps the caret at the match; Replace and Replace all, with "Replaced 5"; the
  replacement may have several lines. The search itself is a pure function over the text (matches as ranges).
- [x] 12 One Match case toggle for finding and replacing, off by default for both (`TextTools.find` at
  `AppMenu.scala:154-160` ignores case, `replaceAll` at `:165-166` does not), with Whole word and Regex beside it.
  Tests for 11 and 12: `AppMenuTest` (TextTools) for counts, case, whole word, regex and replacing; `AppSuite` "the
  find bar counts, moves and replaces" with ⌘F, Enter, Shift+Enter and Esc.
- [x] 16 ⌘K: opening a result clears the search and the tree's filter (`IdeSides.scala:40-42`; only Esc clears it now,
  `:46`; the filter is built in `refreshFileTree`, `IdeSides.scala:224-266`); no match shows a row "Nothing found for
  …". Test: `FileTreeTest` for the empty state; `AppSuite` for the clearing after Enter.
- [x] 18 Go to Line (`IdeMenus.scala:169`, `Shortcut+L`; `goToLine` and `showLine` at `IdeViews.scala:142-150`): find
  out why ⌘L did not reach the window in the audit and make the key work (a second key if the system keeps ⌘L, both
  shown in the menu); a line past the end says "Line 100 does not exist, went to 27" in the status, which also
  replaces the words of an earlier find. Test: `AppSuite` through the key event and the menu entry.
- [x] 34 Find in Files (`FindWindow.scala:46-51`, one string `file:line   text`): results grouped by file, the file
  once as a header with its count, the match bold in its line; "By code structure" (`:40`) gets a line under it with
  an example of `$a$`, not only a tooltip. Test: `FindInFilesTest` for the grouping, `AppSuite` for the rows.

## Stage 5. Light theme, sizes and the window (findings 5, 10, 13, 14, 23, 28, 29)

- [x] 5 The terminal is readable in every theme. Its background is `-forge-console` (`styles.css:263`; translucent
  white in light themes, `Theme.scala:283`) but its text is `-forge-code-text` (`.terminal-sample`, `styles.css:266`),
  which follows the editor (`Theme.scala:252`), so a light window with a dark editor gives light text on light. A
  `console-text` colour made readable against the console's background, read by `TerminalView.draw`
  (`TerminalView.scala:178-181`; `dark` at `:162` follows it). Test: `ThemeTest` "console text has 4.5:1 on the
  console" over every theme, light and dark.
- [x] 13 Link buttons (`.link-button`, `styles.css:46`) and `.accent-text` have 4.5:1 wherever they stand:
  `accentText` (`Theme.scala:246`) is made readable against `solid` only; it must hold against the window's background
  and the translucent panels over it too (the lightest of them). Test: `ThemeTest` over every theme, light and dark.
- [x] 14 The close button of a tab gets a target of at least 24×24 (`styles.css:133` sets only a colour; tabs are at
  least 24 high, `:124`) by padding around the cross. Test: `AppTabsTest` measures the button's bounds.
- [x] 10 Nothing is cut at the smallest window (1100×700, `ForgeIde.scala:132-133`): the lower panel (`Docks.scala:69`,
  min 135; `:26-29` give it the free space) gives way first and the status bar (`styles.css:176`, 28 high,
  `IdeBottomPanel.scala:139-142`) keeps its height. Test: `AppSuite` sets 1100×700 and checks the status bar lies
  wholly inside the scene.
- [x] 23 "…" drawn as two dots: the words already use "…" ("Edit services…" `RunPanel.scala:70, 210`, "React…"
  `SetupWindow.scala:72`) and nothing sets `-fx-text-overrun`, so the cause is the font "System" (`styles.css:5`) or a
  label one pixel too narrow cutting it. Find which (a test renders the label and compares its width with the
  text's), then fix there: a font with the glyph, or the label's minimum width. Look in stage 9.
- [x] 28 Git changes (`GitPanel.scala:178-185`, both labels may shrink to 0): the file name keeps its width, the path
  gives way and is cut at its start, the whole path as a tooltip. Test: `GitPanelTest`.
- [x] 29 The project tree (`fileTree`, a `TreeView[String]` without a cell factory, `IdeProjects.scala:866`): a cell
  factory that ends a cut name with "…", gives the whole path as a tooltip and leaves no horizontal scroll bar at the
  usual width. Test: `FileTreeTest` or `AppSuite` on a long name.

## Stage 6. Words, names and menus (findings 19, 20, 21, 24, 25, 26, 32, 35)

- [x] 19 Logs keep one record per line: `appendLog` (`ForgeIde.scala:359-362`) ends every record with its line end.
  Test: `AppSuite` two records give two lines.
- [x] 20 The start page says what is true about the assistant: `StartPage.scala:44` always says it stays off, while
  `refreshAiVisibility` (`IdeAssistant.scala:421-425`) shows the panel when it is on; `StartPage.content` gets the
  state and says "The assistant is on: …" or "… stays off until you choose one". Test: `AppSuite` both ways.
- [x] 21 One name for one window: "Settings" in the menu (`IdeMenus.scala:88`), the toolbar ("Configure",
  `IdeSides.scala:70`), the rail ("Modules & Settings", `:135`) and the title ("Configure", `IdeSetup.scala:524`);
  "My Setup…" and "Presets…" (`IdeMenus.scala:89-90`, title "My setup", `SetupWindow.scala:356`) stay as sections and
  say so; "Open Project…" in the menu instead of "Open Folder…" (`IdeMenus.scala:72`) as on the start page
  (`StartPage.scala:27`). Test: `AppMenuTest` and `AppSuite` read the names.
- [x] 24 Shortcuts are written as macOS writes them: "⌘⌫", not "⌘Back_Space" (`TreeMenu.scala:311`, set at `:270`),
  through one helper for every key name used in menus. Test: `TreeMenuTest`.
- [x] 25 The cards of the start page have a title and a smaller muted line under it: `StartPage.card`
  (`StartPage.scala:18-22`) puts both into one text with "\n"; two labels as the button's graphic. Test: `AppSuite`
  reads two labels with different classes.
- [x] 26 The macOS application menu gets About aivrelon and Settings… (⌘,). JavaFX has no API for it
  (`AppMenu.scala:79` uses the system menu bar; About is in Help `IdeMenus.scala:308`, Settings in File `:88`):
  `java.awt.Desktop` About and Preferences handlers, checked that they start no second toolkit problem on Mac; Help
  and File keep their entries for Windows and Linux. Test: a test that the handlers are set when the platform has
  them; the look in stage 9.
- [x] 32 Appearance (`IdeSettings.scala:270-295`): one heading "Theme" (now twice); Darkness and Theme strength get a
  line each saying what they change; the note at `:295` goes under the controls it speaks of; Liquid Glass in its own
  group. Test: `AppSuite` reads the headings of the section.
- [x] 35 Applying a preset does not stall the window ("The window did not answer", `Watchdog.scala:49`): `settle`
  and `state.setup_=` (`IdeSetup.scala:18-23`, `IdeState.scala:73-89`) set every language, panel and tab one by one and
  each listener rebuilds the window; the changes are made as one, and the window is rebuilt once. Test: a test that
  counts the rebuilds when a preset is applied (one), and `WatchdogTest` stays green.

## Stage 7. Rail, plugins and Git (findings 17, 22, 33)

- [x] 17 The plugin catalog is no dead end (`PluginPage.scala:209-210`, only "The catalog is empty."): the window says
  why (not read yet, no network, nothing published), offers Try again, and says where else plugins come from (a file,
  `docs/plugins/`). Test: `PluginTest` on an empty and an unread catalog.
- [x] 22 The rail: the four task tools (`IdeSides.scala:111-116`: Agents and Battle, Flight Recorder, Live Backend Map,
  Workflows) open windows and do not switch panels, so they move under a divider at the bottom of the rail, apart from
  the panels, and stay in the Tools menu; their icons (`Ui.scala:88-92`; "map" and "workflow" look alike, "flight" is
  a clock) get shapes of their own. Test: `AppSuite` reads the rail's groups.
- [x] 33 Commit is disabled while the message is empty (`GitPanel.scala:98`; `:583` disables it only without changes;
  `save` at `:316-320` answers in the status bar), and the empty field shows "Write a commit message". Test:
  `GitPanelTest`.

## Stage 8. Documents

- [x] `docs/ui-ux-audit.md` comes into the branch, each finding with the stage that fixed it.
- [x] `docs/ide-gaps.md`: the rows the audit found again (the status bar at 1100×700, Find, Go to Line) get
  "aivrelon-137" in their status.
- [x] `docs/guide.md`: the checker line, Quick Fix of the selected row, build errors in Problems, the find bar, the
  build tool from the project, the names of Settings.
- [x] `done.md` for every stage, the row in `specs/README.md`.

## Stage 9. Check

- [ ] `scripts/check.sh --all` and `scripts/format.sh --test`. `ReformatTest` needs `resources/ktfmt/ktfmt.jar.bin`
  (`tools/FetchKtfmt.scala`); without it the one failure is written down.
- [ ] In the window, only when the person says the screen is free: the audit's steps again on copies of
  `examples/spring-hibernate` and `examples/fastapi-shop`, light and dark theme, at 1100×700; contrast measured again
  from pixels; the glyph "…", the underline and the marks looked at; the result into `done.md`.

## Not in this task

What the audit did not check (its section 7: the debugger at work, installing plugins, keyboard only, large fonts,
long and Cyrillic names, a thousand files, no network, a non-Retina screen) is not a finding; it waits for the next
audit. Comparing with IntelliJ IDEA only when the person asks.
