# aivrelon-144: Light base and packs, chosen at the first start (R2)

Roadmap items R2 and R8 ([roadmap](../../docs/roadmap.md)) are built in three branches, each stacked on the one before:

| Branch | What |
| --- | --- |
| aivrelon-144 (this one) | Packs, the tools they need (found, downloaded, set up, removed), the first-start window |
| next | The base without pack contents: Kotlin and Java formatting in packages of kind `pack`, loaded only when installed; the build scripts and the release |
| next | R8: import of keys, themes, settings and recent projects from IntelliJ IDEA and VS Code, in the same window |

## Problem

The first start offers presets of kinds of work and a detailed setup, but everything is already inside the app. A
missing program is sent to its site or to Homebrew, winget or pacman in a terminal; nothing is set up after it (no
environment for Python, no language server), apt and dnf are not known, and nothing can go into aivrelon's own folder.

## What changes

1. **Packs** (`Packs.scala`): the editor is the base and is always there. Packs: Git, Terminal, AI (assistant, MCP, the
   issue-to-PR pipeline), Python, Java, Kotlin, Scala, JavaScript and TypeScript, C# and .NET, Go, Rust, C and C++,
   Swift, Android, Docker, Database. A pack names what it turns on in the window (languages, panels, tabs, AI) and the
   tools it needs. The four choices: **Editor only** (no pack, the Notepad profile), **Editor, Git, terminal and AI**,
   **Full** (every pack) and **Custom** (starts from what is on now). In each choice the packs are checkboxes; ticking one
   makes the choice Custom.
2. **Tools** (`Toolchain.scala`): every tool a pack needs, how it is found (the `Need` checks of `Presets.scala` plus
   aivrelon's own folder), how it comes into aivrelon's own folder and by which package of Homebrew, winget, apt, dnf or
   pacman, and what sets it up afterwards:
   - Python: the interpreter, aivrelon's virtual environment `~/.aivrelon/python` with pip, the checks (Ruff,
     basedpyright) and pytest; the debugger of aivrelon needs only the interpreter.
   - Java: JDK 25, Maven, Gradle, the Java language server. Kotlin: JDK, the Kotlin compiler, Gradle, the Kotlin
     language server. Scala: JDK and Scala CLI. JavaScript and TypeScript: Node.js with npm and TypeScript. .NET: the
     SDK and the C# language server. Go: Go. Rust: rustup with cargo. C and C++: a compiler and CMake. Git, Swift,
     Android, Docker and the AI programs only through the system or their own installers.
3. **Where tools go** is asked every time, for the tools of that one press: aivrelon's own folder `~/.aivrelon/tools`
   (the default: no administrator rights; each tool is removed with one button) or the system manager of this computer.
   What is found is not installed again.
4. **Downloads into aivrelon's folder** take the current version from the maker's own list (Adoptium, nodejs.org,
   go.dev, python-build-standalone, services.gradle.org, Maven Central, builds.dotnet.microsoft.com, static.rust-lang.org,
   GitHub releases of Kotlin, Scala CLI and CMake). Before anything is downloaded the window shows every address, the
   SHA-256 (or SHA-512) the maker publishes for it and every command that runs afterwards; only a yes starts it. A file
   whose digest differs is deleted and nothing is installed. Archives (zip, tar.gz, a single .gz) are unpacked by
   aivrelon itself: no path may leave the tool's folder, a link may point only inside it.
5. **The system manager** (`Installer`): apt and dnf come beside Homebrew, winget and pacman; Git is added. The commands
   run in a terminal as today, because they may ask for a password. **Check again** finds what they installed; the set-up
   steps then run in aivrelon.
6. **Programs find the tools**: `PlatformTools.search` includes the `bin` folders of the tools in aivrelon's folder, so
   runs, builds, tests, debuggers and language servers use them; a JDK there becomes `JAVA_HOME` for programs when none
   is set.
7. **The window** (`PackWindow.scala`) replaces the welcome window at the first start and opens from Settings → Packs… and
   from My Setup. It shows the four choices, the packs with what is found and what is missing, the question where tools
   go, **Download and set up**, **Remove** for each tool of aivrelon's folder and **Use these packs**. Using packs
   changes the setup as a preset does (Undo stays in My Setup); accounts and the look are not touched.

Not in this branch: the base without pack contents and its build (next branch), the import of R8 (the branch after it).

## Decisions asked by the roadmap

- **The list of packs**: above. Terminal has no tool; Database has none either (it talks to the servers itself).
- **How a tool is checked after download**: by the digest its maker publishes over HTTPS beside the file or in the same
  list; a pack of aivrelon itself (next branch) by the digest in `catalog.json` on `main`, as plugins.
- **How the base starts without a pack's classes, its target size**: the next branch.

## Tests

- `PacksTest`: the four choices, what a choice turns on, Editor only is Notepad, Full has every pack, ticking makes
  Custom, the tools of the chosen packs without doubles.
- `ToolchainTest`: finding in aivrelon's folder, the maker lists read from saved answers (no network) for every system
  and processor, digests, the plan in words (addresses, digests, commands), apt/dnf/brew/winget/pacman commands.
- `ArchivesTest`: zip and tar.gz with links, executable bits, paths that leave the folder, links that point outside.
- `ToolInstallTest`: a whole install from a fake network into a temporary folder, a wrong digest installs nothing,
  removal, the `bin` folders reach `PlatformTools`.
- `AppPackWindowTest` (AppSuite, invisible window): the first start opens the window, a choice ticks its packs, Use
  changes the setup, Settings → Packs… opens it again.
