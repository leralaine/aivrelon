# aivrelon-1: what was done

## Step 1. Format, check, installation and the Plugins page — 25.12.2026

**What can be done**
- Install a plugin in Settings → Plugins: from an `.aivplugin` file, a folder, or by dragging them into the window.
- See before installing what the plugin will be able to do, and refuse.
- Turn on, turn off, update (by installing a new version) and remove a plugin without a restart.
- Get understandable errors in `plugin.json`: the field name and a hint like `Did you mean "name"?`.

**What this step did not have.** Commands, snippets and themes started working at step 2. Scripts come at step 3, full access at step 6.

**Where the code is**
- `PluginManifest.scala` — the `plugin.json` format and its check.
- `PluginStore.scala` — installation, consent, enabling and removal.
- `PluginPage.scala` — the page and the consent windows.

**How it was checked**
- `PluginTest.scala`: 15 tests, including dangerous and damaged archives, links, an interrupted update and a plugin that started asking for more.
- The whole path was walked in the program window on a Mac: installation, refusal, error, turning off, removal.
- On Windows (a GitHub server) all tests passed, the program installed and started. The Plugins page was not opened by hand there.

## Step 2. Level 1 and two examples — 25.12.2026

**What can be done**
- Run plugin commands from the editor menu, the top and side bars, the AI panel, search and by keys.
- A command asks AI, inserts text or runs a program. `${input:…}` questions appear in one window.
- Insert a plugin's code snippets with Ctrl+Space and choose its themes in Appearance.
- A turned-off or removed plugin takes its buttons, keys and theme away at once.
- Install the two examples from `examples/plugins`.

**What is not there yet.** Own panels and reaction to events: those are scripts, step 3.

**Known limitation.** On Windows `run` starts `.exe` programs. Commands like `npm.cmd` are not started directly.

**Where the code is**
- `PluginCommands.scala` — placeholders, checks before a run, keys and the list of what plugins added.
- `ForgeIde.scala` — buttons, menus, search and themes in the window.

**How it was checked**
- `PluginCommandTest.scala`: 9 tests, including both examples.
- Both examples were walked through in the program window on a Mac: a request to AI, insertion with a question, cancel, file history, search, theme, turning off. A test stub answered instead of a real AI.
- A start with an already installed plugin, 7 buttons in the smallest window, occupied keys.
- A code snippet was inserted through the completion list in the program window.
- On Windows (a GitHub server) all tests passed, the program installed and started. Plugin buttons were not pressed by hand there.

## Step 3. Level 2 with panels and two examples — 25.12.2026

**What can be done**
- Install plugins with a script in Python, JavaScript, Ruby, shell or another language.
- The script learns about opening, changing and saving a file, about the selection, its commands and buttons.
- The script can show a message and a panel, read and change text, open a file, ask AI, run a program.
- A panel consists of text, buttons, fields, lists, tables, switches and sliders and takes the program's theme by itself.
- Install the `todo-list` and `tidy-text` examples.

**Protection**
- An action without permission is rejected and explains what to add to `plugin.json`.
- A hung, crashed or too talkative script is stopped. After the second failure the plugin is turned off; the reason is shown on the Plugins page.
- An edit does not overwrite what was typed after the event, and is undone with Undo.
- Scripts do not work in the Notepad profile. They end when the program is closed.

**What is not there yet.** Instructions and rules for AI (step 4), the Fix with AI button (together with Plugin Studio, step 5), starting without plugins after a failed start (step 6, where a plugin can first prevent the start).

**Where the code is**
- `PluginScript.scala` — the script process: events one at a time, time to answer, stopping.
- `PluginScripts.scala` — permissions and actions, starting and stopping.
- `PluginPanel.scala` — a panel from data.

**How it was checked**
- `PluginScriptTest.scala`: 16 tests with real scripts, including both examples.
- Both examples were walked through in the program window on a Mac: panel, jump to a line, update while typing, edit and Undo, a question to AI (a test stub answered), Notepad, failure, turning off, closing.
- On Windows (a GitHub server) the program installed and started, all 16 script tests ran and passed. Panels were not opened by hand there.
- 14 tests are skipped on Windows. One of them concerns plugins: refusal of links in a plugin folder (step 1).

