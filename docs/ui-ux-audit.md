# UI/UX audit of aivrelon (main, 30 December 2026)

The app: aivrelon 1.6.0 from `/Applications`, built on 30 December 2026 at 09:08; `origin/main` = `4b2bbef` (merged at
09:14). Not checked: that the build matches `main` byte for byte. It ran as a copy of the installed app with its own
`user.home` in a temporary folder and its own settings node `aivrelon-ui-audit`. The trial projects were copies of
`examples/spring-hibernate` and `examples/fastapi-shop` outside the repository. The person's own window was not touched.
The 22 screenshots named below stayed on the computer of the audit and are not in the repository. Screen: Retina,
macOS 26.

Every finding was fixed in task aivrelon-137; the column "Fixed" names the stage of
[specs/aivrelon-137/plan.md](../specs/aivrelon-137/plan.md), and [done.md](../specs/aivrelon-137/done.md) says how.

## 1. Summary

1. Fixing an error in Java breaks the code: the Quick Fix for "Unclosed bracket" turned `public class Customer {` into
   `public class Customer {}`, and then Problems said "No problems found" for a file that does not compile.
2. In a Java project without "Java Code Help" there are no compiler errors at all, and the window does not say so; the
   offer to install it is hidden in the Tools menu and in Go to Definition.
3. A failed run (Maven, `Exit 1`) does not reach Problems: only the status bar and a raw log in a panel four lines high.
4. The Build panel of a Maven project with `pom.xml` shows Tool: Python, Framework: FastAPI: the tool comes from the
   preset, not from the project.
5. In the light theme (the first start) the text of the terminal can hardly be seen: contrast 1.53:1.
6. The presets "Java · Backend" and "Python developer" ("Programs and libraries with tests") put away the Tests and
   Debug tabs.
7. Working on a Java project in aivrelon every day is not possible now: the loop "see the error → fix it → build" does
   not work without installing Java Code Help by hand and changing the tool in Build. The editor, file search, the
   terminal and Git are good enough for work.

## 2. Top ten fixes (harm against effort)

| # | Fix | Findings |
| --- | --- | --- |
| 1 | Offer no "Add '}' at the end of the line" for an unclosed bracket (or put `}` before the closing bracket of the outer block); put the diagnostic where the block is left open | 1 |
| 2 | Take the colour of the terminal text from the background it is drawn on (`terminal-sample` = `-forge-code-text` on a light panel) | 5 |
| 3 | Take the Build tool from `pom.xml` / `build.gradle` / `pyproject.toml` of the open project; the preset only when there is none | 4 |
| 4 | When a Java or Kotlin file opens without a language server, a bar above the editor: "Compiler errors are not checked. Install Java Code Help (N MB)" | 2 |
| 5 | Read the compiler errors of Maven and Gradle output into Problems; Quick Fix unavailable when there is nothing to fix | 3 |
| 6 | Add `Tests Debug` to the tabs of the Java Backend, Python developer and the other presets "with tests" | 6 |
| 7 | `appendLog`: keep the last line end | 19 |
| 8 | `.link-button`: a colour with at least 4.5:1 on a light background | 13 |
| 9 | The close button of a tab: a target of 24×24 | 14 |
| 10 | Clear the tree filter after the found file is opened and say "Nothing found" | 16 |

## 3. Findings

Areas: 1 first start, 2 project and files, 3 editor, 4 search and navigation, 5 run, build, tests, debug, 6 terminal,
7 Git, 8 plugins, 9 appearance and settings, 10 menus and keys, 11 empty states and errors, 12 words.

