# aivrelon-144: what was done

- `Packs.scala`: the packs (Git, Terminal, AI, Python, Java, Kotlin, Scala, JavaScript and TypeScript, C# and .NET, Go,
  Rust, C and C++, Swift, Android, Docker, Database), the four choices and what they make of the setup. Editor only is
  the Notepad profile; the chosen packs are kept in the setting `packs` (`-` for none).
- `Toolchain.scala`: every tool of the packs with its `Need`, its recipe for aivrelon's folder, its packages of
  Homebrew, winget, apt, dnf and pacman, Xcode's tools or the maker's installer (Claude Code, Codex), and its set-up
  steps: aivrelon's Python environment with pip, Ruff, basedpyright and pytest; the Java and Kotlin language servers;
  TypeScript; the C# language server.
- `ToolRecipes.scala`: the makers' lists (Adoptium, nodejs.org with SHASUMS256.txt, go.dev, python-build-standalone with
  SHA256SUMS, services.gradle.org, Maven Central with its SHA-512, the .NET release lists with SHA-512, rustup-init with
  its .sha256, GitHub releases with the digest GitHub keeps for Kotlin, Scala CLI and CMake). Only https.
- `ToolInstall.scala`: the plan (every address, digest and command, shown before the yes) and its execution: download,
  digest, unpack beside the old folder, record, set-up commands with the tools in PATH. A wrong digest installs nothing.
- `Archives.scala`: zip, tar.gz (ustar, GNU long names, pax) and gzip, refusing paths and links that leave the folder and
  writes through a link. `Packages.Listed` carries the Unix mode, so zips keep executable bits.
- `ToolFolder.scala`: `~/.aivrelon/tools`, one folder per tool with `tool.json`; Remove. `PlatformTools.search` has the
  `bin` folders of these tools; `putPath` gives JAVA_HOME, DOTNET_ROOT, CARGO_HOME and RUSTUP_HOME of them when the
  person set none.
- `Installer`: built on `Toolchain`; apt and dnf beside Homebrew, winget and pacman; Git; the makers' installers.
- `PackWindow.scala`: the first start (instead of the welcome window) and Settings → Packs…, File → Packs…, My Setup →
  Packs: choices, packs, tools found or missing with Bring and Remove, where to put them, Download and set up, Check
  again, Use these packs. The old welcome window is gone; its ways (Presets, Set up in detail) are links in the new one.
- `PythonHelp.forTests`: a project without `.venv` runs its tests with the Python of the computer when it has pytest,
  else with aivrelon's environment.
- `docs/guide.md`: the first start, packs and tools.

## Checks

- `scripts/check.sh ArchivesTest ToolchainTest ToolInstallTest PacksTest InstallerTest AppPackWindowTest CoverageTest
  ProjectTestsTest`: green.
- `scripts/check.sh --all` on macOS: exit 0, 161 suites, 12 skipped (they need programs or settings that are not here), 251 s.
- `scripts/format.sh --test`: exit 0.

## Not checked

- No real download ran: the makers' lists are read from saved answers of 01.01.2027 (formats checked by hand with curl
  on that day), and the install runs from a fake network. A real install on this Mac is not allowed in tests.
- The window was not looked at on the screen (the owner uses it); it is checked invisibly on `AppSuite`.
- Windows and Linux: the paths of the recipes (`*/bin`, `python` on Windows, `.` for .NET) follow the makers' archives
  as documented; they are not tried on those systems.

## Review (Codex, P2, both fixed)

- A download whose set-up failed (rustup-init) counted as installed: its `tool.json` was written before the commands
  after unpacking. `Tool.found` now also wants every folder the record names (`ToolFolder.whole`), so such a tool is
  offered again (`ToolInstallTest`).
- Undo after packs did not put back whether AI was on. Packs keep it in `setup.before.ai`, and Undo restores it; a
  preset clears it (`AppPackWindowTest`). The status after packs names where Undo is (File → Presets…).
- Checked: `scripts/check.sh AppPackWindowTest ToolInstallTest ToolchainTest SettingsTest PacksTest`: green;
  `scripts/format.sh --test`: exit 0.
