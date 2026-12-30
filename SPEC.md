# aivrelon — prototype specification

Status: the first prototype, 25.12.2026. Out of date in places (the terminal, the Claude command, versions): what the program does now is in the code, `docs/guide.md` and `specs/`.
Platform: macOS arm64, Scala 3, JDK 25, JavaFX 27
Principle: a native JVM desktop application, without Electron, Chromium or Node.js at runtime.

## 1. Goal and boundaries

aivrelon is a modular desktop IDE that the user assembles like a construction set: languages, databases, Docker, AI and debugging tools are switched on independently. The Notepad profile keeps a fast editor, Balanced adds working panels, Full IDE includes the whole toolset.

The prototype must be a running application, not a static mock-up. Every visible control does something. Compiling Swift/C++/Java/Kotlin/Go, connecting to external database servers and running arbitrary code are not part of the first slice; the matching scenarios are clearly marked as demo. Kimi and Claude, on the contrary, connect to the CLIs the user really has installed.

## 2. Roles and main scenarios

### US-01. Assemble your own IDE
The user opens the constructor, turns off the languages and integrations they do not need, chooses a performance profile and a theme. The workspace changes at once; the settings are kept between launches.

### US-02. Edit a project
The user picks a file of a supported language, edits code with line numbers and asynchronous highlighting, switches between open tabs. Changes are not lost when switching files within a session.

### US-03. Work with data and containers
With the database module on, the user sees demo tables and runs a limited SQL-like query. With Docker on, they see containers, start and stop them and read logs. A module that is off disappears from the navigation and from the AI context.

### US-04. Use the real Kimi and Claude CLIs
The user chooses Kimi, Claude or Codex, checks that the CLI is available and sends a prompt. The prompt goes to the program on its standard input, never on its command line. Claude is called as `claude --print --permission-mode default --tools ""`, Kimi as `kimi` with an agent file without tools and `--prompt --stdin --output-format stream-json`. The answer and errors are shown in the chat. The call does not block the UI and can be cancelled.

In the first slice Codex has no local adapter and is marked "not configured". Presenting a local template answer as an answer of a real model is forbidden.

### US-05. Control the access of AI
Separate switches allow adding to the prompt: the code of the active file, the content of the current demo database, the latest terminal output and the debugger state. Database access works only with the database module on. Secrets and environment variables are not sent.

The CLI receives no arbitrary shell commands from the IDE. In the first slice data is reached through a limited text context, not through unlimited tool execution by the model.

### US-06. Debug with an observable state
The user starts a demo debug session, sets and removes a breakpoint on the current line, pauses, steps and stops the session. Console, stack/line, variables and status change together. AI receives this snapshot only when permitted.

### US-07. Work in a terminal
The terminal supports `help`, `clear`, `pwd`, `ls`, `date`, `java -version`, `kimi --version`, `claude --version`, `docker ps`, `db tables`, `run`, `debug`, `ai status`. Real CLI versions are queried through ProcessBuilder. An unknown command returns a clear error and a hint about `help`.

### US-08. Get help right in the editor
The user calls completion with Ctrl+Space or accepts a local prediction with Tab. A selected fragment is sent to AI together with any question. The Organize Imports and Remove Unused Imports commands change only the matching import blocks.

### US-09. Fix an error with AI
Local diagnostics highlight the problem line and offer a deterministic quick fix. The user can apply it or send the error message, the code line and the surrounding context to the real Kimi/Claude CLI. The model's answer is not applied to the file automatically.

### US-10. Dictate a request
The microphone button starts a native macOS helper built on Speech/AVFoundation. The recognized text is inserted into the AI field; pressing again or Stop ends the recording. A missing permission, microphone or helper is shown as an exact error. Voice is not sent to an external CLI before Send is pressed.

### US-11. Build JVM, C/C++ and Rust projects
The Build panel detects Maven, Gradle, CMake and Cargo, shows the available commands and the project descriptor. Run starts the real CLI only when the matching descriptor exists (`pom.xml`, `build.gradle[.kts]`, `CMakeLists.txt`, `Cargo.toml`); otherwise it shows the exact requirement. Rust is an independent language module with an editor, completion and a demo runner.

### US-12. Generate a theme with AI
The user describes the mood of a theme. The IDE calls the chosen real CLI with a strict JSON contract, validates the HEX colours and the text/background contrast, then applies a Custom theme. An invalid answer does not change the current theme and shows the reason.