## Step 4. Rules for AI, schema and instructions — 25.12.2026

**What can be done**
- Make a first plugin by the `docs/plugins` instructions without programming.
- Copy the `plugin-kit` starter, open it in Claude Code, Codex or Kimi and describe an idea in words. The AI finds the rules itself.
- Get hints of `plugin.json` fields in editors that understand JSON Schema.
- Check a plugin with one command, `--check-plugin`: it runs the script on a trial file and presses everything it showed once. Programs and AI are not run.

**What is not there yet.** The starter is in the repository, not in the program itself. A "create a plugin" button will appear in Plugin Studio (step 5). The chapter on full access is a plan until step 6.

**Where the code is**
- `PluginFormat.scala` — the only description of the format. The schema, the tables for AI and the reference are made from it.
- `PluginCheck.scala` — checking a plugin without a window.
- After a change of the format the files are updated by running the tests with `AIVRELON_WRITE_DOCS=1`.

**How it was checked**
- `PluginDocsTest.scala`: 7 tests. The schema and the program judge every field the same way; every code example of the instructions and rules works.
- `--check-plugin` was checked in a separately built program on a Mac.
- A real AI has not yet been asked to make a plugin by these rules.
- On Windows (a GitHub server) all 7 tests of this step passed, and `--check-plugin` in the installed program confirmed the starter and both script examples. This is now checked at every Windows build.

## Step 5. Plugin Studio — 25.12.2026

The program lives in a separate private repository, `aivrelon-plugin-studio`, which also holds its list of what was done.

**What changed in aivrelon**
- `PluginTry.scala`: once a second aivrelon looks whether Studio asks to try a plugin. Notes older than ten minutes are not counted.
- The first time and on new permissions consent is asked. Other updates install themselves, the script is restarted.
- At start aivrelon writes down where it is installed so that Studio can open it.

**How it was checked**
- 2 new tests in `PluginTest.scala`.
- In the aivrelon window on a Mac: the question, one question for two notes, a silent update, the question about new permissions, refusal, a plugin with an error.
- A real ChatGPT made from one sentence a plugin that passed the check.
- On Windows (a GitHub server) the checks of aivrelon and Plugin Studio passed. Handing a plugin from Studio to aivrelon was not tried by hand there.

## Step 6. Level 3 and two examples — 25.12.2026

**What can be done**
- Install plugins that work inside aivrelon: own panels, buttons, styles, colouring of new languages, direct access to the window.
- Write them in Java without installing anything: aivrelon builds the plugin itself.
- Install the `markdown-view` and `focus-mode` examples.

**Protection**
- Everything a plugin added through `context` disappears when it is turned off.
- A plugin error does not close aivrelon; the reason is shown on the Plugins page.
- After a failed start level 3 plugins wait for the user's decision.
- They do not work in the Notepad profile.

**What is missing.** A hung level 3 plugin stops the whole window: it works inside the program. Force-closing helps, the next start will be careful.

**Where the code is**
- `aivrelon/plugin/Plugin.scala` — what a plugin author sees.
- `PluginBuild.scala` — building and loading, `PluginModules.scala` — starting, errors, careful start.

**How it was checked**
- `PluginModuleTest.scala`: 9 tests; the code examples of the instructions and rules are built in `PluginDocsTest.scala`.
- In the window on a Mac: installation, the panel while typing, colouring, Focus mode, turning off in the middle of it, two errors in a row, Notepad, careful start.
- Building the examples was checked in a separately built program.
- On Windows (a GitHub server) all tests of this step passed, both examples were built in the installed program.
- Once the installed program on Windows did not open a window within 20 seconds. The reason was not found: after that 16 starts in a row took 2–5 seconds. Now every Windows build starts the program 15 times and on a hang shows where it stopped.
