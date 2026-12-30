# What aivrelon lacks for developing itself

What got in the way while using aivrelon is written here, one row each: what, what happened, status. It gets fixed
by separate tasks. Only what was seen is written. A fixed row is not removed: the branch goes into "Status".
Working outside aivrelon is normal ([AGENTS.md](../AGENTS.md), section 5) and is not written down.

## Had to leave aivrelon

| What | What happened | Workaround | Status |
| --- | --- | --- | --- |
| Commands in Terminal | Not a real terminal: `git status` answers `command not supported`. Only `help`, `ls`, `pwd`, `java -version`, `run` and a few others work | Commands were run outside the IDE | aivrelon-49: a real terminal (Mac and Linux) |
| Tests and build of aivrelon itself | Build and Run Tests know Maven, Gradle, CMake, Cargo, Python and .NET, but not Scala CLI | `scala-cli test .` and `./build.sh` outside the IDE | aivrelon-91: Scala CLI on the Build tab |

## Gets in the way but can be worked around inside

| What | What happened | Status |
| --- | --- | --- |
| Line numbers | Scrolling sideways, the text runs over the line numbers | aivrelon-34 |
| Commit & push | The commit was made but sending failed: `Push did not finish. Branch changed. Refresh before pushing.`. The same for the Push button. Cause: a branch started from `origin/main` tracks `main`, and aivrelon takes that name (`GitPanel.remoteBranch`). Workaround: `git branch --unset-upstream` outside the IDE | aivrelon-34 |
| Go to Line | Neither `Cmd+L` nor `Ctrl+G` opened the window (checked while the program was driven from outside; the reason was not found) | did not happen again on 27.12.2026 (opened from the menu); seen again in the [audit](ui-ux-audit.md) of 30.12.2026. aivrelon-137: the editor did not pass the key to Go to Line; it does now, and Go to Line is a bar above the editor that says when the line does not exist |
| Completion | The list pops up on an empty spot when nothing has been started (`@main`, `case class` ...) and does not always close on `Esc` | aivrelon-91: no list at a new name, Esc does not bring it back |
| Completion and arrows | After typing a bracket, `Cmd+Right` and the arrows several times did not move the cursor and an edit landed in the wrong place. It seems the completion list takes the keys | aivrelon-91: arrows with Cmd and Option close the list |
| End of file | `Cmd+Down` did not move the cursor to the end | aivrelon-91 |
| Click past the end of a line | The cursor went to the start of the next line | did not happen again on 27.12.2026 |
| Find | The old query is not selected, new text is appended to it. A found line stays at the very bottom edge | aivrelon-91 |
| New File | The path is counted from the folder selected in the tree, which the window does not show: `src/forge/...` was created inside `examples/plugins/` | aivrelon-91: the folder is named in the window |
| False errors in Scala | On lines inside `"""..."""` it shows `Unclosed string` and extra brackets although the code builds | aivrelon-91 |
| Fast typing | In a long text one letter was lost three times. Unknown whether aivrelon or the typing program is at fault | to check |

## Found while working outside aivrelon

Until 29.12.2026 every task was meant to be done inside aivrelon, and most were not (aivrelon-29, 31, 34–82, 102,
107–109, 115, 122, 124, 125, 136): writing in it in the background was possible only by taking over the screen, which the
person was using. What those tasks found:

| What | What happened | Status |
| --- | --- | --- |
| The window in the background | A click on a file in the tree goes through, but the Problems tab is reported as unavailable, Ctrl+Cmd+L does not fire, and for a window on another desktop the list of accessibility elements is sometimes empty | to fix: do not disable window elements when the window is not in front |
| The macOS menu | It has only "aivrelon", so IDE commands cannot be called through it | to fix: put the IDE commands into the system menu |
| Rename in the background (aivrelon-75) | The rename window did not accept input and the Refactor list could not be chosen by a click | to check |
| Python (aivrelon-31) | Errors are not visible before a run and there are no fixes ([table](../specs/aivrelon-31/done.md)) | to fix |
| Many files at once (aivrelon-122) | Replace works on one line, and every file would have to be opened and pasted by hand: 250 translated documents were written by a script | to fix: apply a set of changed files at once |
| A picture of the window (aivrelon-123) | aivrelon cannot save a picture of its own window; a temporary invisible test drew them | fixed in aivrelon-137: `ShowcaseShotsTest` draws the pictures of the front pages when `AIVRELON_SHOTS` names a folder |
| npm scripts (aivrelon-102) | There is no way to run `uvicorn` or `ng serve` and see the output in one window; the Build tab does not know npm scripts as tasks | to fix |
| Java 24 instead of 25 (aivrelon-124) | Without Java 25 installed `/usr/libexec/java_home -v 25` answers with Java 24 and no error; the build stops later with `UnsupportedClassVersionError` | worked around: `JAVA_HOME` is `.tools/jdk25` of the main checkout; `scripts/check.sh` does it |
| Push from a worktree (aivrelon-124) | `Host key verification failed`: `core.sshCommand` looks for `github_known_hosts` in the worktree's git folder | worked around: `scripts/new-task.sh` copies the file |

## Checking new commands in the window (26.12.2026, aivrelon-47)

Noticed and not fixed at the time:

- Enter does not repeat the indent of the line: a new line starts at the edge. **Fixed in aivrelon-91.**
- Cmd+→ and Cmd+← on a Mac move by words, not to the end and start of the line. **Fixed in aivrelon-91**: by words is Option.
- The first start of the debugger after a build once took about a minute; later ones a few seconds. The reason was not found.

## aivrelon-49: noticed in the window

- In a small window (as at the first start) the bottom of the program does not fit: the bottom bar is not visible and the last
  line of the terminal is cut off. In a maximized window everything is visible. **Fixed in aivrelon-52:** the console no longer grows past the space there is. Seen again at 1100×700 in the [audit](ui-ux-audit.md) of 30.12.2026: the rail on the left pushed the status bar out. **Fixed in aivrelon-137:** the rail scrolls.

## aivrelon-50: Maven tests without `mvn`

- `mvn` is not installed on this Mac. Kotlin import takes Maven from IntelliJ, but running tests does not: without `mvnw` in the project
  the Tests tab says "mvn was not found". **Fixed in aivrelon-91:** Maven is taken from IntelliJ IDEA.

## Accessibility on Mac: buttons reported as disabled (27.12.2026, check after aivrelon-52)

The macOS accessibility service receives `enabled = false` from aivrelon for almost all buttons, checkboxes and tabs although they
work. A press through the accessibility service goes through (checked on "Toggle console"). A trial window with one button on plain
JavaFX 25.0.1 behaves the same, so this is JavaFX, not aivrelon code. Screen access and automation programs may treat
such buttons as unavailable; not checked with VoiceOver. **To fix:** no simple way was found in our code;
check a newer JavaFX or report the bug to OpenJFX.

## `aivrelon-116` (27.12.2026): editing aivrelon inside aivrelon

Code and documents were written in aivrelon built from the same branch. What got in the way:

- The outline panel is drawn over the project tree and the file search results; clicks on a result land in the outline. Fixed in `aivrelon-117`.
- "Go to Line" (⌘L) could not be opened: on ⌘L Spotlight took the keyboard. aivrelon-137: ⌘L now reaches Go to Line from the editor; the look in the window is still to be checked.
- "Find" selects what it found but does not always scroll to it. aivrelon-137: Find is a bar above the editor that counts and marks every place and shows the current one.
- "Replace" accepts only one line. aivrelon-137: with `.*` on, `\n` in the replacement writes a line end; the field itself stays one line.