### US-13. Work in English only
All system labels, actions, diagnostics, demo logs and settings are in English. The user's prompt and the model's answer keep their own language.

### US-14. Delegate safe debugging to AI
The user calls the AI Debug Agent. The model receives a permitted snapshot and returns exactly one JSON action from the allowlist: inspect, set/remove breakpoint, pause, resume, step or stop. aivrelon validates the action before applying it. Breakpoints and stepping belong to the demo session and are clearly marked.

### US-15. Inspect the memory of a live JVM
The user enters the PID of a JVM process they can access and runs a JCMD heap/class histogram or a 60-second JFR recording. The text result can be given to AI for analysis. Heap growth is only a sign of a possible leak, not proof. JFR is saved into the chosen Build project directory.

## 3. Functional requirements

### FR-01. Modules
- Independent switches: Swift, C++, Java, Kotlin, Go, Rust, Python, Database, Docker, AI.
- Turning a language off hides its files and forbids running its demo project.
- Turning AI off hides the panel and stops the active CLI process.
- Module state is stored in Java Preferences.

### FR-02. Performance profiles
- Notepad: no background highlighting, no AI/DB/Docker panels, no extended analysis; the editor and terminal remain.
- Balanced: highlighting, AI and the modules the user turned on.
- Full IDE: additionally shows Problems, Metrics and an extended debug inspector.
- Switching profiles does not restart the application.

### FR-03. Appearance
- Visual language: iOS-inspired Liquid Glass after the attached reference, violet-blue translucency, thin specular borders, soft shadows and superellipse icons; it is not a web page and not Electron.
- System font SF Pro Text/SF Mono through the local macOS font stack; no external font downloads are needed.
- Themes System, Graphite, Light, Ocean, Rose, Forest and High Contrast.
- System reads AppleInterfaceStyle and updates the look when the system switches between light and dark.
- Full IDE uses the rich glass of the first reference; Balanced/Notepad use the simplified composition of the second.
- Accents Violet, Blue, Lime, Mint, Cyan, Rose, Amber and Orange.
- UI font size 12–16 px; density Compact/Comfortable.
- Notepad turns off blur, decorative gradients and animated effects; Full IDE turns on maximum depth.
- All themes have readable contrast and visible focus.
- The application icon is drawn in `AppIcon`: saturation, depth (from flat to deep) and theme colours are adjustable; the Dock changes at once, the chosen icon is stored in the bundle without changing the signature.

### FR-04. CLI adapters
- Commands are searched in PATH and the standard user directories (`~/.kimi-code/bin`, `~/.local/bin`).
- The search result is cached inside the process; a re-check button clears the cache.
- Timeout of a prompt request is 120 seconds, of a version request 10 seconds.
- One active prompt per provider; the Stop button destroys the process.
- stdout/stderr are read in the background; the result returns on the JavaFX Application Thread.
- A start error, an authorization error or a non-zero exit code is shown without changing the error text.

### FR-05. Debugger
- States: Idle → Running ↔ Paused → Finished/Stopped.
- Step is allowed in Paused; Pause in Running; Resume in Paused; Stop in Running/Paused.
- The log holds time, level and message.
- A breakpoint on the current line is kept for the active file within the session.

### FR-06. Database, Docker, terminal
- The SQL demo supports `SHOW TABLES` and `SELECT * FROM <table> [LIMIT n]`.
- The Docker demo changes a container's state and writes an event to the log.
- The terminal keeps the last 300 lines; `clear` clears only the output.
- Every blocking command runs outside the UI thread.

### FR-07. Editor Intelligence
- Ctrl+Space opens a list of language-aware completions; choosing one inserts a snippet at the caret.
- A local prediction engine offers a continuation for known patterns; Tab accepts, Esc hides. In Notepad only completions remain, prediction and background analysis are off.
- Auto Import adds a known import for an unresolved symbol from a limited Java/Kotlin/Swift/Go/C++ catalogue.
- Remove Unused Imports removes only provably unused lines; unknown wildcard and side-effect imports are kept.
- First-slice diagnostics: unbalanced brackets, an unclosed string, known errors of the demo code. Each has a line, a message and an optional fix.
- "Ask AI" sends the chosen diagnostic and code but does not apply the generated patch automatically.

