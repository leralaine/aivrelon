# aivrelon

aivrelon is a native, modular desktop IDE prototype built with Scala 3, JDK 25 and JavaFX 25. It does not use Electron, Chromium or Node.js at runtime.

## Установка

**[Скачать aivrelon для Windows](https://github.com/leralaine/aivrelon-windows/releases/latest/download/aivrelon-setup.exe)**

1. Откройте скачанный файл `aivrelon-setup.exe`.
2. В окне установки выберите папку и нажмите Install.
3. Запустите aivrelon с рабочего стола или из меню «Пуск».

Windows может показать синее окно «Система Windows защитила ваш компьютер»: у программы нет
платной подписи издателя. Если вы доверяете тому, кто дал вам ссылку, нажмите «Подробнее» →
«Выполнить в любом случае».

Нужна 64-разрядная Windows 10 или 11. Java уже внутри. Удалить программу можно в
«Параметры» → «Приложения».

Ссылка работает, если вы вошли в GitHub и вам открыли доступ к этому репозиторию.

### Install

Download [aivrelon-setup.exe](https://github.com/leralaine/aivrelon-windows/releases/latest/download/aivrelon-setup.exe),
run it and choose a folder. The setup is not signed with a paid certificate. If you trust the
person who gave you the link, choose More info → Run anyway. Needs 64-bit Windows 10 or 11
and GitHub access to this repository.

## First start and My setup

The first start shows files and the editor, nothing more, and a small window with three ways to go on:

- **Choose a preset.** Pick a language and what you do: Python for data or for a backend, Kotlin for Android, React, Unity and so on, 31 in all. Several presets add up. You see what comes and what goes before you agree, and the last preset can be undone.
- **Set it up in detail.** Languages, look, editor, panels, plugins, AI, accounts, Docker, build and keys, with simple questions, a search and a small picture of your window.
- **Keep it simple.**

Everything is there later too: **Configure → My setup** and **Presets**, or type "setup" in the search. A preset never turns on AI and never installs programs. If something is missing, it says so and shows where to get it. If you used aivrelon before, nothing changes until you ask.

**New Project** also makes small projects in Python, Java, Kotlin, Go, Rust, C++ and Swift. Programs of a project run in its own folder, Python with the packages from its `.venv`.

## Workspace

Select aivrelon under Configure → Appearance to follow the workspace profile.
Balanced uses lavender panels and a console below the editor. Full IDE uses
an indigo workspace with a full-width console and diagnostics in the assistant.
Use the profile selector in the toolbar to switch. Press ⌘K to filter files,
Enter to open the first result and Escape to clear the filter. ContentView.kt
is an editable Compose sample in the demo workspace. The window uses JavaFX 25
preview APIs for the integrated macOS title bar.

## Projects

Click the project name to open a folder, return to aivrelon-demo or choose one of
the ten most recently opened or run folders. The keyboard shortcuts for Open,
Save and Search are Cmd+O, Cmd+S and Cmd+K on macOS and Ctrl+O, Ctrl+S and
Ctrl+K on Windows and Linux. Reload folder refreshes the tree.
The editor supports UTF-8 files up to 1 MiB. The tree lists up to 5,000 supported
files and skips links, hidden paths and common build output folders.
A change on disk blocks saving over someone else's work.

## Files in the project tree

Right-click a file, a folder or the empty space below them, as in IntelliJ IDEA:

- **New** — a file, a Java, Kotlin, Scala or C# type with its package, a directory or a package.
- **Cut, Copy, Paste, Duplicate**, also with files copied in Finder or Explorer.
- **Copy Path / Reference** — the absolute path, the path in the project, the file name, the path on the class path and the qualified name.
- **Rename** (Shift+F6) and **Move** (F6). For Java, Kotlin and Scala aivrelon offers to update the package, the imports and the other places that name the class. It compares words, so look at the list it shows.
- **Delete** puts the file in the Trash of the computer.
- **Reveal in Finder / Show in Explorer**, **Open in Terminal**, **Reload from Disk**.

The demo project exists only in memory. On the first change of a file aivrelon offers to save it as a folder in your home folder.

## Imports

A missing import appears by itself when only one class fits. With several, aivrelon shows a list: press Alt+Enter and choose. The imports at the top of a file are folded into one line; click it or press Ctrl+. to see them. **Configure → Editor** turns both off and sets from how many imports of one package a star is written. The usual number is 100.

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
- Fetch, Pull and Push use the current branch. Pull merges; it never rebases.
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

## Plugins

Settings → Plugins installs plugins: buttons, AI requests, snippets, themes and panels. How to make one, with or without code, is in [docs/plugins](docs/plugins/README.md) (in Russian).

Themes, live templates and external tools of JetBrains plugins install the same way. Actions and simple panels can be ported from their source code with AI in Plugin Studio: [how it works](docs/plugins/5-from-jetbrains.md) (in Russian). A starter with rules for AI assistants is in [plugin-kit](plugin-kit), ready examples are in [examples/plugins](examples/plugins/README.md).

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
response. Ordinary text and unrecognized commands are never executed.
Edits affect only the current buffer. Review and save explicitly.
Command output appears under Services. It is not automatically sent back to the model.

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

Install JDK 25, set `JAVA_HOME`, install [scala-cli](https://scala-cli.virtuslab.org/install)
and Git for Windows. Then start the app from the source:

```bat
run.cmd
```

## Build

One command fetches JDK 25 and Scala CLI into `.tools` when the computer has none, and builds:

```bat
setup.cmd
```

With both already installed:

```bat
build.cmd
```

The build runs the unit tests and creates `release\aivrelon\aivrelon.exe` with
Java included. With WiX Toolset 3 it
also creates `release\aivrelon-setup.exe`.

This is the Windows x64 version. The SDK Download Center works only
in the Mac version.

Pushing a tag such as `v1.0.1` makes GitHub build, check and publish the installer.

## Included

- Independent Swift, C++, Java, Kotlin, Go, Rust, Python, Database, Docker and AI modules.
- Notepad, Balanced and Full IDE profiles with instant switching and saved preferences.
- iOS-inspired Liquid Glass, System/Graphite/Light/Ocean/Rose/Forest/Contrast themes, eight accents and adjustable UI size. Balanced and Notepad use simplified styling.
- RichTextFX editor with line numbers, asynchronous highlighting, Ctrl+Space completion, Tab prediction, auto-imports, import cleanup, diagnostics and quick fixes.
- Selection-to-AI actions and AI-assisted error explanations.
- Real local `kimi --prompt` and `claude --print --permission-mode plan` adapters, version checks, stderr reporting and cancellation.
- Voice input (the Voice button): Russian and English, also mixed. Whisper recognizes on this computer. On the first press aivrelon asks to download whisper.cpp (9 MB) and its model (574 MB); nothing you say is sent anywhere.
- Demo debugger with breakpoints, pause/resume, step, stop, variables and logs.
- AI Debug Agent with a validated allowlist: inspect, set/remove demo breakpoints, pause, resume, step and stop. Model output cannot execute shell commands.
- Live JVM probes through JCMD: heap information and class histograms. JFR can record a 60-second profile into the selected Build project directory. AI can inspect the textual output.
- Real heap sampling and trend hints for aivrelon itself. A growing heap is reported as a hint, never as proof of a leak.
- Maven, Gradle, CMake, Cargo and Python build commands with project descriptor checks. Python includes Django, Flask, FastAPI and pytest profiles/snippets.
- Download Center for JDK 25/21, Go, Kotlin, Python via `uv`, Rust via `rustup`, Apple's Xcode installer and Maven coordinates with transitive dependencies. SDKs and Maven caches stay in the chosen directory.
- AI theme generation through a strict JSON contract with HEX and contrast validation; only validated Custom themes are applied and saved.
- English-only system UI and diagnostics.

## Prototype boundaries

The breakpoint and variable debugger remains a demonstration. The demo workspace uses in-memory sample files. Open a folder to work on disk. Service commands run in the folders you configure. Database and Docker use local demo data. JCMD/JFR diagnostics are real for a target JVM owned by the current user, but they do not turn the demo breakpoint session into a real debugger.

ChatGPT uses the local Codex login through ephemeral read-only codex exec requests. Use Check CLI to check sign-in. Each request includes the enabled context and starts a fresh session. Kimi and Claude use the existing authentication of their installed CLIs; any login error is shown unchanged. Voice input needs access to the microphone (Settings → Privacy & security → Microphone).

The specification and acceptance criteria are in `SPEC.md`.

## Python checks

**Code → Install Python Checks** puts [Ruff](https://docs.astral.sh/ruff/) and basedpyright into `~/.aivrelon/python`. Mistakes then show while you type and before a run, with fixes where the programs have them.

**Finding your way** — **Edit → Find in Files** (Ctrl/⌘+Shift+F) searches and replaces across the project. **Navigate** has Recent Files (Ctrl/⌘+E) and bookmarks, **Git → Annotate Lines** shows who changed each line.

**.editorconfig** — Tab and Shift+Tab use the indentation of the project, and saving follows its rules for line ends, the last line and spaces at the ends of lines.

**Local history** — every save keeps what the file had. **File → Local History** shows the versions and brings one back, without Git. They stay in `~/.aivrelon/history`, up to 50 for a file and 30 days.

**Spring settings** — `application.properties` and `application.yml` suggest the settings of Spring Boot and their values, read from the jars that Maven or Gradle downloaded. Nothing of the project is run.

**HTTP requests** — write requests in a `.http` file, as in IntelliJ IDEA, put the cursor on one and choose **Run → Send HTTP Request** (Ctrl/⌘+Enter). The answer opens beside the code.

**Tests tree** — **Run → Run Tests** shows the tests of Maven, Gradle and pytest in the Tests tab, with the failures first; a double click opens the place.
**Two files** — **View → Split Editor** (Ctrl/⌘+\\) puts the file beside the editor. A click in either side works there.
**Several cursors** — Ctrl/⌘+Alt+N selects the next occurrence of the word, Ctrl/⌘+Alt+Up and Down add a cursor above or below, Alt+click adds one anywhere. Esc leaves one.
**Conflicts** — **Git → Resolve Conflicts** shows yours, theirs and the result side by side, one difference at a time.

**Debugging Java and Kotlin** — click a line number, open the file with `main` and press the bug button: stop at lines and at errors, step over, into and out, look into variables. Works with plain files, Maven and Gradle.
