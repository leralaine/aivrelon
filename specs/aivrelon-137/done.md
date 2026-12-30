# aivrelon-137: what was done

Stage 1 of [plan.md](plan.md). The loop "see the error → fix it → build" of the UI/UX audit of 30.12.2026 (findings
1–3, 8, 9) now tells the truth.

- AC-137.1 `JavaCode.syntax` gives the errors of the javac parser for one file. `CheckerState.look`, run beside the
  window, uses them for Java instead of the bracket look, so an unclosed bracket is not said twice; a "';' expected"
  of javac on a line that the semicolon check already marks (it has a fix) is left out.
- AC-137.2 "Unclosed bracket" has no ready fix any more: its words say where the block opens and that its end is missing.
  The test that pinned `func main() {}` checks a fix that stays safe (the closing quote of a string).
- AC-137.3 `CheckerState`: above the list of Problems a line says what looks at Java or Kotlin while its code help is
  missing ("Java: only syntax is checked (javac). Types and names need Java Code Help (51 MB)."), with Install… (the
  existing download dialog) and Not now (until the next start). An empty list says who looked: javac, the code help,
  aivrelon with brackets and quotes only, or that checks are off (Notepad, a very large file).
- AC-137.4 `Checks.jvm` reads Maven, javac (also through Gradle) and kotlinc lines. A run in Services, a task of the
  Build panel and a test run that end with a non-zero exit put them into Problems, open the tab and say "Build failed:
  N errors"; with no line read the status names the tab that has the output (not for `runTool`, whose starter says it,
  and not for tests, whose tab shows it). The next exit 0 clears them, as does another project.
- AC-137.5 The Quick Fix button of Problems fixes the selected row and says "Fix line N"; it is off on an empty list and
  on a row without a fix. With no row selected it works on the caret, as Alt+Enter. Alt+Enter no longer fixes the first
  problem of the file when the caret line has none: it says so.
- AC-137.6 A line with a problem has a mark before its number (● error, ▲ warning) with the words as a tooltip and as
  accessible text.

## Stage 2 (findings 9, 30, 31)

- 9 The place of each problem of the open file is underlined over the colours of the code (`ProblemText.range`: the
  word at the column, a space skipped; `Naming.marked` lays any class over the spans): red dashes for an error, yellow
  for a warning (`-rtfx-underline-*`; RichTextFX draws no wavy line).
- 30 Every row of Problems reads `File.java:8:9  words — what to do  (source)`; the whole path is the tooltip
  (`ProblemText.row`).
- 31 The completion list stays inside the editor: moved left at its right edge, above the caret at its bottom, and
  narrower in a narrow editor (`CompletionList.place`).
- Checked: `scripts/check.sh ProblemText Completion AppProblems EditingFix Stylesheet Theme AppEditing`: passed.
- Not checked: the look of the dashes in the window.

## Stage 3 (findings 4, 6, 7, 15, 27)

- 4 The Build panel shows the tool of the open project (`BuildService.of`, the same detection the menu used): a tool
  chosen by hand in the panel is kept for that project during the run, then the project's files, then the setup's
  tool. A change of the setup's tool no longer overwrites the project's.