### FR-08. Voice input
- The native helper is compiled from `native/VoiceCapture.swift` by the system `swiftc`; the JVM starts it as a separate process.
- A recording lasts up to 2 minutes; the helper (macOS 26+) recognizes English and Russian at the same time and prints JSON lines, so text appears in the field during speech.
- Punctuation for English is set by Apple, for Russian by `Dictation.russian` from pauses and conjunctions.
- The UI has the states Recording/Processing/Ready and a stop button.
- The voice scenario must not be claimed as checked without a real permission and a finished recording; in that case it is marked "needs checking by the user".

### FR-09. Build tools
- Independent Maven, Gradle, CMake and Cargo adapters with the commands version, clean, build and test.
- The project descriptor is checked before a run; the command is formed as Seq[String] without shell interpolation.
- Output, exit code and cancellation are shown in Build/Terminal; the UI is not blocked.
- Rust is added to language modules, file tree, completion, diagnostics and the demo runner.

### FR-10. Theme customization contract
- `ThemeDefinition`: id, name, base (dark/light), background, panel, text, muted, accent, codeBackground.
- All colours are `#RRGGBB`; text/background contrast ≥ 4.5:1; accent/codeBackground contrast ≥ 3:1 for UI checks.
- An AI response is accepted only as a JSON object without markdown and without extra keys acting as commands.
- User CSS is not executed; only validated tokens are applied.
- A Custom theme is saved in Preferences; System/Graphite/Light/Ocean/Rose/Forest/Contrast stay available.

### FR-11. English UI
- System strings and diagnostics are English only; translation of the existing UI is done centrally.
- Voice input understands `en-US` and `ru-RU`.

### FR-12. Download Center
- Catalogue of installations: JDK 25/21, Go, Kotlin compiler, Python through uv, Rust through rustup, Maven libraries.
- All SDKs are installed only into the local folder the user chose; system Java and PATH are not changed.
- Downloads run over HTTPS in the background, have cancel and exact stderr/exit code; archives are unpacked without writing outside the target directory.
- A Maven coordinate `group:artifact:version` is resolved through Scala CLI/Coursier with transitive dependencies.
- Swift and C++ on macOS use the Xcode toolchain: if it is missing, the system requirement is shown, with no invented installation.

### FR-13. Python frameworks
- The Python module supports Django, Flask, FastAPI and pytest snippets.
- The Build panel offers the development commands of the chosen framework and `python3 -m pytest`.

### FR-14. AI Debug Agent and JVM diagnostics
- The model's answer for a debug action is one JSON object; unknown actions and invalid line numbers are rejected.
- Only inspect, set/remove breakpoint, pause, resume, step and stop are allowed; shell commands from the model are not executed.
- AI actions control the demo debugger and are not presented as native debugging of the edited source.
- JCMD allows only GC.heap_info, GC.class_histogram and JFR start/stop for a numeric PID; the JFR summary is read through the system jfr.
- The heap history of aivrelon is collected in the background, keeps the last 120 samples and sends no secrets.
- AI analysis of real JVM output works in inspection-only mode without actions on the demo debugger.

### FR-15. One style and theme settings

- All windows, panels, menus and dialogs use the same `-forge-*` tokens from `Theme.Tokens` and the `Ui` helpers. Unstyled JavaFX system dialogs are not used.
- Theme strength (0–100, default 100) and Liquid Glass (0–100, default 75) apply at once to all open windows and are saved.
- Main text keeps a contrast of at least 4.5:1 at any slider values. Notepad is always flat, Contrast ignores both sliders.

### FR-16. Git

- Status, index, commit, history, diff, branches, merge, conflicts, fetch, pull, push and clone through the installed Git.
- Discarding changes and deleting branches needs confirmation. Pull does not rebase, push does not force.
- The token is stored only by Git's credential helper.

### FR-17. Pull requests

- GitHub, GitLab and Bitbucket Cloud: list of open requests, comment threads, jump to a line, reply, create a request.
- AI actions on a comment: Analyze, Fix as suggested, Find a better fix. The text of a comment counts as untrusted data.
- An AI edit is applied only to the editor buffer and only after review.

## 4. Non-functional requirements

