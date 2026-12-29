# What aivrelon lacks for developing itself

Everything that made us leave aivrelon or struggle inside it is written here. It gets fixed by separate tasks.
An entry says: what was being done, what happened, how it was worked around. Only what was seen is written.
A fixed row is not removed: the branch goes into "Status".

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
| Go to Line | Neither `Cmd+L` nor `Ctrl+G` opened the window (checked while the program was driven from outside; the reason was not found) | did not happen again on 27.12.2026 (opened from the menu) |
| Completion | The list pops up on an empty spot when nothing has been started (`@main`, `case class` ...) and does not always close on `Esc` | aivrelon-91: no list at a new name, Esc does not bring it back |
| Completion and arrows | After typing a bracket, `Cmd+Right` and the arrows several times did not move the cursor and an edit landed in the wrong place. It seems the completion list takes the keys | aivrelon-91: arrows with Cmd and Option close the list |
| End of file | `Cmd+Down` did not move the cursor to the end | aivrelon-91 |
| Click past the end of a line | The cursor went to the start of the next line | did not happen again on 27.12.2026 |
| Find | The old query is not selected, new text is appended to it. A found line stays at the very bottom edge | aivrelon-91 |
| New File | The path is counted from the folder selected in the tree, which the window does not show: `src/forge/...` was created inside `examples/plugins/` | aivrelon-91: the folder is named in the window |
| False errors in Scala | On lines inside `"""..."""` it shows `Unclosed string` and extra brackets although the code builds | aivrelon-91 |
| Fast typing | In a long text one letter was lost three times. Unknown whether aivrelon or the typing program is at fault | to check |

## aivrelon-29 (26.12.2026): work outside aivrelon

The code, tests and documents of this task were written outside aivrelon. The person was playing on this computer, and writing in aivrelon
was possible only by taking over the screen: in the background it does not respond to everything. A click on a file in the tree goes through, the Problems tab does not open (it is reported
as unavailable), Ctrl+Cmd+L does not fire; for a window on another desktop the list of accessibility elements is sometimes empty. The macOS
system menu has only "aivrelon", so commands cannot be called through it either. **To fix:** put the IDE commands into the system menu and
do not disable window elements when the window is not in front.

## aivrelon-31 (26.12.2026): Python

Python errors are not visible before a run and there are no fixes ([table](../specs/aivrelon-31/done.md)). The application was written outside
aivrelon for the same reason as in aivrelon-29: writing in it is possible only by taking over the screen.

## aivrelon-34 – 82 (26.12.2026): work outside aivrelon

The same reason as in aivrelon-29: writing in aivrelon is possible only by taking over the screen.

## aivrelon-75: work outside aivrelon

The code was written outside aivrelon: writing in it is possible only by taking over the screen. While checking in the background, the rename window did not accept
input and the Refactor list could not be chosen by a click — screen control had to be taken.

## Checking new commands in the window (26.12.2026, aivrelon-47)

Noticed and not fixed at the time:

- Enter does not repeat the indent of the line: a new line starts at the edge. **Fixed in aivrelon-91.**
- Cmd+→ and Cmd+← on a Mac move by words, not to the end and start of the line. **Fixed in aivrelon-91**: by words is Option.
- The first start of the debugger after a build once took about a minute; later ones a few seconds. The reason was not found.
- These commands were not repeated in IntelliJ IDEA: differences for them are not recorded.

## aivrelon-49: noticed in the window

- In a small window (as at the first start) the bottom of the program does not fit: the bottom bar is not visible and the last
  line of the terminal is cut off. In a maximized window everything is visible. **Fixed in aivrelon-52:** the console no longer grows past the space there is.

## aivrelon-50: Maven tests without `mvn`

- `mvn` is not installed on this Mac. Kotlin import takes Maven from IntelliJ, but running tests does not: without `mvnw` in the project
  the Tests tab says "mvn was not found". **Fixed in aivrelon-91:** Maven is taken from IntelliJ IDEA.

## Accessibility on Mac: buttons reported as disabled (27.12.2026, check after aivrelon-52)

The macOS accessibility service receives `enabled = false` from aivrelon for almost all buttons, checkboxes and tabs although they
work. A press through the accessibility service goes through (checked on "Toggle console"). A trial window with one button on plain
JavaFX 25.0.1 behaves the same, so this is JavaFX, not aivrelon code. Screen access and automation programs may treat
such buttons as unavailable; not checked with VoiceOver. **To fix:** no simple way was found in our code;
check a newer JavaFX or report the bug to OpenJFX.

## aivrelon-107…109 (27.12.2026): review remarks — work outside aivrelon

Edits, build and tests were done from a terminal (the same reason as in aivrelon-29). No comparison with IntelliJ IDEA.

## aivrelon-115 (27.12.2026): tests and review — work outside aivrelon

Edits, build and tests were done from a terminal (the same reason as in aivrelon-29). No comparison with IntelliJ IDEA.

## `aivrelon-116` (27.12.2026): editing aivrelon inside aivrelon

Code and documents were written in aivrelon built from the same branch. What got in the way:

- The outline panel is drawn over the project tree and the file search results; clicks on a result land in the outline. Fixed in `aivrelon-117`.
- "Go to Line" (⌘L) could not be opened: on ⌘L Spotlight took the keyboard.
- "Find" selects what it found but does not always scroll to it.
- "Replace" accepts only one line.

Outside aivrelon: build and tests of aivrelon itself, reading `git diff`, creating trial projects.

## `aivrelon-122` (28.12.2026): translating the documentation — files written outside aivrelon

About 250 documents had to be rewritten in English. aivrelon has no way to replace the content of many files at once (Replace works on one line, and every file would have to be opened and pasted by hand), so the translated files were written by a script from outside. Commit and push were done in aivrelon. **To fix:** a way to apply a set of changed files at once.

## `aivrelon-123` (28.12.2026): pictures of the window

aivrelon cannot save a picture of its own window. The pictures for the front pages were drawn by a temporary test that starts the program invisibly, run from a terminal.

## `aivrelon-124` (28.12.2026): the whole task outside aivrelon

While the task was running, the person asked to finish it without the IDE and without controlling the computer: the screen was in use. The rule of [AGENTS.md](../AGENTS.md) about working in aivrelon was lifted for this task. The fix, the documents, the commit and the push were done from a terminal. No comparison with IntelliJ IDEA.

Noticed on the way:

- `build-mac.sh` asks `/usr/libexec/java_home -v 25` for Java. Without Java 25 installed it answers with Java 24 and no error, and the build stops later with `UnsupportedClassVersionError`. Workaround: `JAVA_HOME` set to `.tools/jdk25` of the main checkout.
- In a git worktree, fetch and push fail with `Host key verification failed`: `core.sshCommand` looks for `github_known_hosts` in the git directory of the worktree. Workaround: the file was copied there from the main `.git`.

## `aivrelon-125` (28.12.2026): written without the IDE

The owner was using the computer and asked not to use it or the IDE on the screen. The code of rolling releases and self-update was written, committed and pushed with ordinary tools in the background.

## `aivrelon-136` (29.12.2026): written without the IDE

The code was written, built and tested with ordinary tools in the background, so as not to take the screen. The review
before the release was done the same way.
