# aivrelon plugins — specification

Status: approved 25.12.2026
Branch: `aivrelon-1`
Principle: easy to learn, hard to master. A first plugin takes a couple of minutes without code, and an experienced author can rebuild almost the whole program.

## 1. Why

Today aivrelon can be changed only in its source code. Plugins give this to any user: alone or with the help of AI, without rebuilding the program.

## 2. Three levels

All levels use one folder and one file, `plugin.json`. To move to the next level a plugin need not be rewritten: a file is added to it.

| Level | What the author writes | What can be done |
|---|---|---|
| 1. Simple | Only `plugin.json`, no code | Buttons and commands, ready requests to AI, code snippets, themes, hot keys |
| 2. Smart | A script in any language | React to events, change text, show own panels, ask AI |
| 3. Full | Code in Scala, Java or Kotlin | Change any part of the window, add languages, editors and tools |

### Level 1 example

The whole plugin. It adds a button that asks AI to explain the selected code:

```json
{
  "id": "explain-simply",
  "name": "Explain simply",
  "version": "1.0.0",
  "api": 1,
  "commands": [
    {
      "id": "explain",
      "title": "Explain simply",
      "show": ["editor-menu", "ai-panel"],
      "shortcut": "Shortcut+Shift+E",
      "ask": "Explain this code in simple words:\n${selection}"
    }
  ]
}
```

## 3. Scenarios

- **PS-01. Install.** The user opens Settings → Plugins, presses Install and chooses an `.aivplugin` file or a folder. The program shows what the plugin will be able to do and asks for consent.
- **PS-02. Manage.** In the same list a plugin can be turned off, turned on, updated and removed. Changes work at once, without a restart.
- **PS-03. Create with AI.** The user describes an idea in ordinary words. The AI writes the plugin, the program checks it, shows the result and offers to install it.
- **PS-04. Create yourself.** The author takes a ready example, changes it and sees the result in aivrelon at once.
- **PS-05. Share.** A plugin is packed into one `.aivplugin` file that can be sent to another person.
- **PS-06. Fix.** If a plugin broke, aivrelon keeps working, turns it off and shows an understandable error. The Fix with AI button hands the error to AI.

## 4. Requirements

### PR-01. Plugin folder
- Place: `~/.aivrelon/plugins/<id>/`.
- `plugin.json` is required. The rest is optional: `main` (script, level 2), `jar` and `class` (level 3), `icon`, `README.md`.
- `id`: lowercase Latin letters, digits and hyphen, up to 64 characters. It is unique.
- An unknown field or an error in `plugin.json` gives a message with the field name and a hint. The plugin is not started then.
- `.aivplugin` is a zip of this folder. Files with paths outside the folder are rejected. Links in a folder are rejected, and in an archive become ordinary files. Limit: 5000 files and 200 MB.

### PR-02. Level 1: no code
- `commands`: exactly one action of `ask` (a request to AI), `insert` (insert text) or `run` (run a program).
- `run` is given as a list of arguments, without a shell command line.
- Placeholders: `${selection}`, `${file}`, `${fileName}`, `${language}`, `${project}`, `${input:Question}`.
- A program of `run` receives full paths. A request to AI and inserted text receive the path inside the project, so as not to reveal the computer's folders.
- If something is missing (no selection, the file is not saved, AI is off), the command does not start and says what to do.
- `shortcut` contains Shortcut, Ctrl or Alt. Occupied keys stay with aivrelon or the first plugin, and the Plugins page reports it.
- `snippets`: code templates for chosen languages.
- `themes`: the same checked format as a theme from AI (FR-10), with a contrast check.
- Where to show a command: editor menu, top bar, side bar, AI panel, command search.

### PR-03. Level 2: script
- aivrelon starts the script as a separate process and exchanges JSON lines with it through stdin and stdout.
- Events: a file opened, changed or saved; the selection changed; a command called; a button pressed in the plugin's panel.
- Actions: show a message or a panel, read and change text, open a file, ask AI, run a program.
- A panel is described by data: text, button, field, list, table, switch, slider. It takes the program's style and theme by itself.
- A text edit is undone with Undo.
- After every event the script prints `{"do":"done"}` and only then gets the next. The editor state comes with the event, so a simple script need not request anything.
- Events about opening, changing, saving and selection come only if listed in `events`. The text of a file comes only with the `files.read` permission.
- The program for `.py`, `.js`, `.rb` and `.sh` is found by itself, for others `runtime` sets it.
- An edit of the whole file carries the `version` from the event. If the text changed since, the edit is skipped.
- A script may ask AI only after an action of the user, no more than five times and one request at a time. A panel also comes forward only in answer to the user.
- 10 seconds are given for an answer. A hung or crashed script is stopped and does not disturb the editor.