- NFR-01: JDK 25 is supplied locally for development; system Java is not changed.
- NFR-02: after warm-up the target cold start is ≤ 4 seconds on the current machine; switching a panel ≤ 100 ms.
- NFR-03: highlighting and CLIs never run on the JavaFX Application Thread.
- NFR-04: lists of files, tables and containers use virtualized JavaFX controls.
- NFR-05: a code file up to 100 KB is highlighted asynchronously; a stale result is not applied.
- NFR-06: the application needs no Node.js, Electron or browser to work.
- NFR-07: processes end on exit; settings are saved without plaintext secrets.

## 5. Architecture contracts

- `IdeState` — the only observable state of modules and settings.
- `CliLocator` — pure executable search plus path diagnostics.
- `CliRunner` — ProcessBuilder, timeout, cancel, stdout/stderr; no JavaFX dependency.
- `AiService` — chooses the Kimi/Claude adapter and forms the permitted context.
- `DebugSession` — a state machine and variable snapshots; no JavaFX dependency.
- `TerminalService` — parses a limited set of commands; no unrestricted shell.
- `CompletionEngine` — pure language-aware completions, predictions and import transforms.
- `DiagnosticsEngine` — pure code analysis and small verifiable fixes.
- `VoiceService` — life cycle of the native Speech helper; no recording without an explicit action of the user.
- `ForgeIde` — only JavaFX composition, bindings and view handlers.

## 6. Acceptance tests

| ID | Check | Expected result |
|---|---|---|
| AT-01 | Turn Kotlin off | Kotlin files are hidden; the module stays off after a restart |
| AT-02 | Choose Notepad | AI/DB/Docker hidden; editor available; highlighting off |
| AT-03 | Change Graphite → Light → Ocean | The contrasting theme changes without a restart |
| AT-04 | Check CLI | For Kimi and Claude the real path and version are shown, or the exact error |
| AT-05 | Send a prompt to Kimi | A real `kimi --prompt` is created; the UI stays responsive; answer/stderr visible |
| AT-06 | Send a prompt to Claude | A real `claude --print` is created; the UI stays responsive; answer/stderr visible |
| AT-07 | Forbid access to the terminal | The prompt has no terminal output |
| AT-08 | Cancel a prompt | The process ends, the chat shows the cancellation, the UI is available |
| AT-09 | Debug → Pause → Step → Stop | States are respected; line, variables and logs changed |
| AT-10 | `SELECT * FROM builds LIMIT 2` | Exactly two rows of builds are shown |
| AT-11 | Stop the postgres container | Status stopped, event in the log, AI sees the change |
| AT-12 | `kimi --version` in the terminal | The real version or stderr is shown, not a stub |
| AT-13 | Build the project | Scala CLI compiles and builds the application on JDK 25 without errors |
| AT-14 | Cold start | The window appears; no uncaught exception in the logs |
| AT-15 | Ctrl+Space → choose a completion | The snippet is inserted at the caret |
| AT-16 | Prediction → Tab | The offered continuation is inserted once |
| AT-17 | Select code → Ask AI | The prompt gets exactly the selection and the user's question |
| AT-18 | Organize/Remove Imports | Used imports kept; an unused known import removed |
| AT-19 | Add an unclosed bracket | The line is marked; Problems holds a message and a quick fix |
| AT-20 | Ask AI about error | The real CLI receives the diagnostic and context; the file is not changed automatically |
| AT-21 | Press the microphone | The native helper starts or the exact permission error is shown; text is inserted after recognition |
| AT-22 | Choose an SDK and folder in Downloads | Commands run in the background and write only into the target; cancel stops the process |
| AT-23 | Enter a Maven coordinate | Scala CLI resolves the library and transitive dependencies into an isolated cache |
| AT-24 | Generate a Custom theme | Only valid JSON with enough contrast is applied and saved |
| AT-25 | AI Debug Agent → set breakpoint | A valid JSON action changes only the demo debugger; an unknown action is rejected |
| AT-26 | JVM Heap info / Class histogram | JCMD returns real output or the exact PID/attach error; AI works inspection-only |

## 7. Definition of Done

1. All of AT-01…AT-26 are done or explicitly listed as not done.
2. Unit tests pass for the CLI locator/runner, the debug state machine and the terminal parser.
3. The application is built on the local JDK 25 and started as a desktop process.
4. The main scenarios are checked in a real window; visual defects are fixed.
5. README holds the exact run commands and the limits of the prototype.
