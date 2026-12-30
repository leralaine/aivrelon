# aivrelon-139: Fix six bugs found in the code review

Problem: a review of `main` (ebc84ec), checked line by line, confirmed six bugs:

1. `CodeServer` answers every `workspace/applyEdit` with `applied: true` while a command waits, even for edits the
   editor then drops (another file, several files), and `applying` is never cleared, so later requests are also told
   "applied".
2. `JavaDebug` leaves the program running when the debugger cannot attach to it.
3. `Launch` with the output gate misses the ready text when a line reaches it in two pieces.
4. `KotlinHome` does not close the streams of `Files.list`.
5. `ArchitectureChanges` reads `libs.versions.toml` only when `group` stands right before `name`.
6. The fix of an unclosed raw string (Rust `r#"`, C++ `R"x(`) adds `"` at the end of the first line instead of the
   real end (`"#`, `)x"`) at the end of the text.

What changes: `perform` gets the file the editor will change and answers `applied` only for edits of that one file,
once; the debugged program is ended when attaching fails; the output gate keeps the tail of the line; `Files.list`
goes through `Using`; inline tables of TOML are read by key; a lexeme knows its closing text and whether it spans lines.

How we check: new cases in `CodeServerTest`, `LaunchTest`, `ArchitectureChangesTest`, `LexerTest`,
`DiagnosticsEngineTest`; `scripts/check.sh CodeServer Launch ArchitectureChanges Lexer Diagnostics`, then
`scripts/check.sh --all`.
