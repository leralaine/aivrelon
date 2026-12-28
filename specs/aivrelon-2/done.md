# aivrelon-2: what was done

## Menu in the macOS top bar — 25.12.2026

- Twelve menus: File, Edit, View, Navigate, Code, Refactor, Build, Run, Tools, Git, Window and Help. Every item works or explains at the bottom of the window what is missing.
- New actions: new file, save all, close tab, find and replace in a file, go to line, next tab and problem, commenting lines, renaming a word in a file, text size, list of keys, About.
- Recent projects and plugin commands get into the menu by themselves.
- One key press runs a command once, even if macOS passes it to both the window and the menu.
- Nothing changes on Windows, but menu keys are closed to plugins there too: a plugin must work the same.

**Where the code is:** `AppMenu.scala` — menu, keys and work with text; the items are in `ForgeIde.scala`, method `menus`.

**How it was checked**
- `AppMenuTest.scala`: 7 tests.
- Menu items were pressed in a hidden program window: rename, find, replace, comments, undo, files, tabs, windows.
- In the built program the real macOS menu was read and pressed by system means: all twelve are there.
- Real key presses on the keyboard were checked only by substituted events, not by hand.