| # | Severity | Kind | Area | Problem | ide-gaps | Fixed |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Blocker | usability | 3 | Quick Fix "Unclosed bracket" breaks the class, then "No problems found" | no | stage 1 |
| 2 | Critical | cognitive | 3, 11 | Java without Java Code Help: no compiler errors, the window is silent | no | stage 1 |
| 3 | Critical | usability | 5, 11 | A failed build does not reach Problems; Quick Fix is active with an empty list | no | stage 1 |
| 4 | Critical | usability | 5 | Build: Tool = Python/FastAPI in a Maven project | no | stage 3 |
| 5 | Critical | visual | 6, 9 | Light theme: terminal text 1.53:1 | no | stages 5, 9 |
| 6 | Serious | cognitive | 1, 5 | The Java Backend and Python developer presets put away Tests and Debug | no | stage 3 |
| 7 | Serious | cognitive | 1 | Two presets: the build tool of the first ticked one is used, silently | no | stage 3 |
| 8 | Serious | usability | 3 | Quick Fix fixes the line of the caret or the first in the file, not the row selected in Problems | no | stage 1 |
| 9 | Serious | visual | 3 | An error in the editor is seen only as a faint red line background | no | stages 1, 2 |
| 10 | Serious | visual | 9 | At the smallest window, 1100×700, the status bar is cut in half | known (aivrelon-49/52), came back | stages 5, 9 |
| 11 | Serious | usability | 4 | Find is a modal window for one search: no count, no marks, no Match case; Replace has only "Replace all" | known in part ("Replace accepts only one line") | stage 4 |
| 12 | Serious | cognitive | 4 | Find ignores capitals, Replace with the same field does not | no | stage 4 |
| 13 | Serious | visual | 1, 9 | Light theme: link buttons 2.7–3.0:1 | no | stage 5 |
| 14 | Serious | usability | 3 | The close button of a tab is about 9×10 points; a click missed it | no | stages 5, 9 |
| 15 | Serious | cognitive | 5 | Debug wants the file with main to be open, Run finds it by itself | no | stage 3 |
| 16 | Serious | usability | 4 | File search filters the tree and does not clear the filter; an empty result says nothing | no | stage 4 |
| 17 | Serious | cognitive | 8 | The plugin catalog is empty: "The catalog is empty." with no reason and no way on | no | stage 7 |
| 18 | Serious | usability | 4, 10 | ⌘L does not open Go to Line; line 100 of 27 silently becomes 27 | known, came back | stage 4 |
| 19 | Serious | visual | 11 | Logs: every record on one line | no | stage 6 |
| 20 | Serious | cognitive | 1 | Start page: "The assistant stays off…" while the assistant panel is open | no | stage 6 |
| 21 | Serious | cognitive | 9, 12 | One settings window under four names; "Open Folder…" and "Open Project" | no | stage 6 |
| 22 | Serious | cognitive | 2 | 13 icons without words on the left; four "task tools" always shown, and they open windows of their own | no | stage 7 |
| 23 | Minor | visual | 12 | "…" drawn as two dots ("Edit services..", "React..", "Rename..") | no | stage 5 |
| 24 | Minor | cognitive | 10 | Context menu: "⌘Back_Space" instead of "⌘⌫" | no | stage 6 |
| 25 | Minor | visual | 1 | Start page cards: title and line in one style | no | stage 6 |
| 26 | Minor | cognitive | 10 | The macOS application menu has no About and no Settings… | no | stages 6, 9 |
| 27 | Minor | cognitive | 5, 12 | Build: "Real CLI execution. A matching project descriptor is required."; the path is shown from its start | no | stage 3 |
| 28 | Minor | visual | 7 | Git: both the file name and the path are cut | no | stage 5 |
| 29 | Minor | visual | 2 | Tree: a file name cut without an ellipsis | no | stages 5, 9 |
| 30 | Minor | visual | 3 | Problems: rows in different formats | no | stage 2 |
| 31 | Minor | visual | 3 | The completion list goes past the editor and covers the assistant panel | no | stage 2 |
| 32 | Minor | cognitive | 9 | Appearance: Theme, Darkness, Theme strength, Liquid Glass, four controls of one thing | no | stage 6 |
| 33 | Minor | usability | 7 | Commit with an empty message: the button is active, the answer only in the status bar | no | stage 7 |
| 34 | Minor | usability | 4 | Find in Files: no grouping by file, the match not marked; "By code structure" | no | stage 4 |
| 35 | Minor | usability | 1 | In Logs after a preset is applied: "The window did not answer in Setup…" | no | stage 6 |

Total: 1 blocker, 4 critical, 17 serious, 13 minor.

## 4. Finding cards

**1. Quick Fix "Unclosed bracket" breaks the class**: blocker, silent damage to code after which the check says all is
well.
- Where: the editor, the Problems tab. Steps: in `Customer.java`, inside the constructor, type
  `public int bad() { return nam`; Problems → Quick Fix twice.
