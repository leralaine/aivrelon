# 4. Full access

Such a plugin works inside aivrelon and can change any part of the window: add panels, tools and its own editor, colour new languages, change styles. It is written in Java, or in Scala or Kotlin if you like.

**Think of a [script](3-script.md) first.** A script is simpler, and its failure does not disturb the program. Full access is needed when the ready panel elements are not enough or the window itself has to change.

## First plugin

The plugin folder:

```text
my-plugin/
  plugin.json
  src/example/Hello.java
```

`plugin.json`:

```json
{
  "$schema": "./plugin.schema.json",
  "id": "hello-panel",
  "name": "Hello panel",
  "version": "1.0.0",
  "api": 1,
  "description": "Counts the lines of the open file in a panel of its own.",
  "jar": "plugin.jar",
  "class": "example.Hello",
  "thread": "background",
  "commands": [
    { "id": "show", "title": "Show hello", "show": ["toolbar", "search"] }
  ]
}
```

`src/example/Hello.java`:

```java
package example;

import aivrelon.plugin.EditorState;
import aivrelon.plugin.Plugin;
import aivrelon.plugin.PluginContext;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

public class Hello implements Plugin {
    private final Label lines = new Label();
    private PluginContext context;

    @Override
    public void start(PluginContext context) {
        this.context = context;
        VBox box = new VBox(lines);
        box.getStyleClass().add("side-view");
        context.addPanel("hello", "Hello", box);
        context.onCommand("show", () -> context.showPanel("hello"));
        context.onEvent("opened", this::count);
        context.onEvent("changed", this::count);
        count(context.current());
    }

    // Counting happens on the plugin's thread; the label is changed on the window's.
    private void count(EditorState state) {
        String text = state.text().lines().count() + " lines";
        context.ui(() -> lines.setText(text));
    }
}
```

Install the folder: **Settings → Plugins → Install folder…**. You do not need to make `plugin.jar`: aivrelon builds it from the `src` folder. You do not need to install Java separately either.

A plugin in Scala or Kotlin you build yourself and put the ready jar into the folder. Building needs `aivrelon.jar` from the program: on a Mac it is in `aivrelon.app/Contents/app`, on Windows in the `app` folder beside `aivrelon.exe`.

## What `context` can do

| Method | What it does |
|---|---|
| `addPanel(id, title, node)` | A panel on the left with its own button |
| `showPanel(id)` | Opens a panel |
| `showInEditor(node)` | Covers the editor with your content |
| `addToolbarItem(node)`, `addStatusItem(node)` | An element at the top or in the status bar |
| `addMenuItem(item)` | An item of the editor menu |
| `addStyle(css)` | JavaFX CSS styles. Theme colours: `-forge-text`, `-forge-accent` and others |
| `addSyntax(extension, rules)` | Colouring of files with this extension. The key is a regular expression, the value `keyword`, `string`, `comment`, `number`, `type-name` or `call`. Files with a new extension appear in the list when the project is opened again |
| `onCommand(id, action)` | A command from `plugin.json` that has no `ask`, `insert` or `run` |
| `onEvent(name, action)` | The events `opened`, `changed`, `saved`, `selection` |
| `onStop(action)` | Run when the plugin is turned off |
| `current()` | The open file, its text, the selection and the project folder |
| `files()`, `read(file)`, `open(file, line)` | Project files |
| `replaceText(text)`, `replaceSelection(text)` | An edit of the open file, can be undone |
| `saveAll()` | Saves changed files after asking the person; `false` means they refused |
| `filesChanged()` | The plugin wrote files itself: open ones are read from disk again |
| `run(command)` | Run a program |
| `ask(text)` | Ask AI. The AI Access settings apply here too |
| `message(text)`, `log(text)` | A line at the bottom of the window and an entry in the Logs tab |
| `folder()` | The folder of the installed plugin. It is replaced on update |
| `stage()`, `root()`, `editor()` | The window itself, its content and the editor |
| `ui(work)` | Runs your own changes of the window on the window thread and waits for them (API 1.6) |

Methods that add something return a `Runnable`: call it to remove what was added earlier.

## What is important to know

- **Turning off.** Everything added through `context` aivrelon removes itself. What you changed directly through `root()`, `stage()` or `editor()`, restore in the `stop()` method.
- **The window does not wait.** With `"thread": "background"` in `plugin.json`, `start`, `stop`, events and buttons run on a thread of the plugin's own, one after another, so a slow plugin never holds the window. Every method of `context` does its work on the window thread by itself, and the answer of `ask` comes back to the plugin's thread. Change what you made yourself (a label in your panel, `root()`, `editor()`) inside `context.ui(() -> ...)`. Without the field the plugin runs on the window thread as before: there never wait or sleep, and change the window through `Platform.runLater` from threads of your own.
- **Errors.** A plugin that failed to start is turned off at once, others after the second error within 10 minutes. The reason is shown in **Settings → Plugins**.
- **If aivrelon did not start.** If the program closed within the first 10 seconds after plugins started, next time it opens without them and asks what to do with them.
- **Libraries.** Every plugin is loaded separately, so different versions of one library do not disturb each other. Other libraries have to be put inside the ready jar.
- **Names of window parts** (`.ai-panel`, `.bottom-tabs` and others) may change in new versions of aivrelon. Check that the part was found.

## Examples

- [markdown-view](../../examples/plugins/markdown-view/src/example/MarkdownView.java) — a panel that draws Markdown, and colouring of `.md` files.
- [focus-mode](../../examples/plugins/focus-mode/src/example/FocusMode.java) — hides everything but the code and brings it back.
