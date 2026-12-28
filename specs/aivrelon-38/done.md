# aivrelon-38: what was done

- `.editorconfig` files are read (patterns, nested folders, `root = true`).
- **Tab / Shift+Tab** indent as the project does, including several selected lines.
- On saving: line endings, the final empty line, spaces at line ends. Without `.editorconfig` all as before.
- All tests passed. Keys were not pressed in the window itself. **Reformat Code** so far puts its own 4 spaces and does not read these settings;
  `charset` is not read.