- Seen: the first row of Problems "Line 8 Unclosed bracket '{' — Add '}' at the end of the line" (line 8 is
  `public class Customer {`; the block left open is on line 16). The second Quick Fix: `public class Customer {}`, the
  fields and methods end up outside the class; Problems: "No problems found", also after ⌘S and 5 s of waiting.
  `02-quickfix-breaks-class.jpg`, `03-no-problems-after-save.jpg`.
- Why it is bad: error prevention; the diagnosis points at the opening, not at what is missing.
- Fix: `src/forge/EditorIntelligence.scala:441-449`: no `fixedCode` for an unclosed bracket (or put the closing one
  before the `}` of the outer block); put the diagnostic on the last line of the block.

**2. Java without Java Code Help: no compiler errors**: critical, the person thinks the code is right.
- Steps: the Java · Backend preset → Open Project → `spring-hibernate` → break a file (card 1).
- Seen: fields outside the class, a nested method, an unknown `nam`: Problems is empty. The Tools menu has "Install Java
  Code Help…"; no bar and no message when a Java file opens.
- Why it is bad: visibility of system status; nothing shows that the check is off.
- Fix: the offer is shown only from `IdeCodeNavigation.scala:22` (Go to Definition) and the menu `IdeMenus.scala:267`;
  without the server `IdeEditor.scala:550-566` silently takes `plainProblems` (brackets only). Show a bar above the
  editor when a `.java` or `.kt` file opens without the server.

**3. A failed build does not reach Problems**: critical, the cause is not where it is looked for.
- Steps: ▷ Run with a broken `Customer.java`.
- Seen: Services shows the end of the Maven log `[ERROR] … MojoExecutionException`, `› Exit 1`; the status bar says
  "ShopApplication.java · Exit 1"; Problems says "No problems found" and Quick Fix is active.
  `04-run-failed-no-problems.jpg`, `05-services-maven-error.jpg`. The log area is four lines high.
- Why it is bad: a message with no way on; the state of the button is wrong.
- Fix: read `file:[line,col] error:` from Maven and Gradle output into Problems; `IdeBottomPanel.scala:76`: turn Quick
  Fix off with an empty list.

**4. Build: Tool = Python in a Maven project**: critical, Run task would start the wrong tool.
- Steps: the presets Python developer + Java Backend → open a Maven project → the Build icon.
- Seen: Tool Python, Task Build, Framework FastAPI. `06-build-panel-python.jpg`. The setting "Usual tool" promises "An
  open project decides for itself when it can" (`IdeSetup.scala:357`).
- Fix: `IdeSides.scala:313` takes `state.tool` (from the preset); take it from the project file.

**5. Light theme: terminal 1.53:1**: critical, the terminal cannot be read at the first start.
- Seen: grey prompt text on a light lavender background; the darkest pixel of a stroke `#c9cbe6`, the background
  `#f7fbff`. `01-terminal-light-contrast.jpg`. Readable in the dark look.
- Fix: `resources/styles.css:264-265`: `.terminal-sample` is `-forge-code-text` (light, for a dark editor), while the
  terminal background is transparent over a light panel; `TerminalView.scala:179-181` takes that colour. Give the
  terminal the `-forge-code-bg` background or the `-forge-text` colour.

**6. Presets put away Tests and Debug**: serious, what a preset promises differs from what it does.
- Seen: "Python developer — Programs and libraries with tests" → "Put away … Debug tab, Logs tab, Metrics tab, JVM tab,
  Tests tab"; "Java · Backend" → "Put away … Debug tab, Metrics tab, Tests tab". `07-presets-put-away-tests.jpg`.
- Fix: `Presets.scala:219-226` (tabs `""`), `Presets.scala:326-335` (`"JVM Logs"`): add `Tests Debug`.

**7. Two presets: the tool of the first**: serious, the result depends on the order of clicks.
- Seen: Python developer + Java Backend → "Python in the Build panel, New projects start with Python program".
- Fix: `Presets.scala:565-567` (`headOption`): ask, or go by the open project, and show the choice in the right column.

