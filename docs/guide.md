# aivrelon guide

What aivrelon does, in detail. Start with the [README](../README.md).

## What differs between the systems

| | Mac | Windows | Linux |
| --- | --- | --- | --- |
| Terminal tab | yes | not yet | yes |
| Voice input | Apple's recognition, macOS 26 or newer | Whisper on this computer | Whisper, installed through pacman |
| SDK Download Center | yes | no | no, use the package manager |
| Menu at the top of the screen | yes | no | no |

## First start, packs and My setup

The editor (files, highlighting, search) is always there. The first start asks what comes with it, in the window
**Welcome to aivrelon**:

1. **Editor only**: nothing more, the Notepad profile.
2. **Editor, Git, terminal and AI**: the assistant, MCP and the issue-to-pull-request pipeline, with Git and a terminal.
3. **Full**: every pack.
4. **Custom**: tick what you want.

In every choice the packs are checkboxes: Git, Terminal, AI, Python, Java, Kotlin, Scala, JavaScript and TypeScript,
C# and .NET, Go, Rust, C and C++, Swift, Android, Docker and Database. Beside them the window says, for every tool the
checked packs need, whether it is on this computer and what is still to set up (for Python: aivrelon's environment with
pip, the checks and pytest; for Java and Kotlin their language servers; for .NET the C# language server; TypeScript for
Node.js).

**Download and set up** brings what is missing and ticked. Where it goes is asked each time:

- **aivrelon's own folder** (`~/.aivrelon/tools`, the default): no administrator rights; every tool there has its own
  **Remove**. The current version comes from the maker's own list (Adoptium for the JDK, nodejs.org, go.dev,
  python-build-standalone, services.gradle.org, Maven Central, Microsoft for .NET, rust-lang.org, the GitHub releases of
  Kotlin, Scala CLI and CMake). Programs that aivrelon starts find these tools, and a JDK there is their `JAVA_HOME`
  when you set none.
- **The package manager**: Homebrew, winget, apt, dnf or pacman, in a terminal, because it may ask for your password.
  When it is done, press **Check again**, and aivrelon sets the tools up.

The app itself is the editor and what every pack shares. The Kotlin compiler (for the checks of Kotlin while typing)
and the formatters of Kotlin and Java come with the Kotlin and Java packs, from the release `plugins` of aivrelon, into
aivrelon's own folder; Scala CLI comes with the Scala pack. Without them the simpler checks of the text stay, and
Reformat Code says which pack it needs. Those who set aivrelon up before it came in packs see the window once.

**Bring from another editor** appears in the same window when VS Code (or VS Code Insiders, VSCodium, Cursor) or a
JetBrains IDE (IntelliJ IDEA, PyCharm, WebStorm, GoLand, Rider, CLion, Android Studio…, the newest version of each) has
its settings on this computer. Pick one, and the window lists what it can take, each part a checkbox:

- **Keys**: the VS Code or IntelliJ IDEA set, and the keys you gave commands yourself (`keybindings.json` of VS Code,
  your own keymap in a JetBrains IDE) where aivrelon has the same command. A chord of two presses stays behind.
  Choosing a set in Settings later drops the keys of your own.
- **Theme**: the colours of the VS Code theme (found among your extensions and those the app brings) or of your own
  JetBrains colour scheme, made readable where needed; a theme built into the other editor becomes aivrelon's nearest.
- **Settings**: the text size, completion while typing, and (JetBrains) imports added by themselves.
- **Recent projects**: the folders that are still there, the last opened first. VS Code keeps them in its state
  database, which aivrelon reads without changing it.

**Bring these** takes the ticked parts at once; the other editor's files are only read.

Before anything is downloaded the window shows every address, the SHA-256 (or SHA-512) its maker publishes and every
command. A download whose digest differs is deleted and nothing is installed. Git, Swift, Android, Docker and the AI
programs come only through the system or their makers' installers; a tool neither way can bring names its site. What
is already on the computer is found and never installed again.

The window opens again from **Settings → Packs…**, **File → Packs…** and My Setup. **Use these packs** changes the
window as a preset does, and the last change can be undone in My Setup; accounts and the look stay as they are.

The window also leads to the older ways:

- **Presets…** Pick a language and what you do: Python for data or for a backend, Kotlin for Android, React, Unity and so on, 31 in all. Several presets add up. You see what comes and what goes before you agree, and the last preset can be undone. Every preset for code keeps the Tests and Debug tabs. When two presets name different build tools, the window says which one is used. In the **Build** panel an open project uses its own tool (`pom.xml` is Maven, `build.gradle` Gradle, `pyproject.toml` Python and so on); a tool you choose there by hand stays for that project until aivrelon is closed.
- **Set up in detail…** Languages, look, editor, panels, plugins, AI, accounts, Docker, build and keys, with simple questions, a search and a small picture of your window.

