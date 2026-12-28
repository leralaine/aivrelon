# aivrelon-103: done

Branch `aivrelon-103`.

- `DiagnosticsEngine.blank` got a `comments` flag; `hasSlashComments(language)` says for which languages it is turned on. `ForgeIde` passes it when parsing a file.
- A test in `test/src/forge/EditingFixTest.scala`: quotes and brackets in comments give no errors, a real unclosed bracket after a comment is still marked.
- The full test set: `scala-cli test .` — 81 test classes, all pass.
- Not checked in the IDE window: highlighting and the problem list in a live editor.