### PR-04. Level 3: full access
- The plugin implements `aivrelon.plugin.Plugin` with the methods `start(context)` and `stop()`.
- `context` gives everything level 2 has, and direct access to the JavaFX window: panels, editor, menus, styles.
- Everything a plugin added through `context` is removed when it is turned off.
- aivrelon builds Java sources from the `src` folder itself on installation. Plugin code is not run before consent. A plugin in Scala or Kotlin brings a ready jar.
- A plugin that failed to start is turned off at once, others after the second error within 10 minutes.
- Every plugin is loaded separately, so their libraries do not conflict.

### PR-05. Permissions
- A plugin lists what it needs: `files.read`, `files.write`, `run`, `ai`, `full`. Without a permission the action is rejected.
- The permissions `ai` and `run` for level 1 commands and `full` for level 3 are derived by themselves: they need not be written, but are shown on installation.
- Consent is asked on installation and again if an update asks for more.
- `ai` obeys the AI Access settings: a plugin does not see what the user closed to AI.
- **An honest boundary.** Permissions limit actions through aivrelon. A level 2 script remains an ordinary program on the computer, and level 3 code works inside aivrelon. Before installing a level 2 or 3 plugin the program warns plainly: install only if you trust the author.

### PR-06. Reliability
- A plugin error does not close aivrelon and does not lose changes in files.
- After a failure a script is started again, and after the second failure within 10 minutes the plugin is turned off. The reason is shown on the Plugins page.
- If aivrelon could not start with plugins, next time it opens without level 3 plugins and says so. Scripts work separately and cannot prevent the start. A start that broke within the first 10 seconds counts as failed.
- In the Notepad profile level 2 and 3 plugins are not started.

### PR-07. Versions
- `api: 1` is the number of the rules a plugin was written for. New fields are added without changing the number.
- A plugin with an unknown number is not started and explains why.

## 5. Plugin Studio: a program for making plugins

A separate private repository, `aivrelon-plugin-studio`. An ordinary program with a window and an installer; no terminal is needed.

- **SR-01. Start.** Three ways: describe an idea to AI, take a ready example, start from an empty plugin.
- **SR-02. AI.** The same Codex, Kimi and Claude as in aivrelon. The AI receives the rules of PR-08, writes files into the plugin folder and touches nothing outside it. What will change is visible before writing.
- **SR-03. Check.** The Check button finds errors in `plugin.json`, extra permissions and a failed start. An error can be given to AI with one button.
- **SR-04. Try.** The Try button opens the plugin in aivrelon. After a file is saved it updates by itself. Studio puts a note with the plugin path into `~/.aivrelon/try`, and aivrelon checks it itself, asks consent the first time and asks again if the plugin asks for more.
- **SR-05. Pack.** The Pack button creates `.aivplugin`.
- **SR-06. Examples.** At least two for each level, all checked by tests.

### PR-08. Rules for AI and for a person
Every new plugin receives:
- `AGENTS.md` — rules that Codex and Kimi read themselves: format, levels, permissions, prohibitions, how to check yourself;
- `CLAUDE.md` — a link to `AGENTS.md`, so that Claude picks up the same rules;
- `plugin.schema.json` — the exact format, from which the editor and AI suggest fields.

The rules require: take the simplest level that solves the task; ask only for needed permissions; store no passwords or keys; check the plugin before handing it over.

The instructions for people are split like the levels: "Your first plugin in 5 minutes", "A plugin with a script", "Full access", "Reference". The rules, reference, schema and check come from one description (`PluginFormat.scala`), so they do not diverge.

Check a plugin without a window: `aivrelon --check-plugin <folder> [report file]`.

## 6. How we will know it is done

1. The example of section 2 installs and works without a single line of code.
2. A person without experience makes a working button by the instructions in 5 minutes.
3. From a one-sentence description AI creates a plugin that passes Check.
4. A script with an endless loop and a plugin with an error do not stop the editor.
5. An action without permission is rejected at every level where aivrelon checks it.
6. A level 3 plugin adds its panel, and after turning off it disappears.
7. All of this passes automatically on Mac and Windows.

## 7. Order of work

1. Format, check, installation and the Plugins page. **Done.**
2. Level 1 and two examples. **Done.**
3. Level 2 with panels and two examples. **Done.**
4. Rules for AI, schema and instructions. **Done.**
5. Plugin Studio in a separate repository. **Done.**
6. Level 3 and two examples. **Done.**

After every step the application starts and the tests pass.

## 8. What there will not be yet

- A common plugin store: plugins are shared as files.
- Automatic updates from the internet.
- Isolation of scripts by system means (see PR-05).

## 9. Confirmed decisions

1. **Plugin Studio is a separate program with a window.** No terminal is needed with it.
2. **Level 3 is done last.** Simple plugins appear earlier, and full access stands on a checked base.
3. **Level 2 and 3 plugins are installed after a warning, not forbidden.** Without this, maximum customization is impossible.
