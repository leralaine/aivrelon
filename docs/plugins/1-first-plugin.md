# 1. Your first plugin in 5 minutes

We will make a button that asks AI to explain the selected code. No programming needed.

## Step 1. Copy the starter

Copy the `plugin-kit` folder to a convenient place and name it, for example, `my-plugin`. It already holds a working plugin.

## Step 2. Open it in aivrelon

Press ⌘O (Ctrl+O on Windows) and choose the folder. Open `plugin.json` on the left:

```json
{
  "$schema": "./plugin.schema.json",
  "id": "my-plugin",
  "name": "My plugin",
  "version": "1.0.0",
  "api": 1,
  "description": "Says what the selected code does.",
  "commands": [
    {
      "id": "explain",
      "title": "What does this do?",
      "show": ["editor-menu", "ai-panel", "search"],
      "ask": "Explain in two short sentences what this ${language} code does:\n${selection}"
    }
  ]
}
```

Change what is in quotes on the right:

- `name` — the name of the plugin;
- `title` — the label on the button;
- `ask` — what to ask the AI. The selected code takes the place of `${selection}`. `\n` is a new line.

You can write in your own language: the AI gets the text as you typed it.

Save the file: ⌘S (Ctrl+S).

## Step 3. Install

Open **Settings → Plugins**, press **Install folder…** and choose your folder. The program shows what the plugin will be able to do. Press **Install**.

If there is a mistake in the file, the program names the place and says how to fix it. Most often it is a forgotten quote or comma.

## Step 4. Try it

Open any file with code, select a few lines and right-click. Your command is at the bottom of the menu. It also appears above the input field in the AI panel.

To change something, edit the file and install the folder again.

## What else works without code

**Insert text.** Write `insert` instead of `ask`. The program can ask a question first:

```json
{ "id": "note", "title": "Add a note", "insert": "// TODO: ${input:What should be done?}\n" }
```

**Run a program.** Write `run` instead of `ask`: the program and each of its arguments separately.

```json
{ "id": "log", "title": "File history", "run": ["git", "log", "--oneline", "--", "${file}"] }
```

**Assign keys.** Add `"shortcut": "Shortcut+Shift+E"` to the command.

**Add a button at the top or the side.** Add `toolbar` or `sidebar` to `show`.

**Make a code template or a theme.** Look at the [everyday-kit](../../examples/plugins/everyday-kit/plugin.json) example.

All fields are described in the [reference](reference.md).
