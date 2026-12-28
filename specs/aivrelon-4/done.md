# aivrelon-4: what was done

## Steps 1–3: report, themes, templates (25.12.2026)

**Installation.** On the Plugins page you can choose or drop a JetBrains plugin file (`.zip`, `.jar`), a colour scheme (`.icls`, `.xml`), a theme (`.theme.json`), templates, External Tools or a folder with sources. The program understands by itself that it is not its plugin and makes an ordinary one of it.

**Report.** Before installation you see what is ported by itself, what can be rewritten with AI and what cannot be ported and why. The licence and a warning about a paid plugin are there too. If nothing is ported by itself, the program says so and installs nothing.

**Themes.** Window and code colours are ported. A theme finds its scheme by path or name, and what is not in the scheme is taken from the parent, as in IntelliJ. Unreadable text is changed slightly, and the report says so. Samples are visible before installation.

**Templates.** Live Templates became snippets with places for input. Tab goes to the next place, Shift+Tab back, Esc finishes. Equal names are filled together.

**External Tools** become commands. A tool with an unknown placeholder is not ported.

**Plugin format.** A snippet got `fields` and `description`, a theme seven code colours. Old plugins work as before.

**Safety.** The code of a JetBrains plugin is not run. XML is read without external references, the size and number of files are limited.

## Step 4: porting code with AI in Plugin Studio (25.12.2026)

**How to start.** On the first page of Studio there is the card **Port a JetBrains plugin**. A person chooses a folder with the source code, sees the report, the licence and the list of files for the AI. The code leaves only after the **Port with …** button.

**What the AI receives.** The plugin description, the Java and Kotlin code, the English texts. Tests, translations, build files and hidden files are not sent. If the plugin is too large, commands, panels and what they use go first. The rest is named in the report.

**What comes out.** To the AI's answer Studio adds the themes and templates that were ported by themselves, and gives the plugin the name and version of the original. Then as usual: review, Check, Try.

**Rights.** The code of paid plugins is not ported. Studio remembers which plugin a port was made from and reminds about the licence before Pack.

**Fixed on the way: Kimi.** The Kimi 2.11 program no longer accepts the former flags and refused to answer both in aivrelon and in Studio. Now it is started without any tools, and its answer comes with exact indents. Text is passed to all three AIs through standard input, so the length limit on Windows is gone.

## Step 5: instructions and rules for AI (25.12.2026)

- [Chapter 5](../../docs/plugins/5-from-jetbrains.md) for people.
- `plugin-kit/PORTING.md` for AI: what turns into what and what must not be ported.

## How it was checked

- Own samples in the `JetBrainsImportTest` tests; there are no JetBrains files in the repository.
- Plugins from the installed IntelliJ IDEA: Java (42 templates), Kotlin (26), Shell Script (55), JavaScript (32), Maven (3) and 8 built-in themes. All resulting plugins pass the format check.
- A walk in the window: installation, theme samples, `fori` with Tab, undo, three ported themes, a plugin from code only.

- Porting with real Kimi: two own samples, commands in Kotlin and a panel in Java. Both passed Check, together they took seven minutes. Kimi did not fake the code check of the second sample and said so.
- A walk in the Studio window with a stand-in AI: report, refusal, port, "Without AI", the reminder before Pack. The AI is not started before consent.
- The same with real ChatGPT: both samples passed Check in a minute. At first it asked for full access to sort lines, so the rule in `PORTING.md` was made more precise; after that it managed with a script.
- Windows: build, tests and installation of aivrelon and Plugin Studio passed on GitHub. The windows were not checked by hand there.
- Claude was not checked with porting: its sign-in on this Mac had expired.

## Known limitations

- Fields that IntelliJ fills by itself (for example with the class name) have to be typed here.
- Templates that surround selected code are inserted around an empty place.
- Plugins from JetBrains Marketplace were not downloaded and not checked.
- Of plugins made of several parts Studio ports one at a time: its folder has to be chosen.

## Left

- Port two real open plugins. So far own samples written like IntelliJ plugins were used (`PortingTest` in Plugin Studio).