Everything is there later too: **Settings → My Setup** and **Presets**, or type "setup" in the search. A preset never turns on AI and never installs programs. If you used aivrelon before, nothing changes until you ask.

**New Project** also makes small projects in Python, Java, Kotlin, Go, Rust, C++ and Swift. Programs of a project run in its own folder, Python with the packages from its `.venv`.

## Workspace

Select aivrelon under Settings → Appearance to follow the workspace profile.
Balanced uses lavender panels and a console below the editor. Full IDE uses
an indigo workspace with a full-width console and diagnostics in the assistant.
Use the profile selector in the toolbar to switch. Press ⌘K to filter files,
Enter to open the first result and Escape to clear the filter. Opening a file clears the search, and a search that
finds nothing says so. ContentView.kt
is an editable Compose sample in the demo workspace. The window uses JavaFX 25
preview APIs for the integrated macOS title bar.

On a Mac every command is also in the menu at the top of the screen: File, Edit, View, Navigate, Code, Refactor, Build, Run, Tools, Git, Window and Help. **Help → Keyboard Shortcuts** lists the keys.

## Projects

Click the project name to open a folder, return to aivrelon-demo or choose one of
the ten most recently opened or run folders. The keyboard shortcuts for Open,
Save and Search are Cmd+O, Cmd+S and Cmd+K on macOS and Ctrl+O, Ctrl+S and
Ctrl+K on Windows and Linux. Reload folder refreshes the tree.
The editor opens UTF-8 files up to 8 MiB; above 1 million characters a file is shown as plain text, and a larger file
opens read only in a window of its own, with a search. The tree shows
what lies on the disk, hidden files too. Search, analysis and the other commands of the whole project read up to 20,000
files and say when there are more.
A change on disk blocks saving over someone else's work.

## Files in the project tree

Right-click a file, a folder or the empty space below them:

- **New** — a file, a Java, Kotlin, Scala or C# type with its package, a directory or a package.
- **Cut, Copy, Paste, Duplicate**, also with files copied in Finder or Explorer.
- **Copy Path / Reference** — the absolute path, the path in the project, the file name, the path on the class path and the qualified name.
- **Rename** (Shift+F6) and **Move** (F6). For Java, Kotlin and Scala aivrelon offers to update the package, the imports and the other places that name the class. It compares words, so look at the list it shows.
- **Delete** puts the file in the Trash of the computer.
- **Reveal in Finder / Show in Explorer**, **Open in Terminal**, **Reload from Disk**.

The demo project exists only in memory. On the first change of a file aivrelon offers to save it as a folder in your home folder.

## Imports

A missing import appears by itself when only one class fits. With several, aivrelon shows a list: press Option+Return (Alt+Enter on Windows) and choose. The imports at the top of a file are folded into one line; click it or press Cmd+. (Ctrl+.) to see them. **Settings → Editor** turns both off and sets from how many imports of one package a star is written. The usual number is 100.

**Find and replace** — **Edit → Find** (⌘F / Ctrl+F) and **Replace** open a bar above the editor that stays while you work: it counts the places ("2 of 5"), marks all of them, and Enter and Shift+Enter move between them; Esc closes it. **Aa** matches capitals, **W** whole words and **.\*** regular expressions; Replace and Replace all change exactly the places found, and with **.\*** on, `$1` takes a group and `\n` writes a line end. **Navigate → Go to Line** (⌘L / Ctrl+G) uses the same bar and says when the line does not exist.

**Finding your way** — **Edit → Find in Files** (Ctrl/⌘+Shift+F) searches and replaces across the project; the results are grouped by file with the match in bold. **Navigate** has Recent Files (Ctrl/⌘+E) and bookmarks, **Git → Annotate Lines** shows who changed each line.

**Tests tree** — **Run → Run Tests** shows the tests of Maven, Gradle and pytest in the Tests tab, with the failures first; a double click opens the place.

**Two files** — **View → Split Editor** (Ctrl/⌘+\\) puts the file beside the editor. A click in either side works there.

**Several cursors** — Ctrl/⌘+Alt+N selects the next occurrence of the word, Ctrl/⌘+Alt+Up and Down add a cursor above or below, Alt+click adds one anywhere. Esc leaves one.

**Conflicts** — **Git → Resolve Conflicts** shows yours, theirs and the result side by side, one difference at a time.

**Problems** — under the editor, one row for each problem: `File.java:8:9  message — fix  (source)`, and the place is underlined in the code with a mark by the line number. Until Java Code Help is installed, the line above the list says so ("Java: only syntax is checked (javac). Types and names need Java Code Help (N MB).") with a button to install it, and an empty list says who looked ("No problems found by javac"). When a build or a run fails, the errors of Maven, Gradle, javac and kotlinc from its output are listed too, with their files and lines. **Quick Fix** fixes the selected row and says which ("Fix line 16"); it is unavailable when no safe fix is known.

