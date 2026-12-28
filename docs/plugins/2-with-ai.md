# 2. A plugin with the help of AI

The easiest way is the **Plugin Studio** program: describe the idea, look at what the AI wrote and press **Try in aivrelon**. It lives in a separate repository, `aivrelon-plugin-studio`.

It also works without it. The starter holds rules for AI. Claude Code, Codex and Kimi find them themselves, so you do not need to explain how plugins work.

1. Copy the `plugin-kit` folder and give it your own name.
2. Open this folder in Claude Code, Codex or Kimi.
3. Describe the idea in ordinary words. For example:

   > Make a plugin with a panel that shows how many words and lines are in the file and updates while I type.

4. The AI writes the plugin, checks it and says what it can do and which permissions it asks for.
5. Install the folder: **Settings → Plugins → Install folder…**.

If something does not work, open **Settings → Plugins**, copy the error text to the AI and ask it to fix it.

**Check what the plugin asks for.** Before installing, the program shows its permissions. If a word-counting plugin suddenly needs to run programs, ask the AI why.

What is in the starter:

- `AGENTS.md` — rules for AI;
- `CLAUDE.md` — a link to the same rules for Claude;
- `PORTING.md` — rules for [porting JetBrains plugins](5-from-jetbrains.md);
- `plugin.schema.json` — the exact format, from which editors suggest fields;
- `plugin.json` — a working plugin to start from.
