# aivrelon-155: done

What changed:

- `EditorImport` finds VS Code, VS Code Insiders, VSCodium, Cursor and the JetBrains IDEs (the newest version of each
  product, Android Studio included) on macOS, Windows and Linux. From each it reads:
  - the keys: the nearest set, plus one's own keys for aivrelon's commands (`keybindings.json`, a custom JetBrains
    keymap; a chord of two presses is left out);
  - the theme: the colours of a VS Code theme from the extensions, with `include` and the words of
    `package.nls.json`, or of one's own `.icls` scheme; the result passes `ThemeContract`, and a built-in theme becomes
    aivrelon's nearest;
  - the text size, completion while typing, and imports on the fly;
  - recent projects that still exist.
- `SqliteRead`: a small read-only reader of SQLite files for VS Code's `state.vscdb`. It handles interior and leaf
  pages, overflow chains and every kind of value, and stops at 64 MB.
- Keys of one's own: the setting `keys.own`, laid over the set by `Keymap.withOwn` in `IdeMenus.menus`. Choosing a set
  in Settings drops them.
- `ImportPanel` in the window of packs: "Bring from another editor" shows only when an editor is found, with a
  checkbox per part and "Bring these". `IdeSetup.bringFrom` applies the parts and saves them.
- `docs/roadmap.md`: R2 and R8 are marked done. `docs/guide.md` describes the import.

Checks:

- `scripts/check.sh --all`: 163 suites, 12 skipped, 331 s.
  - Four window suites (AppWordsTest, AppTabsTest, ProposalPassportWindowTest, NewWindowTest) failed while another
    window check ran at the same time.
  - Rerun alone, `scripts/check.sh AppWordsTest AppTabsTest ProposalPassportWindowTest NewWindowTest`: exit 0.
  - An earlier `--all` showed PluginTest failing the same way; `scripts/check.sh PluginTest` alone: exit 0 twice.
- After the rebase on the reviewed aivrelon-152, `scripts/check.sh EditorImportTest AppPackWindowTest ContentPacksTest`:
  exit 0.
- `scripts/format.sh --test`: exit 0.

Not checked:

- The import from real editors on this Mac: tests use homes that they write themselves, and the fixture
  `test/data/vscode-state.vscdb` was made with sqlite3.
- Windows and Linux paths are covered only by the places in tests.
- The window itself was not opened (the owner uses the screen). `AppPackWindowTest` drives it invisibly.

## Review (Codex, P2, both fixed)

- Keys of one's own cleared only a conflicting command whose keys were written the same way. Outside a Mac,
  `Shortcut+G` and `Ctrl+G` are the same keys, and Go to Line kept them. `Keymap.withOwn` now compares the keys each
  combination means on the system (`Keymap.pressed`). Covered by `EditorImportTest`.
- A read of another editor's settings that ended after the choice had changed still filled the panel, even with
  Nothing chosen. `ImportPanel` counts the choices and drops an old read. Covered by `AppPackWindowTest`, which uses a
  read held back by the test.

## After merging main (R1 2.3 and R6)

- Kotlin's lazy loading in the new language contract (`JvmLanguages`) goes through `PackLoader.kotlin`.
- `JvmHelp.installed` is now `javaInstalled` / `kotlinInstalled`.
- The `PluginTest` race that failed on Linux is fixed by R6.