**Debugging Java and Kotlin** — click a line number and press the bug button; in a file without `main`, aivrelon finds the program to debug as Run does: stop at lines and at errors, step over, into and out, look into variables. Works with plain files, Maven and Gradle.

**Java and Kotlin** — **Tools → Install Java Code Help** and **Install Kotlin Code Help** download the Java server of Eclipse and the Kotlin server (an alpha). Then mistakes show before a run, with completion of methods, Go to Definition, Rename by meaning, **Refactor This**, **Who Calls This**, **Class Hierarchy** and hints for the current line. Kotlin finds type errors in Maven and Gradle projects only.

**Terminal** — the Terminal tab runs your own shell in the folder of the project: git, vim, Tab, history and Ctrl+C work, with colours, scrollback, ⌘C and ⌘V. Messages of builds moved to the **Output** tab. macOS and Linux only; Windows has no terminal yet.

**Test coverage** — Tests → Run with coverage shows which lines of Java, Kotlin (Maven, Gradle; JaCoCo) and Python (coverage.py) the tests ran: a green, yellow or red strip beside each line number and percentages by file.

**Python debugger** — breakpoints, steps, call stack, variables and expressions for Python, also inside FastAPI handlers; Stop at errors. Needs only Python, no packages.

**Reliability** — the status bar stays visible, command output is bounded and child processes end with their parent, a crashed language server says why in Logs, and Configure tells what each language really has.

**Bounded output** — a line without an end no longer fills the memory; FastAPI applications are recognised in more spellings.

**Larger projects** — caches are skipped, up to 20,000 files are listed, and files up to 8 MiB open (above a million characters as plain text).

**Smoother typing** — the outline and the analyzer read beside the window thread.

**Sessions per project** — each folder gets back its own tabs.

**Conditional breakpoints** — right-click a line number. Python and Node.js take any expression; Java and Kotlin compare a name or field with a value. While one Python thread stands, the others wait.

**More Git** — Pull with Rebase, Cherry-Pick, Stash and Unstash in the Git menu; a conflict in a rebase or cherry-pick undoes it.

**Editor Focus** (Window menu) hides the panels around the code; Configure has a filter over the languages.

Code → Find Duplicates.

**Spring settings** — `application.properties` and `application.yml` suggest the settings of Spring Boot and their values, read from the jars that Maven or Gradle downloaded. Nothing of the project is run.

**HTTP requests** — write requests in a `.http` file, put the cursor on one and choose **Run → Send HTTP Request** (Ctrl/⌘+Enter). The answer opens beside the code.

**Local history** — every save keeps what the file had. **File → Local History** shows the versions and brings one back, without Git. They stay in `~/.aivrelon/history`, up to 50 for a file and 30 days.

**.editorconfig** — Tab and Shift+Tab use the indentation of the project, and saving follows its rules for line ends, the last line and spaces at the ends of lines.