**8. Quick Fix is not tied to the selected row**: serious, the button fixes something other than what is looked at.
- Seen: two rows in Problems (8 and 16); Quick Fix fixed line 16 (the second).
- Fix: `IdeCompletion.scala:204-226` (the caret, then the first in the file): in Problems, fix the selected row; say
  "Fix line 16".

**9. An error is seen only by colour**: serious, colour must not be the only carrier of meaning.
- Seen: lines 8 and 16 with a faint red-violet background, no wavy line and no mark by the line number.
  `17-error-only-colour.jpg`.
- Fix: `IdeEditor.scala:590` (`imports.showErrors`): underline the place and add a mark in the gutter.

**10. The status bar is cut at 1100×700**: serious; known (aivrelon-49 → "Fixed in aivrelon-52"), came back.
- Steps: make the window as small as it goes (1100×700, `ForgeIde.scala:132-133`). Seen: the branch "main" and "Commit:
  done" are cut in half at the bottom edge. `08-statusbar-clipped-1100x700.jpg`.
- Fix: the least window height no less than the sum of the least heights of its parts, or let the lower panel shrink.

**11. Find is a modal window for one search**: serious, every next search is a new window.
- Seen: "Find in Customer.java" covers lines 14–18 being edited; after Enter the window closes, one place is found, the
  status bar says "Found "name"", the others are not marked, there is no count. `14-find-modal.jpg`. Replace is a
  dialog with one button, "Replace all", and the result "Replaced" has no number.
- Fix: `IdeFiles.scala:125-165`: a find bar above the editor with "3 of 7", all places marked, Match case, Replace and
  Replace all.

**12. Find ignores capitals, Replace does not**: serious, "5 found, 3 replaced" with no explanation.
- `AppMenu.scala:152-166` (a comment says it is on purpose). The choice does harm: the field is the same, and the
  difference is shown nowhere. Show a Match case switch in both.

**13. Link buttons 2.7–3.0:1**: serious, "Undo last preset", "Simplest view", "Set up in detail…" cannot be read.
- Measured pixel by pixel at 1:1 (`10-presets-links-contrast.jpg`). Fix: `resources/styles.css:46`
  (`-forge-accent-text`): darker on a light background.

**14. The close button of a tab is about 9×10 points**: serious, Fitts's law; a click on it missed.
- Accessibility tree: `Close` 8×9 in window coordinates (about 8.5×9.5 points). Fix: `resources/styles.css:133`:
  padding up to 24×24.

**15. Debug and Run look for main differently**: serious, inconsistency.
- Seen: Run with `OrderService.java` open started `ShopApplication.java`; Debug said "Open the file that has main, then
  start the debugger". Fix: `IdeDebugging.scala:57`: the same target as Run.

**16. The tree filter is not cleared**: serious, after the file opens the tree holds one file, and the others are "gone".
- Steps: ⌘K → `OrderServ` → Enter. Seen: `OrderService.java` is open and the tree stays filtered. `ordserv` gives a
  tree with only its root and no "Nothing found". `18-search-filter-tree.jpg`. The results appear in the panel on the
  left, 500 points away from the search field.
- Fix: `ForgeIde.scala:223-228`: clear the query after the file opens and show an empty state.

**17. The plugin catalog is empty**: serious, the button leads to a dead end.
- Seen: "Plugins recommended by aivrelon — The catalog is empty." and a Close button. `13-catalog-empty.jpg`. Fix:
  `PluginPage.scala:210`: hide the button while the catalog is empty, or say where plugins come from.

**18. ⌘L and Go to Line**: serious; known, came back.
- ⌘L opened nothing; from the Navigate menu the window opened. Typing 100 with 27 lines put the cursor on line 27 with
  no message, and the status bar kept the old "Found "name"". Fix: `IdeMenus.scala:169`: another key (⌘L is taken by
  the system for some people); say "Line 100 does not exist, went to 27".

**19. Logs on one line**: serious, the log cannot be read.
- Seen: `09:48:57 DEBUG Idle · line 109:48:57 INFO aivrelon initialized … 09:51:10 WARN The window did not answer in
  Setu…`. `09-logs-one-line.jpg`.
