# aivrelon-2: menu in the macOS top bar

Status: done 25.12.2026
Branch: `aivrelon-2`

## Why

On a Mac people look for commands in the menu bar at the top of the screen. aivrelon had nothing there, and some features had to be found by icons and the right button.

## Requirements

- **MR-01.** On a Mac the menu bar at the top of the screen has File, Edit, View, Navigate, Code, Refactor, Build, Run, Tools, Git, Window and Help. There is no separate menu strip inside the window.
- **MR-02.** Every item does something. If it cannot right now, the bottom of the window says why.
- **MR-03.** Beside the items the keys usual on a Mac are visible: ⌘N, ⌘O, ⌘S, ⌘W, ⌘F, ⌘, and others. One press runs the command once.
- **MR-04.** Undo, Copy, Paste and the other Edit commands work where the cursor is: in the editor, in the request to AI, in search and in settings windows.
- **MR-05.** Recent projects and plugin commands appear in the menu by themselves.
- **MR-06.** Menu keys are occupied: a plugin cannot take them. The commands of the examples keep working.
- **MR-07.** While a question or another window is open, the menu does not change the project behind its back.
- **MR-08.** Nothing changes on Windows.

## New actions

They did not exist, and a menu cannot do without them: new file, save all, close tab, find and replace in a file, go to line, next tab and next problem, commenting lines, renaming a word in a file, text size from the keyboard, list of keys and the About window.

## What there will not be

- Renaming across the whole project at once: it needs reading the code, not searching for words.
- A menu inside the window on Windows.