**Python** — **Code → Install Python Checks** puts [Ruff](https://docs.astral.sh/ruff/) and basedpyright into `~/.aivrelon/python`. Mistakes then show while you type and before a run, with fixes where the programs have them.

**Code → Reformat Code** (Ctrl+Command+L on macOS, Ctrl+Alt+L on Windows and Linux) lays out Java and Kotlin with indents of four spaces and lines up to 100 characters, orders the imports, and renames classes and methods of Java and Kotlin to the usual conventions.

The analyzer warns while you write about lazy links of Hibernate that nothing has loaded (it reads JOIN FETCH, entity graphs, specifications and transactions) and about annotations of Spring that do nothing.

## JavaScript and Node.js

A folder with `package.json` gets the **Node.js** panel: its commands, packages, checks and tests. **File → New Project** makes React, Next.js, Angular, NestJS, Express and TypeScript projects with the programs of their own makers. aivrelon does not install Node.js itself.

Exact hints, errors, imports and renaming come from TypeScript, also for JavaScript. aivrelon asks once before it starts the TypeScript and ESLint of a project, because they are code of that project.

Click a line number to set a breakpoint, then press the bug button. This debugs what Node.js runs itself, not pages in a browser or servers started by Vite, Next.js or Angular.

## .NET

A folder with a `.sln`, `.slnx` or `.csproj` file gets the **.NET** panel: build, run, watch, tests, NuGet packages and references. Build errors go to Problems. **File → New Project** makes console programs, web services, sites, Blazor and libraries with tests. All of it uses the .NET SDK on this computer; aivrelon does not install it.

Colours, snippets and missing `using` lines of common types work without the SDK. Exact errors, go to definition and renaming need Microsoft's C# language server: the panel shows the command and installs it after you agree. It loads the project, so aivrelon asks once before it starts. There is no debugger for .NET yet.

## Source control

Open the branch icon in the left rail. aivrelon uses the Git installed on this
computer. A folder inside a repository works too.

- Stage files with + and unstage them with −. Commit records the staged files.
  With nothing staged the button becomes Commit all.
- Fetch, Pull and Push use the current branch. Pull merges; **Pull with Rebase** rebases instead.
- The branch menu creates, switches, merges and deletes branches.
- A conflicted merge pauses. Fix the files, stage them and commit, or abort the merge.
- The Git tab shows history and the diff of the selected change or commit.

Clone repository in the project menu accepts an address, or lists the
repositories of a signed-in account.

## Pull requests

The Pull requests tab works with GitHub, GitLab (including self-managed servers
with gitlab in the name) and Bitbucket Cloud. Bitbucket Data Center is not supported.
Select a comment to open its file at that line. Reply from the same panel.

- Analyze explains the comment and the code.
- Fix as suggested proposes the change the reviewer asked for.
- Find a better fix compares the suggestion with alternatives.

A proposed edit opens for review first. Apply to editor changes only the buffer,
and nothing is saved, committed or sent until you do it. The comment and the code
around it are sent to the AI provider you selected.

Sign in with an access token created on the service's website. Git's credential
helper stores it (the keychain on macOS). aivrelon does not write it to its preferences.

## Appearance

**Darkness** makes any theme lighter or darker, from 0 to 100. Every theme remembers its own value, **Original** brings back the look it was made with.

Theme strength moves from muted to vivid. Liquid Glass moves from flat panels to
translucent ones. Notepad always uses flat panels, and Contrast ignores both sliders.
The glass is drawn with translucency, highlights and shadows. JavaFX cannot blur
the content behind a panel.

**Show tool names on the left panel** makes the rail wider and writes the name of every tool next to its icon,
plugin buttons included. It is off at first and kept as soon as it changes. Whatever it says, the tooltip of a tool
gives its full name and what it does.

## Plugins

Settings → Plugins installs plugins: buttons, AI requests, snippets, themes and panels. How to make one, with or without code, is in [docs/plugins](plugins/README.md).

Themes, live templates and external tools of JetBrains-format plugins install the same way. Actions and simple panels can be ported from their source code with AI in Plugin Studio: [how it works](plugins/5-from-jetbrains.md). A starter with rules for AI assistants is in [plugin-kit](../plugin-kit), ready examples are in [examples/plugins](../examples/plugins/README.md).

## AI control

Local AI connects to a running local OpenAI-compatible server. Set the base URL,
load the models or enter the exact ID manually, then choose Save & use.
The Qwen 4 profile is a preset. The app does not load model weights or start a server.
Context controls are separate from permissions for actions.

The access button above the composer changes the mode for the active folder.
Plan only is the default. Ask every time ignores remembered permissions.
Partial automation permits an exact action once, in this project or across
all projects for that provider. Revoke saved decisions under Action permissions.
Full automation allows the available actions for that project without asking.
Only use it for trusted projects and providers. Test scripts run as the current user.
The controls apply to actions executed by aivrelon. External tools and model servers
have their own permissions.

Use Available commands to inspect commands and add a trusted executable with
exact arguments. Command arguments are stored and shared with the model, so keep
credentials out of them. The model may propose one structured action per chat
response. Ordinary text is never executed. A command that is not among the
available ones is always shown for a decision, in Full automation too; Partial
automation can remember it by its exact arguments.
Edits affect only the current buffer. Review and save explicitly.
Command output appears under Services. It is not automatically sent back to the model.

The assistant keeps the dialog of the open project and sends it with every message,
so the model remembers what was said, also after a restart or with another model: it is kept
in the project's `.aivrelon/chat.json`, which Git ignores. **New chat** (+ in the panel's header)
starts over; another project has a dialog of its own. In every mode, Plan only included, the model may ask aivrelon
to read a file, list a folder or search the project, up to 12 times for one message.
Inside the project this needs no permission while code access is on. A path outside the
project, or a link that leads out of it, is read only after you allow it.

## Run files and services

Drag the edges of the project pane, AI assistant or console to resize them.
Double-click a divider to restore the default. Sizes persist across restarts.

Choose Current file in the toolbar or right-click inside a file with a recognized
entry point. aivrelon runs a temporary copy of the current buffer using a local Swift,
C++, Java, Kotlin, Go, Rust or Python toolchain. Standalone files need their
compiler or interpreter installed. For project dependencies use Services.

Open Services → Edit services. Give each service a name, working directory and
command such as ./gradlew bootRun or python3 -u server.py. Use quotes for spaces.
Commands use argument arrays. Shell pipelines, variable expansion and shell aliases
are unavailable. Commands are stored in local preferences, so keep secrets out of them.
Only run trusted programs. Processes run with your normal account permissions.

