# Changes of the plugin API

The plugin API is everything a plugin may rely on: `plugin.json` and
[plugin.schema.json](../../plugin-kit/plugin.schema.json), the messages between aivrelon and a script plugin, and the
traits of `aivrelon.plugin` for full access. Its version is `aivrelon.plugin.Api.version`.

- A plugin writes the major number in `"api"`. aivrelon loads a plugin whose major number is its own.
- A minor version only adds: a plugin made for 1.2 works with 1.5 unchanged.
- A new major version may take something away or change it. It comes with a way to move over, written here.
- Every change of the API adds a line to this page in the same commit. `PluginApiTest` compiles the examples with full
  access against the API, so a change that breaks them is seen at once.

## 1.6 (aivrelon-136, 30.12.2026)

- Full access: `"thread": "background"` in `plugin.json` runs `start`, `stop` and the actions of commands and events on
  a thread of the plugin's own, one after another; the window never waits for them. Every method of `PluginContext`
  does its work on the thread of the window by itself, and the answer of `ask` comes on the plugin's thread.
- Full access: `PluginContext.ui(work)` runs the plugin's own changes of the window on its thread.
- Without the field, or with `"window"`, nothing changes: such a plugin still runs on the thread of the window, and the
  check of a plugin suggests the new way.

## 1.5 (aivrelon-98 – aivrelon-101, 27.12.2026)

- Script plugins: a file that is not text (a database, a picture) does not come through `read`; with `files.read` the
  script may read it itself, only for reading and only inside the project (aivrelon-99).
- Script plugins: the editor state has the column of the cursor, `column`, from 1 (aivrelon-101).
- The documentation says that `run` never returns the output of the program to the plugin (aivrelon-98).

## 1.4 (aivrelon-62, 27.12.2026)

- Full access: `PluginContext.saveAll()` saves the changed files after asking, `filesChanged()` reads the open files
  again after the plugin wrote them.

## 1.3 (aivrelon-24, 25.12.2026)

- `source` in `plugin.json`: where the plugin comes from, to install and update it from a repository.

## 1.2 (aivrelon-7, aivrelon-8, aivrelon-14, 25.12.2026)

- Languages of snippets and commands: JavaScript, TypeScript, HTML, CSS, JSON, C# and Scala.

## 1.1 (aivrelon-4, 25.12.2026)

- Snippets with fields: `$NAME$` marks a field, `$END$` the last place of the cursor.

## 1.0 (aivrelon-1, 25.12.2026)

- `plugin.json` with commands, snippets and themes; script plugins with events, permissions and panels; full access
  through `aivrelon.plugin.Plugin` and `PluginContext`.
