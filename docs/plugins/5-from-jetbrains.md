# 5. Porting a JetBrains plugin

Plugins for IntelliJ IDEA, PyCharm and other JetBrains IDEs do not run in aivrelon as they are. But much of them can be ported.

| What is in the plugin | How it is ported |
|---|---|
| Themes and code colours | By itself |
| Code templates (Live Templates) | By itself |
| External Tools | By itself |
| Commands that work with text | With the help of AI, source code needed |
| Simple panels and icons in the bottom bar | With the help of AI, source code needed |
| Code checks, quick fixes, refactoring, language support | Not ported: they need the internal code model of IntelliJ |

## Themes, templates and tools

1. Download the plugin file (`.zip` or `.jar`) from its page in JetBrains Marketplace.
2. In aivrelon open **Settings → Plugins → Install file…** and choose the file.
3. Look at the report: what is ported and what is not. Themes are shown with samples there.
4. Press **Install**.

Single files also work: `.icls`, `.theme.json`, `.xml` with templates. Your own templates and tools are in the IntelliJ IDEA settings folder: `templates` and `tools`.

## Commands and panels

The source code of the plugin is needed. Usually the plugin page has a **Source Code** link.

1. Download the source code and unpack it into a folder.
2. In **Plugin Studio** press **New plugin**, then on the **Port a JetBrains plugin** card — **Choose its source code…**.
3. Look at the report and the list of files the AI will get. Nothing is sent anywhere before you press the button.
4. If only part of the plugin is needed, write that in the field.
5. Press **Port with …**. A small plugin takes a few minutes.
6. Look at the answer and the files, press **Save and check**.
7. Try the plugin with **Try in aivrelon** on a file you do not need. The check finds errors but does not know whether the plugin worked this way in IntelliJ.

The **Without AI** button takes only what is ported by itself.

The AI names what it did not port. If nothing useful is left of the plugin, it says so honestly and Studio creates nothing.

## Whose rights these are

Porting a plugin for yourself and handing it to others are different things.

- Studio shows the licence of the plugin and reminds you of it before **Pack…**.
- If there is no licence, ask the author before sharing.
- Studio does not port the code of paid plugins.

## Without Plugin Studio

Copy the [plugin-kit](../../plugin-kit) folder, put the plugin's source code beside it and ask Claude Code, Codex or Kimi to port it. The porting rules are in `PORTING.md`.
