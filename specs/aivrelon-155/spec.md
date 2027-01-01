# aivrelon-155: Import from IntelliJ and VS Code at the first start (R8)

Third branch of R2/R8, on top of aivrelon-152.

Problem: a person who comes from VS Code or a JetBrains IDE starts aivrelon with other keys, another theme, another
text size and no recent projects, and has to set everything again by hand.

What changes:

- `EditorImport` finds the editors on this computer:
  - VS Code, VS Code Insiders, VSCodium and Cursor, by the `User` folder of their settings on each system;
  - the JetBrains IDEs, by `JetBrains/<Product><version>` (and Google's Android Studio), the newest version of each.
- From each it reads, without writing anything:
  - the keys: the nearest set (`Keymap`), plus one's own keys (`keybindings.json`, a custom JetBrains keymap) for the
    commands aivrelon has;
  - the theme: the colours of the VS Code theme from the extensions (with `include` and the words of
    `package.nls.json`), or of one's own `.icls` scheme through `JetBrainsThemes`; a built-in one becomes aivrelon's
    nearest theme;
  - the text size, completion while typing, and (JetBrains) imports on the fly;
  - the recent projects: VS Code's `state.vscdb` through a small read-only SQLite reader (`SqliteRead`) or the older
    `storage.json`; JetBrains `recentProjects.xml`.
- Keys of one's own are a new setting `keys.own`, laid over the chosen set (`Keymap.withOwn`). Choosing a set in
  Settings drops them.
- The window of packs gets a part "Bring from another editor" (`ImportPanel`). It shows only when an editor is found,
  with a checkbox per part and "Bring these".
- `docs/roadmap.md`: R2 and R8 are marked done.

How we check:

- `EditorImportTest`:
  - the SQLite reader on a file made by sqlite3, with overflow and interior pages and every kind of value;
  - VS Code and JetBrains homes written by the test: theme, keys, own keys, text size, habits, recent projects;
  - built-in themes, broken files, key names.
- `AppPackWindowTest`:
  - every command the import knows is a menu command;
  - the window brings the ticked parts of a fake VS Code: the keys with an own key in the menu, the text size, a
    recent project, and the theme left out.
- `scripts/check.sh --all`.
