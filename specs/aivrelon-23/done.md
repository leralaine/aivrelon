# aivrelon-23: what was done

Everything from spec.md, plus "Reveal in Finder / Explorer", "Open in Terminal" and "Reload from Disk".

- File operations: `src/forge/TreeFiles.scala`, menu and keys: `src/forge/TreeMenu.scala`.
- Updating code on rename compares words and does not parse the program: the same words in comments and strings change too. So the list of files is shown first.

Checked: `TreeFilesTest` tests; on Linux with a virtual screen the menu, creating a class in the demo project, rename, copy and paste, delete. Not checked by hand on Mac and Windows.
