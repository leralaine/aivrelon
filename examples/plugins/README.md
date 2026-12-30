# Plugin examples

How to install: in aivrelon open **Settings → Plugins → Catalog…**, where every example is offered as a package, or
**Install folder…** and choose the folder of the example.

After changing an example, raise its `version` and run `scripts/catalog.sh`: it writes `catalog.json` from these
folders ([docs/plugins/packages.md](../../docs/plugins/packages.md)).

| Example | What it shows |
|---|---|
| `explain-simply` | One request to AI. Select code and press **Explain simply** in the editor menu, on the AI panel or with ⇧⌘E (Ctrl+Shift+E on Windows). |
| `everyday-kit` | Everything else a simple plugin can do: inserting text with a question (**Add a note**, ⇧⌘T), running a program (**File history**), the `readfile` code template for Python and Java, the **Quiet mint** theme. |
| `todo-list` | A Python script with a panel. Shows all TODOs of the open file, click a row to jump to it. Needs Python 3. |
| `tidy-text` | A JavaScript script that changes text and asks AI. **Tidy this file** removes extra spaces and blank lines (⇧⌘U). Needs Node.js. |
| `markdown-view` | Full access. Draws the open `.md` file in its own panel and colours its text (⇧⌘D). |
| `focus-mode` | Full access. Hides everything but the code and enlarges the letters: the **Focus** button at the top or ⇧⌥⌘F. |
| `vulnerabilities` | Full access. The **Dependencies** panel: checks the whole dependency tree against the osv.dev database, **Update all dependencies**, a build after the update with an analysis of what broke it, and **Undo update**. Maven, Gradle, npm, `requirements.txt`, Go, Cargo. Library names and versions go to osv.dev and to package repositories; the project's own programs are needed (`mvn` or `mvnw`, `npm`, `go`…). |

Plugins with scripts add a button with two letters to the side bar: it opens the plugin's panel.

To make your own plugin, copy the folder, change `id` and `name` in `plugin.json` and install the copy.

Code template: type the start of its name and press Ctrl+Space. Theme: **Settings → Appearance → Theme**.
