# aivrelon-47: what was done

The commands of features 34–46 were pressed in the window on trial copies of projects. What was found is fixed:

- Cmd+\ (two editors side by side) and the old Cmd+0 – Cmd+4 did not work: the menu had wrong key names. The menu test now catches this.
- The Find in Files window did not close on Escape.
- The Recent Files and Bookmarks lists did not get the keyboard and showed an unrelated hint ⌥⏎.
- The bottom always said "Spaces 4 · LF"; now the indent and line endings are taken from `.editorconfig` and the file.
- After a Java file, the "import …" button remained in a short file.

Checked in the window: several cursors, two editors, search in files, recent files, bookmarks, local history and restoring,
line authors, Git conflicts, the Java debugger (stop, steps, values), an HTTP request, the pytest test tree, Spring suggestions,
indent from `.editorconfig`, Push of own branch.

Not checked in the window: the Kotlin debugger, Java and Kotlin test trees, replace in Find in Files, Alt+click and cursors above/below.
Not compared with IntelliJ IDEA.