Choose a service next to Run to launch it independently. Select In group for
the services you want to launch together, reorder them with the arrows, and set
Before next for each step. Start group runs the checked rows from top to bottom.

- No wait proceeds when the process starts.
- Log contains waits for a matching line of standard output or error.
- Local TCP port waits for a new listener on 127.0.0.1. An occupied port fails the step.
- Exit code 0 waits for successful completion, useful for a preparation task.

A failed readiness check prevents subsequent steps from starting. A timeout
stops that process. Earlier services stay active. Use Stop selected or Stop all
to end processes. Use foreground services so aivrelon can track their lifetimes.
There is one saved startup group. Services can also be launched separately.
Each process has its own output in Services.

## Run

From the source, on Mac and Linux:

```bash
./run.sh
```

On Windows:

```bat
run.cmd
```

## Build

One command fetches JDK 25 and Scala CLI into `.tools` when the computer has none, tests and builds.

On Mac and Linux:

```bash
./setup.sh
```

On Windows:

```bat
setup.cmd
```

With JDK 25 and [Scala CLI](https://scala-cli.virtuslab.org/install) already installed, `./build.sh` (Mac, Linux) or
`build.cmd` (Windows) is enough.

| System | What the build needs | What it makes |
| --- | --- | --- |
| Mac | Xcode command line tools | `release/apps.noindex/aivrelon.app`; `./installer.sh` packs it into `release/aivrelon-mac.dmg` |
| Windows | Git for Windows; WiX Toolset 3 for the setup program | `release\aivrelon\aivrelon.exe` and `release\aivrelon-setup.exe` |
| Linux | a screen or `xorg-server-xvfb`, a C compiler | `release/aivrelon-<version>-linux-x86_64.tar.gz`, on Arch also a `.pkg.tar.zst` |

The build does not change the Java of the system. Pushing a tag such as `v1.4.0` makes GitHub build, check and publish
for all three systems; see [releases](releases.md).

With a checkout of aivrelon open, **Build → Build and Restart aivrelon…** asks first, then runs the build recipe of
`.aivrelon/recipes.toml` (`./build.sh`, or `build.cmd` on Windows) beside the window and starts the new build. This window
stays until the new one has shown its own; when the build or the start fails, you go on working here and the Output tab
says why. The menu item is there only for a checkout of aivrelon.

## Included

- Independent Swift, C++, Java, Kotlin, Go, Rust, Python, Database, Docker and AI modules.
- Notepad, Balanced and Full IDE profiles with instant switching and saved preferences.
- iOS-inspired Liquid Glass, System/Graphite/Light/Ocean/Rose/Forest/Contrast themes, eight accents and adjustable UI size. Balanced and Notepad use simplified styling.
- RichTextFX editor with line numbers, asynchronous highlighting, Ctrl+Space completion, Tab prediction, auto-imports, import cleanup, diagnostics and quick fixes.
- Selection-to-AI actions and AI-assisted error explanations.
- Real local `kimi --prompt` and `claude --print --permission-mode plan` adapters, version checks, stderr reporting and cancellation.
- App icon settings under Appearance: muted to vivid, flat to deep, and matching the current theme.
- Voice input in Russian and English. On a Mac Apple recognizes it, up to 2 minutes per recording, and the text appears while you speak. On Windows and Linux Whisper recognizes it on this computer after downloading its model (574 MB).
- Real debuggers for Java and Kotlin, Python and Node.js in an opened project. The demo workspace has a debugger of its own that only imitates.
- AI Debug Agent for the demo debugger, with a validated allowlist: inspect, set/remove demo breakpoints, pause, resume, step and stop. Model output cannot execute shell commands.
- Live JVM probes through JCMD: heap information and class histograms. JFR can record a 60-second profile into the selected Build project directory. AI can inspect the textual output.
- Real heap sampling and trend hints for aivrelon itself. A growing heap is reported as a hint, never as proof of a leak.
- Maven, Gradle, CMake, Cargo and Python build commands with project descriptor checks. Python includes Django, Flask, FastAPI and pytest profiles/snippets.
- Download Center for JDK 25/21, Go, Kotlin, Python via `uv`, Rust via `rustup`, Apple's Xcode installer and Maven coordinates with transitive dependencies. SDKs and Maven caches stay in the chosen directory.
- AI theme generation through a strict JSON contract with HEX and contrast validation; only validated Custom themes are applied and saved.
- English-only system UI and diagnostics.

## Prototype boundaries

The debugger of the demo workspace is a demonstration, and so is the AI Debug Agent; in an opened folder the debugger is real. The demo workspace uses in-memory sample files. Open a folder to work on disk. Service commands run in the folders you configure. Database works with the SQLite files of the project (through sqlite3) with PostgreSQL (through psql, or inside a running container) and with MySQL or MariaDB (through mysql, or inside a running container); queries are read only until you allow changes, and the server itself refuses a change in that mode. Tasks, on the side rail, lists what runs for you now (a build, an answer of an AI, a download, voice) and what ended a moment ago, with its time and a Stop button. Docker shows the containers of this computer and starts, stops and logs them. JCMD/JFR diagnostics are real for a target JVM owned by the current user, but they are not a debugger.

Codex uses the local Codex login through ephemeral read-only codex exec requests. Use Check CLI to check sign-in. Each request includes the enabled context and starts a fresh session. Kimi and Claude use the existing authentication of their installed CLIs; any login error is shown unchanged. Voice input needs access to the microphone.

The specification and acceptance criteria are in [SPEC.md](../SPEC.md).

In the assistant, `/model` lists the models Claude Code offers; a click or `/model <name>` makes the next questions go to
one of them, and `/model default` returns to the usual one.

## Tools of a task

The four tools stand apart at the bottom of the rail on the left, above Settings: each opens a window of its own.

- **Tools → Flight Recorder** — what was proposed, applied, tested and committed; a separate copy of the project, now or
  without a change and those applied after it (what was edited by hand stays); a report for a bug. Copies are kept in
  `~/.aivrelon/copies` until Delete Copies.
- **Tools → Agents and Battle** — one task for several assistants. Each answer is tried in a copy; its tests run only if
  you allow it; the chosen one becomes a proposal.
- **Tools → Live Backend Map** — press **Listen** and start your program with OpenTelemetry sending to
  `http://127.0.0.1:4318` (protobuf or JSON over HTTP).
- **Tools → Workflows** — steps of checks in `workflows/check.workflow`, also `--cli <folder> workflow <file>`. Add
  steps from the row of kinds and drag one onto another: the second waits for the first; the menu of a step removes it
  or a link. An `agent` step, `fix: agent "make the tests pass" after test`, gives its task to the assistant of the
  window, and its answer waits in Proposals until you accept it.
- **Tools → Proposed Changes** — a proposal is split into groups by meaning, each with its files and hunks: named by
  the assistant, otherwise by kind (code by folder, tests, documents, specifications, build). Mark a group **Accept**,
  **Reject** or leave it undecided, then **Apply Decisions**: the groups not decided wait. What an accepted group needs
  of another one ("uses Synonyms") is shown before, and accepting without it asks first. **Remark on Line…** keeps a
  remark on the chosen line; **Prepare Again** sends the group, its remarks and the files as they are now to the
  assistant. A file you edited while the assistant prepared the proposal keeps your edit: hunks apart from it move
  over it, the group that touches it is marked and must be prepared again or rejected. After an accept **Run Checks**
  chooses the tests by the accepted files only, and **Commit Accepted…** commits exactly the accepted hunks, without
  other staged files or hand edits of the same files.
- **Tools → Issue to Pull Request** — a GitHub issue becomes a pull request in stages, one after another: explore
  writes `specs/<branch>/explore.md`, propose `spec.md` and `tasks.md`, apply the code, its tests and `done.md`, then
  commits in the working copy only the files the stages wrote (any other changed file is left out and named). Without
  **Allow tests** apply fails with "Checks were not run" and the work stays a local draft. **Run checks** (shown when
  apply failed with work in its copy, enabled once tests are allowed) checks the working copy as it is and commits the
  task's files without asking the AI; a failure ends there, and so do remarks of a pull request it publishes to: **Redo**
  asks the AI for a new answer. When the checks passed,
  apply waits with the local commit, also when the AI goes on: **Publish** pushes that commit and opens the pull
  request, and from then on failed checks and review comments of bots come back as remarks and later rounds push. If
  the commit or the task's files changed after you pressed Publish, nothing is pushed and Publish is asked again.
  **Finish without publishing…** (Approve while a checked commit waits) asks first, then ends apply without pushing.
  Archive removes the working copy (in `~/.aivrelon/tasks`); it deletes the local branch only when the remote has its
  last commit, and otherwise names the branch and the commit for you to push or delete. New files nobody committed
  are moved to `~/.aivrelon/tasks/<copy>-left-<run id>`, never deleted; changes to committed files stop archive until
  you commit or undo them. Each stage has the switch **AI goes
  on**; by default propose and apply wait for you. A stage that waits has **Approve**, **Redo** and **Remarks…**: the
  AI must answer and fix every remark before it may ask again. **Merge…** is yours alone and asks first. It needs a
  sign-in to GitHub (the Pull Requests tab) and an assistant; tests and the checks after Publish run the code of
  apply, so start only from an issue you trust. **Allow tests** first shows what the checks may do (their folder,
  commands, network and variables, and the sandbox that holds them) and keeps it with the task; apply runs the
  project's check recipe when it has one ([recipes](recipes.md)), else the tests it finds.
  **A local task** needs neither an issue nor GitHub: write what you want in the **Task** field ("Add search to the
  settings") and press **Start task**, or type `/task <message>` in the assistant. The task gets the branch
  `task-<words>-<letters>`, and its stages run as above, with one difference each: explore and propose may ask you up
  to three questions at a time, with options; the stage waits (also when the AI goes on) until you answer, and
  answering the last question of explore lets the run go on. Propose writes one requirements document,
  `specs/<branch>/requirements.md`, in the form of Specs (`## R-1` with `- AC-1.1` criteria) and its decisions, not
  `spec.md`. The task keeps its dialog (your message, the AI's words, questions, answers, remarks, approvals and your
  **Send** messages), and each question to the AI carries it with the decisions. Publish only pushes its branch; no
  pull request is opened. Everything is kept in the project's `.aivrelon/pipelines` and comes back after a restart.

  **Locked criteria.** Before its first answer apply locks every criterion of `specs/*/requirements.md` with the parts
  of test files that name it (`spec: <feature>/AC-N.M`) and, with Allow tests, their result on the base version; a
  test that comes later is locked as new. An answer that removes such a test, skips or ignores it, removes an
  assertion or changes an expected value is not checked or committed: apply waits with **Needs your decision** and
  shows the diff of each test beside its criterion. **Allow weaker checks** (it asks first) checks and commits the work
  and records your approval with the commit; Redo or remarks ask the AI again. The details list test files apart from
  code files.

  **Limits.** A task has limits of rounds, minutes of work and thousands of tokens (estimated, four characters each);
  the level of control gives them and the row **Limits** changes them for the task. Reaching one stops the task with
  what was tried. A failed check runs again once on the same version: a test that passes once and fails once is
  flaky, proves nothing and stops the rounds (the passport shows it as Flaky). A missing dependency stops at once
  without asking the AI, so the code is never rewritten for it; the same failure in two rounds in a row stops the
  rounds too; both name the kind (an error of the code, a missing dependency, a broken build, a flaky test).
  **Second opinion** names another assistant that reviews a risky change (one that touches a file naming a criterion,
  keeps an allowed weaker check, or spans more than ten files). Only a finding with a criterion, a file and a way to
  reproduce it is shown, and it waits for you; its silence or agreement is never taken as proof.
- **Tools → Swarm** — one feature of `specs/` split between many small agents. **Plan** asks the assistant, as the
  coordinator, to split the feature by its tasks and criteria into subtasks; each names its role (explorer,
  implementer, test writer, reviewer), the criteria it serves, the files it may change and what it needs first. With
  fewer than two independent subtasks no swarm is offered: one agent does the whole task. **Start** runs the workers,
  each in a working copy and branch of its own, as many at once as the supply allows (workers at once, thousands of
  tokens, minutes); two subtasks that may change one file never run together, and each shows in the Tasks panel, where
  it can be stopped. A role limits what is taken from a worker: an explorer and a reviewer change nothing, a test
  writer only test files, and nobody a file outside its subtask. Workers share one board in the task store
  (`.aivrelon/pipelines/swarm/`): facts with their source, your decisions and the state of each subtask, never each
  other's dialogs. A spent supply starts no new worker, lets the running ones finish and names the subtasks left.
  Each finished subtask is merged at once into the integration branch; a conflict stops that merge and goes to a fixer,
  or waits for you (**Merged** after you merged it by hand, **Try Again**, **Drop**). When every part is in, the checks
  (the check recipe, else the tests found, inside the scope of the task) and the Passport run on the integration
  branch. **Approve…** lists every part and needs passed checks; **Publish…** pushes the integration branch, apart.
- **Tools → Project Recipes** — the project's own commands for start a task, check, check everything, format and build,
  kept in `.aivrelon/recipes.toml` in Git. Without the file it proposes what `AGENTS.md` or `README` name; a file you
  have not approved, or one that changed since, is shown whole and nothing of it runs. A run goes to the Tasks panel,
  where it can be stopped, and shows the end of its output with a link to the whole log; see [recipes](recipes.md).
- **View → Start Page** — open, create or clone a project.

## Speed, large projects and freezes

- What reads the whole project runs beside the window; typing does not wait for it.
- A search and the symbols of a project are remembered in `~/.aivrelon/index`, so later ones open only the files that
  changed or can hold the text. The folder can be deleted; what was not used for a month goes by itself.
- Changes that other programs make in the open folder are seen as they happen.
- A window that does not answer is written into the Logs and the Flight Recorder, with the place where it was.
  **Save Recording** there writes what Java recorded in the last five minutes (memory and waiting, no contents).
- The build starts the program once, unseen, to prepare its next starts. The window comes about a third sooner; the
  program is some 75 MB larger for it.

## What is not taken from a folder

Looking at a folder runs none of its programs: Git is read without its hooks and file watchers, and a repository that
names programs of its own is told of. Proposals and the journal of changes are listed only when aivrelon on this
computer wrote them; those a downloaded folder brings along are not shown.

## Command line without the window

`aivrelon --cli <folder> <command> [--json]` answers from what is on the disk: `files`,
`search <text>`, `symbols [name]`, `problems`, `status`, `diff <file>`. On a Mac the program is
`/Applications/aivrelon.app/Contents/MacOS/aivrelon`. Hidden and ignored files are not shown. A repository that names
programs of its own is refused. On Windows the installed program has no console to print to.

Pull requests on github.com are there too, with the sign-in made in the Pull Requests tab: `pulls`, `pull <number>`,
`checks <number>`, `log <number> <check> [text]`, `comment <number> <text> --allow-post`,
`rerun <number> <check> --allow-post` and `merge <number> --allow-merge`. A merge is refused while a check failed or
runs; one that no check tested (none at all, or all of them skipped) also needs `--allow-unchecked`. An owner who may pass the rules of a branch passes them here as well. The tab itself shows the checks, their logs,
runs them again and merges.

## MCP server

`aivrelon --mcp <folder>` gives an agent the project over the Model Context Protocol (standard input and output; nothing
listens on the network). It only reads. `--allow propose` lets the agent propose changes, which a person accepts or
rejects in the window (Tools, Proposed Changes), group by group when the agent names `groups`; `base` of a change is the
text it was written against, so that a hand edit made since then stays. `--allow run` lets it run the tests of the project, which runs the code
of the project. `--allow pulls` lets it read pull requests and their checks with your sign-in to GitHub; `--allow post`
lets it comment and run a check again. It does not merge.

What others wrote on GitHub is cleaned before an agent sees it: characters that cannot be seen and text the page hides
are removed, and the rest is marked as theirs, not as instructions. This lowers the risk and does not remove it: an
agent can still be talked into something, so allow `pulls` only where you would let it read a stranger's letter.

## Feature Passport

Name a criterion of `specs/<feature>/requirements.md` in a line of code or of a test: `spec: <feature>/AC-1.2`. Tools,
Feature Passport shows each criterion with its code, its tests and what the last run proved, and runs those tests. A
proof stays while only other parts of a linked file change; a change in the part a mark names (the declaration under it
and its body) makes it out of date and names the line. The decisions about the linked files (proposals made, applied,
rejected and taken back) are listed beside each criterion.

In a test file the mark names the tests in its part: put it above the test (its annotations included) or above the
class to name all of its tests. A criterion keeps the result of its own tests: Verified when they all passed, Failed,
Skipped when one was skipped, and Unknown ("File checked, result for this criterion unknown") when the file ran but none
of its results is a test the mark names. The report says how many criteria are verified, for example "1 of 2 verified".
A run written by an older version has no results per test and shows Unknown until its tests run again.

On the command line, `aivrelon --cli <folder> verify <feature> --allow-run` runs the tests and ends with 0 only when
every criterion is Verified. Failed, Skipped, Unknown, Not run, Out of date and No test end it with 3, and a line on the
errors names them: "1 of 3 verified; not proved: AC-1.2 Skipped, AC-1.3 No test". `--allow-unproved` ends it with 3 only
when a criterion failed. `passport` and `report` show what is stored and run nothing: `passport` ends with 3 only when a
stored result failed, `report` always with 0. All three end with 1 on an error (a missing `--allow-run`, an unknown option, a
build that did not finish) and with 2 on a command they do not know.

## Scala

Code → Check Scala Project compiles the project (scala-cli for `project.scala` and files with `//> using`, sbt for
`build.sbt`) and shows the errors and warnings of the compiler in Problems, with their file, line and column.

## Architecture rules

A file `architecture.rules` in the project says which parts may use which:

```
layer web = shop.web
layer data = shop.data
web must not use data
no cycles
allow shop.web.Report -> shop.data.Dao : reads only, until the service exists
```

Rules can also judge a change against where the branch left main in Git (or `compare with <ref>`):

```
public api = shop.api
api changes need a reason
allow api shop.api.Pay.legacy : kept for the old app until March
new dependencies need a reason
allow dependency org.slf4j:slf4j-api : logging of the whole team
no blocking calls in reactive code
```

A public declaration of `shop.api` that is taken away or changed, a library new in a build file (Maven, Gradle, npm,
pip, Go, Cargo, .NET) and a call that waits (`block()`, `Thread.sleep`, `runBlocking` …) in code that uses Reactor,
RxJava, Mutiny or Kotlin flows are told, unless an exception gives the reason. Tests may wait.

Analyze Code shows violations. The diff of a proposal and of a file in Source Control has the marks of its files above
its lines. On a server `aivrelon --cli <folder> architecture` ends with 3 when there are any.
