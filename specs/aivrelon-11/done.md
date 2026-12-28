# aivrelon-11: what was done

- The tree without a filter reads a folder from disk, one folder at a time when opened, so a large `node_modules` does not slow down opening a project.
- Any text file opens by a click; a binary one does not, the status bar says why. Links are not opened.
- Search of files by name finds hidden files and settings too (except `.git` and build folders).
- Icons (`FileIcons.scala`): a coloured tile with letters or a picture; for an unknown extension its own colour and first letters.
- Opened folders stay open, the tree refreshes on return to the window.
- The "hidden files" button is removed.

Checked by the `FileTreeTest` test and a window snapshot on a Mac. On Windows and Linux the icons were not checked by eye.