- 6 `Tests` and `Debug` are among the tabs every preset keeps (Notepad excepted, which is no preset of `make`).
- 7 When the ticked presets name different build tools, frameworks or starters, the presets window says which one is
  used and why ("Build tool: Python (Python developer), Maven (Java · Backend). Python is used, because it was ticked
  first. An open project uses its own tool."). No menu to choose: with finding 4 the open project decides anyway.
- 15 Debug with a Java, Kotlin or Scala file without `main` finds the program as Run does (`programs`, then `choose`,
  which takes the action to start).
- 27 The Build panel says "Runs the project's own tool. It needs its project file: …"; the project folder field shows
  its end and has the whole path as a tooltip.
- Checked: `scripts/check.sh AppBuild ProjectTool Presets FindMain AppProblems AppTabs AppMenu WindowRule`: passed.
- Not checked: a hand choice is not kept after a restart.

## Stage 4 (findings 11, 12, 16, 18, 34)

- 11 `FindBar` above the editor takes Find, Replace and Go to Line: it stays open, counts "2 of 5", marks every place
  in the code (`find-match`), Enter and Shift+Enter move, Esc closes and gives the editor back. Replace and Replace
  all say how many ("Replaced 5 places"); one Undo takes Replace all back. A replacement of several lines is written
  with `\n` while `.*` is on; the field stays one line.
- 12 `TextTools.FindOptions`: Match case, Whole word and Regex are shared by finding and replacing, so the places
  replaced are the places found; capital letters do not matter by default in both. A broken expression says why.
- 16 ⌘K: a file or a name opened from the search clears it, so the tree shows everything again; nothing found says
  "Nothing found for …" in the status and as a row of the tree.
- 18 ⌘L did not reach Go to Line from the editor on a Mac: the editor runs the keys of the line commands itself and
  Go to Line was not among them (its title ends with "…"). It is now; the test presses the key in the editor. A line
  past the end says "Line 100 does not exist, went to 8"; a line reached says "Line 5", so the words of an earlier
  search do not stay.
- 34 Find in Files writes the file once as a header with its count, the match bold in its line, "N lines in M files";
  "By code structure" explains itself under the boxes while it is on.
- Checked: `scripts/check.sh AppFind AppMenu FindInFiles AppEditing FileTree WindowRule`: passed.
- Not checked: the look of the bar and of the marks in the window; the menu key ⌘L in the real Mac menu.

## Stage 5 (findings 5, 10, 13, 14, 23, 28, 29)

- 5 The terminal draws its text in `-forge-console-text`, made readable (4.5:1) on the console over every surface of
  the theme; it took the colour of the editor before, which a light theme put on a light console.
- 13 `accentText` (links, `.accent-text`) is measured on every surface a panel can be over, glass included, not only on
  the solid panel: `ThemeTest` checks every theme, accent, glass and strength on all of them.
- 14 The close button of an editor tab is 24×24 and takes the click on the whole square (the skin made it 16×16, and
  only the drawn cross of 8×9 was hit).
- 10 At the smallest window the status bar is inside it: the rail of the left side scrolls when the window is shorter
  than its buttons (it pushed the status bar 13 px out at 1100×700).
- 23 JavaFX draws "…" in the System font at 13 and 14 points as two dots. The window writes three periods:
  `Ui.label`, `Ui.button` and `Ui.item` turn "…" into "...", texts set directly say "...", and cut text ends with
  "..." (`-fx-ellipsis-string`). The menu bar of a Mac draws its own text and keeps "…". A test counts the dots in a
  picture at the scale of a Retina screen (on a Mac only: the fonts of Linux differ).
- 28 A change in Git keeps its file name (up to three quarters of the row); the folder gives way from its start, so
  the folder nearest to the file stays.
- 29 The project tree cuts a long name and its tooltip is the path in the project (stage 9 keeps the start of the name).
- Checked: `scripts/check.sh AppWindow Theme GitPanel FileTree Stylesheet Terminal AppTabs ProjectPanels`: passed;
  `scripts/check.sh --all`: 143 suites, 9 skipped, only ReformatTest failed (no ktfmt jar here, as in main) and the new
  Git row test, which read the row before it was laid out; the test waits for it now and passes.
- Not checked: the look in the window (stage 9); the width of 1100 with the side panels open, beyond the status bar.

## Stage 6 (findings 19, 20, 21, 24, 25, 26, 32, 35)

- 19 Every record of Logs ends with its line end; the next one was glued to the last line.
- 20 The start page says "The assistant is on: it is in the panel on the right." when it is, and that it stays off
  until it is turned on otherwise.
- 21 The window of settings is "Settings" in the menu, the toolbar, the rail, its title and every text that points to
  it ("Settings → My Setup", "Settings → AI Access", `docs/guide.md`); File → "Open Project…" as on the start page.
- 24 Keys are written as a Mac writes them ("⌘⌫"); the menu of the tree only shows its keys (`AppMenu.Shown`, which
  matches no key: the tree reacts to them itself).
- 25 A card of the start page is a bold title and a smaller muted line under it.
- 26 About aivrelon and Settings… are handed to the menu of the app on a Mac through `java.awt.Desktop`, which already
  sets the icon of the Dock; Help and File keep both.
- 32 Appearance: "Colours of the window" (Theme, Accent, Darkness, Theme strength, Interface size), each slider with a
  line saying what it changes, then "Liquid Glass" on its own with the note about Notepad; no heading twice.
- 35 A whole setup is set at once (`IdeState.settingUp`): the listeners of languages and panels wait and the tree, the
  rail and the assistant are made once after it (the tree was made again for every language of a preset).
- Checked: `scripts/check.sh AppWords GitPanel AppMenu TreeMenu Presets SetupWindow AppEditing Watchdog Plugin`: passed.
  `scripts/check.sh --all` after stage 6: 144 suites, 9 skipped, only ReformatTest failed (no ktfmt jar, as in main);
  `scripts/format.sh --test`: clean.
- Not checked: whether macOS shows About and Settings… in the menu of the app while JavaFX owns the menu bar (the
  handlers are set; the look is for stage 9); the time a preset takes in the real window.

## Stage 7 (findings 17, 22, 33)

- 17 A catalog with no plugin says why (it could not be read, the network is off and the saved list is empty, or
  nothing is published yet), offers Try again, and names the other ways: a file, a folder, a repository, and
  `docs/plugins` for writing one (`PluginCatalog.nothingShown`).
- 22 The four tools of a task (Agents and Battle, Flight Recorder, Live Backend Map, Workflows) open windows of their
  own, so they stand apart at the bottom of the rail, under a line and above Settings; the Tools menu keeps them. Live
  Backend Map is drawn as services joined by lines (it looked like Workflows), Flight Recorder as a recorded line (it
  was a clock).
- 33 Commit and Commit & push are disabled while the message is empty or only spaces; the empty field says "Write a
  commit message".
- Checked: `scripts/check.sh AppWords GitPanel PluginSource Plugin AppTabs WindowRule`: passed.
  `scripts/check.sh --all`: 144 suites, 9 skipped, only ReformatTest failed (no ktfmt jar, as in main).
- Not checked: the look of the new icons and of the line in the rail (stage 9).

## Stage 8 (documents)

- `docs/ui-ux-audit.md` is in the branch, in English as the documents of the repository are; the table of findings has
  a column with the stage that fixed each one. The screenshots it names stayed outside the repository.
- `docs/ide-gaps.md`: the status bar at 1100×700, Go to Line (the row and the list of aivrelon-116), Find and Replace
  name aivrelon-137 and what it changed.
- `docs/guide.md`: Problems (one row format, underlines, the line about Java Code Help, build errors from the output,
  Quick Fix of the selected row), the find bar with Match case, Whole word and Regex, Go to Line, the search that
  clears, Find in Files by file, the build tool from the project, Tests and Debug in presets, the task tools in the rail,
  Debug without main; the names of Settings came with stage 6.
- Checked: the documents were read against the words of the window in the code (`CheckerState`, `IdeCompletion`);
  no personal data or home paths in them.
- Not checked: the guide against the running window (stage 9).

## Stage 9 (check in the window, screen sizes)

The branch ran from source in a window of its own (its own home folder and settings node, removed afterwards) on copies
of `examples/spring-hibernate` and `examples/fastapi-shop`. The window showed these, now fixed:

- The close target of a tab was the cross itself, 8 by 9 points, in the real window, whatever size the button was given
  (a test window reported 24 by 24). The row of tabs now takes a press in the square of 24 around a cross and closes
  that tab; checked in the window with a press 7 points under the cross.
- Match case and the other switches of the find bar looked the same on and off; a switch that is on is now filled.
- The Quick Fix button said "Fix line 16" while it was off for a row without a fix; it now says "No fix for line 16".
- Names in the project tree ran under the edge of the panel past their ellipsis; at the least window they then all read
  "Ord...ava". A row now takes the width of the tree and keeps the start of its name (finding 29 said "its end").
- At a height of 700 the last button of the rail was cut by the window's edge; the gaps between the buttons now give
  way first, and the rail scrolls only below that.
- The list of sections of Settings measured 3.99:1 in Rose (a raised layer over a light part of the window), and the
  chosen row 4.09:1. In every dark theme the chosen row, the accent over a panel, went down to 3.1:1 in the theme
  test. The list stands on a panel now; the chosen row takes the deep tone of the accent on dark themes and is only as
  strong as text keeps 4.5:1 on it; soft words keep 4.5:1 on panels. Measured again: 6.72:1 and 6.97:1.
- The links at the foot of a window stood on the glow of its lower corner and measured 3.09:1 and 3.42:1. The glow is
  now as strong as text keeps 4.5:1 on it, and the links of the start page use the readable accent.
- About and Settings were not in the menu of the app on a Mac: the handlers of AWT were set, but JavaFX makes that menu
  itself. Both items are now put into it through JavaFX's own classes; seen in the window, About opens.

Screens of other sizes: the least window was 1100 by 700 points on every screen, so on a laptop of 1280 by 720, or a
1920 by 1080 screen at 150 %, the window was taller than the screen. `WindowSize` keeps the least size and the first
size inside the screen, opens a large window on a large screen (80 % of a 21:9 screen of 3440), and keeps windows of
settings inside the screen. `AppWindowTest` lays the window out at 1024×576, 1280×680, 1100×700, 1440×875 (16:10),
1920×1040 (16:9), 2560×1040 and 3440×1400 (21:9) and 1080×1500 (upright): the status bar stays inside, the parts of
the top bar neither leave the window nor overlap, the editor keeps at least 300×120 and a third of the width, and from
700 on every button of the rail is seen. The side panels keep their width and the editor takes the rest (1914 points
wide at 3440).

Seen in the window and as expected: the underline and the gutter mark of an error; the checker line ("Java: only syntax
is checked (javac). Types and names need Java Code Help (51 MB).") with Install... and Not now; the row format
`Customer.java:16:9  illegal start of expression  (javac)`; a failed Maven build in Problems with "Build failed: 2
errors" in the status; the find bar with "5 of 6" and every match marked; Go to Line 100 saying "Line 100 does not
exist, went to 27"; Tool Python and Framework FastAPI for the FastAPI copy; the least window of 1100×700 with the status
bar inside; the window zoomed to the whole screen (1920×1205).

Contrast from pixels (window captures at 2x, darkest stroke against the most common pixel): light theme: terminal 11.97,
assistant's muted words 8.16, status 7.40, tree 9.49, outline 8.62. Graphite: 12.93, 6.76, 7.78, 9.55, 9.79, the path
above the editor 5.54. Rose: 13.90, 7.11, 8.04, 10.50, 10.28, 5.98; Settings in Rose: sections 6.72, chosen 6.97, the
foot's links 5.90 and 5.24, details of a row 4.78.

Remarks:
- A dark theme at full glass and no strength makes the bare window itself a middle tone: its own text measures
  4.38–4.4:1 there. Text stands on panels, where it keeps 4.5:1; the bare window is checked for light themes only.
- ⌘L could not be sent from the check tools (the system took the keys); Go to Line ran from the Navigate menu. The key
  is covered by the test of stage 4.
- The terminal needs `aivrelon-pty`, which a run from source does not have; the app menu says "forge.ForgeIde" there for
  the same reason. Both come from the way of running, not from the code.

## The pictures of the front pages

The six pictures in `docs/screenshots/` are drawn again from this branch, so the front pages show the window as it is
now (the old ones had the profile list "Full IDE" as the only way to it, names cut in the tree, rows of Problems under
the edge). `test/src/forge/ShowcaseShotsTest.scala` draws them: the window draws itself, invisibly, on a made-up coffee
shop with two made-up authors and commits dated in UTC; the buttons of a Mac window are painted on. It is skipped
unless `AIVRELON_SHOTS` names a folder: `AIVRELON_SHOTS=$PWD/docs/screenshots scripts/check.sh ShowcaseShots`
(Prism for the full IDE, AIVRELON_SHOTS_THEME picks another). The script of aivrelon-123 was found in an old session and
brought up to date; it is now in the repository.

- Checked: the six pictures were looked at; without `AIVRELON_SHOTS` the suite is skipped.
- Not checked: the pictures on another screen than this Mac's (2560×1600, a window of 1280×800 at 2x).

## Codex review, round 1

Codex reviewed the pull request and left three remarks (P2), all fixed:

- Find Next after the bar was closed chose the same place again, and Find Previous looked forward. `findAgain` now
  passes over the place chosen before and goes back before the caret (`AppFindTest`).
- Replace all with a regular expression made a matcher for every place and copied the text before it each time; 100 000
  places stopped the window. One matcher now makes one pass (`AppMenuTest`, 100 000 places under two seconds). A group
  the expression does not have is written as it is, as one replacement did.
- Compiler lines of Maven, javac and kotlinc lost a path with a space ("my project"). The path now ends where its place
  begins, and a kotlinc file address has its %20 read back (`ChecksTest`).

## Codex review, round 2

Four more remarks (P2), all fixed; no third round was asked for (see `rest.md`):

- A build started in one project and ended after another was opened filled the Problems of the new one. The build
  remembers its project, and its output is only written to the Output tab when another one is open (`AppProblemsTest`).
- A kotlinc file address on Windows (`file:///C:/my%20project/A.kt`) stayed `/C:/...`. It becomes a path through
  `Path.of(URI)`, as the language servers do. Not checked on Windows.
- Replace of one place with `$1` and no group, a bare `$` or a last `\` threw out of the button. It is written as it is,
  as Replace all does (`AppMenuTest`).
- Go to Line wrote the line number over the saved search, so Find Next looked for `5`. A line number no longer touches
  the search, and Find opens empty after it (`AppFindTest`).

## Checked

- `scripts/check.sh JavaCode Checks AppProblems RunPanel EditingFix Services WindowRule`: passed.
- `scripts/check.sh --all`: 138 suites, 9 skipped; one failure, `ReformatTest` (Kotlin), because
  `resources/ktfmt/ktfmt.jar.bin` is not fetched on this computer (it is missing in the main checkout too, and the
  script says so before the run). Nothing else failed.
- `scripts/format.sh --test`: clean.
- Stage 9: with `resources/ktfmt/ktfmt.jar.bin` fetched (`tools/FetchKtfmt.scala`), `scripts/check.sh --all`: 145
  suites, 9 skipped, no failure; `scripts/format.sh --test`: clean.

## Not checked

- Not looked at in the window by a person: the place and look of the checker line and of the marks, in both themes.
- Real Maven, Gradle and kotlinc runs: the lines are taken from their usual formats, not from runs here. Services keeps
  the last 500 lines of a program, so errors printed before a very long tail are missed.
- Any exit 0 in Services clears the build problems, also of a program that is not a build.
- Kotlin without its server still has only the bracket look.
- Stage 9, not looked at in the window (each has its test from its stage): Find in Files groups, ⌘K clearing the
  search, Commit off with an empty message, the empty plugin catalog, Logs one record per line, "⌘⌫" in the context
  menu, the Appearance headings. Windows and Linux at other sizes: only the layout test, run on a Mac. A real screen of
  21:9 or below 1100 points: laid out in the test, not seen.