- Fix: `ForgeIde.scala:361`: `mkString("\n")` loses the last line end; add `"\n"` at the end.

**20. "The assistant stays off" while the panel is open**: serious, the words contradict the screen.
- Seen: the start page with these words and, on the right, the open panel "AI Assistant · Codex · How can I help you
  today?". `16-start-page-assistant.jpg`. Fix: `StartPage.scala:44`: drop the sentence or close the panel until it is
  turned on.

**21. One window, four names**: serious, "Configure → My setup" from the welcome cannot be found in the menu.
- The File menu says "Settings…" (`IdeMenus.scala:88`), the toolbar icon "Configure", the icon on the left "Modules &
  Settings", the window title "Configure", and there are "My Setup…" and "Presets…". "Open Folder…"
  (`IdeMenus.scala:72`) against "Open Project" (`StartPage.scala:27`). Fix: one name "Settings", one "Open Project…".

**22. 13 icons without words**: serious, recognition rather than recall, Hick's law.
- Seen: Search, Project, Source control, Database, Docker, Build, Tasks, AI, Agents and Battle, Flight Recorder, Live
  Backend Map, Workflows, Modules & Settings. The last four tools (`IdeSides.scala:110-116`) are shown in every project
  outside Notepad, look like panel switches, but open windows of their own. They have tooltips. Fix: put the task tools
  into the Tools menu, or into a group of their own behind a divider.

**23. "…" as two dots**: minor. `12-ellipsis-two-dots.jpg`: "Edit services.." (in the code `"Edit services…"`,
`RunPanel.scala:199`), "React.." (`SetupWindow.scala:72`), "Rename..", "Delete..", "Local AI..". Cause not found (the
font "System" in `styles.css:5`).

**24. "⌘Back_Space"**: minor. `TreeMenu.scala:311` (`"Meta+Back_Space"`). `11-context-menu-backspace.jpg`.

**25. Start page cards**: minor, "Open Project / Choose a folder" in one font and colour. `StartPage.scala:18-22`: the
title and the line as different labels.

**26. The macOS application menu**: minor, "aivrelon" has only Hide and Quit; Settings (⌘,) is in File, About in Help
(`IdeMenus.scala:88, 308`).

**27. Build words**: minor, the jargon "Real CLI execution. A matching project descriptor is required."
(`IdeSides.scala:343`); the "Project directory" field shows the start of the path and hides the project name.

**28. Git: name and path cut**: minor, "OrderService.j… src/main/java/s…". `19-git-names-truncated.jpg`. [Place in the
code not found during the audit.] Cut the path first.

**29. Tree: a name without an ellipsis**: minor, "OrderCrudRepository.ja" at the usual width, with a horizontal scroll
bar under it. `22-tree-name-cut.jpg`. [Place in the code not found during the audit.]

**30. Problems: rows in different formats**: minor, "Line 8 …" and "src/main/java/shop/Customer.java:16 … syntax".
`IdeBottomPanel.scala:63-66`.

**31. The completion list over the assistant**: minor, it covers "Plan only". `21-completion-over-ai-panel.jpg`. [Place
in the code not found during the audit.]

**32. Four controls of appearance**: minor, Theme "aivrelon", Darkness 9 %, Theme strength 100 %, Liquid Glass 75 %;
the heading "Theme" twice. `20-appearance-controls.jpg`. [Place in the code not found during the audit.]

**33. Commit with an empty message**: minor, the button is active; the answer "Write a commit message first" is only in
the status bar.

**34. Find in Files**: minor, the path repeats on every row, the match is not marked, "By code structure" does not say
what it will do. `15-find-in-files.jpg`, `FindWindow.scala:40`.

**35. The window did not answer during setup**: minor. [Not checked: how long and where; the line is cut in Logs.] Seen
in Logs: `09:51:10 WARN The window did not answer in Setu…` (the message of `Watchdog.scala:49`).

## 5. Scenarios

Times are estimated from the screenshots (to a few hundred ms). IntelliJ IDEA was not started (see "Not checked").

