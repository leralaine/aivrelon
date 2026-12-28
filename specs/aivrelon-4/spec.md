# aivrelon-4: JetBrains plugins in aivrelon

Status: approved 25.12.2026
Branch: `aivrelon-4`

## 1. Why

There are thousands of plugins for IntelliJ IDEA and other JetBrains IDEs. Some of them can be ported to aivrelon automatically, some with the help of AI. A person chooses a plugin and sees at once what will be ported and what will not.

## 2. What can be ported

A JetBrains plugin is a zip or jar with a `plugin.xml` description. What is inside varies, and everything depends on it.

| What is inside | How we port it | What it turns into |
|---|---|---|
| Window theme (`.theme.json`) | By itself | Theme |
| Code colours (`.icls`, `.xml`) | By itself | Code colours of a theme |
| Code templates (live templates) | By itself | `snippets` templates |
| External Tools | By itself | `run` commands |
| Commands that change text | With AI, source code needed | A script or a full-access plugin |
| Simple panels (tool windows) | With AI, source code needed | A plugin panel |
| Language support through LSP | Not yet, see section 8 | — |
| Inspections, refactoring and language support on PSI | No | — |

**Why the last row is impossible.** Such plugins rest on the internal code model of IntelliJ. IntelliJ IDEA on this Mac alone registers more than 1800 code inspections and 439 quick actions, almost all on PSI. Repeating it means writing IntelliJ anew.

## 3. Scenarios

- **JS-01. A theme or templates.** Settings → Plugins → Install file… → choose a JetBrains plugin file. The program shows a report and a preview and installs the plugin.
- **JS-02. A plugin with code.** In Plugin Studio there is a new way to start: **Port a JetBrains plugin**. We choose the folder with the source code. Studio shows a report, AI writes the port, then everything as usual: review, Check, Try.
- **JS-03. It will not work.** The report names the parts that cannot be ported, and why. An empty or half-working plugin is not installed silently.

## 4. Requirements

- **JR-01. Reading.** `.zip` and `.jar` files, a folder with source code. Plugin code is not run while reading. The same limits and protection against dangerous archives apply as for `.aivplugin`.
- **JR-02. Report.** Commands, themes, templates, panels, inspections and dependencies are counted from `plugin.xml`. Each part is marked: ported by itself, with AI, or not ported.
- **JR-03. Themes.** The parent theme, named colours and transparency are taken into account. Contrast is checked; if it is lacking the colour is adjusted, and the report says so.
- **JR-04. Code colours.** Our theme format gets optional colours: keywords, strings, numbers, comments, types, calls, cursor, selection.
- **JR-05. Templates.** `$NAME$` and `$END$` are ported as places for input: Tab goes to the next. For this our `snippets` get such places.
- **JR-06. Porting with AI.** The AI receives the plugin's source code, our rules and a table of correspondences: `AnAction` → command, `Document` and `SelectionModel` → text edit, `ToolWindowFactory` → panel, `Notification` → message. It chooses the simplest level.
- **JR-07. Rights.** The report shows the plugin's licence. If there is none, Studio warns. The code of paid plugins is not ported: they are marked in `plugin.xml`.
- **JR-08. Privacy.** Code goes only to the chosen AI and only after a button press.
- **JR-09. The format stays.** New fields are optional, old plugins work without changes.

## 5. Order of work

1. Reading a plugin and the report.
2. Themes and code colours.
3. Templates with places for input and external tools.
4. Porting code with AI in Plugin Studio.
5. Instructions and rules for AI.

After every step the program starts and the tests pass.

## 6. How we will know it is done

1. Three open JetBrains themes look recognizable in aivrelon, the text is readable.
2. A set of templates is ported whole, Tab walks through the places for input.
3. Two small open plugins with commands are ported by AI and pass Check.
4. A plugin with code inspections gets an honest "cannot be ported" report.
5. A dangerous or damaged archive is rejected.

For checking we take only plugins with an open licence, and check it before starting.

## 7. Risks

- **The quality of porting with AI** depends on the plugin. The report promises only what is checked.
- **Other people's rights.** Porting a plugin for yourself and handing it to others are different things. Studio reminds of this before Pack.
- **The JetBrains format changes.** Unknown parts get into the report and do not break the port.

## 8. What there will not be

- Running JetBrains plugins as they are, without porting. It would require repeating a large part of IntelliJ.
- Downloading from JetBrains Marketplace: a person downloads the file.
- LSP support. It is a common way of connecting languages and would give more than porting language plugins one by one. I propose making it a separate feature.

## 9. Decisions

1. **Porting with AI is in Plugin Studio.** Studio already has review of changes, checking and packing.
2. **We start with themes and templates.** They give a visible result at once and almost without risk.

Sources: [theme structure](https://plugins.jetbrains.com/docs/intellij/theme-structure.html), [editor colours](https://plugins.jetbrains.com/docs/intellij/themes-extras.html), [theme customization](https://plugins.jetbrains.com/docs/intellij/themes-customize.html), [plugin licences](https://plugins.jetbrains.com/docs/marketplace/eula.html).
