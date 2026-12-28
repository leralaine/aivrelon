# aivrelon-49: what was done

The **Terminal** tab is a real terminal (item 7 of the [list of differences](../../docs/intellij-comparison.md)).

## What there is

- The person's ordinary shell (`$SHELL`, as a login shell) in the project folder, on a real pseudo-terminal: `git status`,
  `vim`, `less`, Tab completion, history, Ctrl+C and Ctrl+R work. Colours, Russian and wide letters.
- Scrollback (5000 lines), mouse selection, ⌘C and ⌘V, ⌘K clears.
- No new libraries: the pseudo-terminal is held by our own small program `native/pty.c` (compiled at build), the screen is parsed and
  drawn by aivrelon.
- The former field with build messages and `help` commands moved to the **Output** tab.
- AI access to the terminal, if on, now gives the text of the real terminal too.

## What is missing

- Only one terminal tab. When another project is opened the shell restarts in its folder.
- Programs in the terminal do not get the mouse, links do not open on click, lines do not reflow when the width changes.
- **Windows:** there is no real terminal, the tab says so. Separate work is needed (ConPTY).
- **Linux:** code and build are prepared, but were not built or run on Linux.

## How it was checked

- Tests of screen parsing and a test where `/bin/sh` answers through the small program (size, Ctrl+C, Russian letters, exit code).
- In the window on a Mac: `git status`, `ls` with colours, `vim`, Tab, arrow up, Ctrl+C, Ctrl+R, copy and paste, scrolling;
  after closing the program no shell remains.
- Not compared with the IntelliJ IDEA terminal.