| Task | Steps in aivrelon | Time | Where it got stuck |
| --- | --- | --- | --- |
| Open a project and find a class | Open Project → the system window (2 actions) → Open → ⌘K → name → Enter: 7 | ≈20 s | the abbreviation `ordserv` finds nothing; the tree stays filtered |
| Fix an error | Problems → Quick Fix ×2 | — | not done: the wrong line was fixed, then the code was broken (cards 1, 8) |
| Run the tests | no Tests tab (preset); Build → Tool Maven → Task Test → Run task: 6 [not checked: not started] | — | Tool = Python; one has to know what to change |
| Commit and push | Source control → Create Git repository → message → Commit all → Push: 5 | ≈10 s | without a remote, a clear window "This repository has no server yet" |
| Find text in the project | ⌘⇧F → text: 2 (no Enter needed) | < 2 s | a window over the editor, no grouping |

## 6. Measurements

| What | Value | How |
| --- | --- | --- |
| Terminal text, light theme | 1.53:1 ✗ | pixels of a screenshot at 1:1, the darkest stroke against the background |
| Links "Undo last preset", "Simplest view", light | 2.68 and 3.02 ✗ | the same |
| Muted text on the right of Presets, light | 6.82 ✓ | the same |
| Rows of Problems (red), light | ≈4.7 (estimate) | screenshot at 0.7, the stroke blurred |
| Text of the start page | 9.6 ✓ | screenshot at 0.8 |
| Status bar / tabs / "Local AI..", dark | 18.2 / 17.4 / 5.8 ✓ | pixels at 1:1 |
| Close button of a tab | ≈9×10 points ✗ | accessibility tree |
| Fold chip "import …" | ≈74×17 points ✗ (height) | accessibility tree |
| Icons of the left rail and the toolbar | ≈38×38 ✓ | accessibility tree |
| Preset ticks | 24×22, but a click on the text of the card works too ✓ | accessibility tree, code `SetupWindow.scala:147` |
| Opening a project until the editor | ≈4 s (estimate) | a screenshot after 4 s already shows the file |
| Run → `Exit 1` | < 8 s (estimate) | screenshots |
| Find in Files, results | < 2 s (estimate) | a screenshot after 2 s |

## 7. Not checked

- A comparison with IntelliJ IDEA: by `AGENTS.md`, only when asked.
- Requests to AI (Codex, Local AI, Voice): they would send code to an outside service.
- The debugger: breakpoints, steps, variables. Debug did not start (card 15), and the Debug tab was hidden by the preset.
- Plugins: installing, turning on and off. The catalog was empty and there was no plugin file.
- Keyboard only: the order of Tab and Shift+Tab was not checked; Esc (Find in Files closes), Enter, ⌘K, ⌘F, ⌘⇧F, ⌘S,
  ⌘W and ⌘, were.
- A larger font, long names (200 characters, spaces, Cyrillic), a thousand files, large files.
- No network, no `mvn` or `node`; the Database, Docker, Tasks, JVM and Pull requests panels; New Project, Clone,
  creating and renaming a file.
- Deleting a file: only the confirmation window; "Delete" was not pressed (it goes to the person's Trash).
- A usual (not Retina) display.
- The `AppSuite` tests were not run (the audit prompt forbids it).
- About 35 screenshots were taken against a limit of 25 in the review prompt: some went on the system folder chooser
  and Spotlight.

## 8. What was put back

- The person's settings were not changed: the work used its own node `aivrelon-ui-audit` and its own `user.home`; the
  node was removed (`nodeExists` = false) and the copy of the app was deleted.
- Darkness was changed in that node (dark and back); it went with the node.
- The person's aivrelon window was not closed and not captured. To close Spotlight, which had taken the keyboard,
  access to Finder was given with permission.
- The copies of the trial projects stayed in a temporary folder outside the repository.

## 9. What it gives the new feature

The heaviest findings (1–5, 8, 9) are one theme: **honest diagnostics**. The person does not know whether the code is
checked, where the error is and what broke the build. The feature: one path for problems (the compiler, the language
server and the build output in one Problems list); a visible state of the check for each language ("Java: brackets
only — install Java Code Help"); Quick Fix only for the selected row and only safe ones. The second theme is **the tool
from the project, not from the preset** (4, 6, 7, 15). The third is **a find bar** instead of modal windows (11, 12,
16, 18). Task aivrelon-137 took all three, and then every other finding.
