# aivrelon-139: done

- `CodeServer`: `perform(fix, file)` remembers the file a command may change. A `workspace/applyEdit` is answered
  `applied: true` only when edits of exactly that one file arrive while the command waits (`CodeServer.applied`), and
  the waiting command is cleared by the first such request and when the command ends. Before, every request got
  `applied: true` after the first command, edits of other files included.
- `JavaDebug`: when the debugger cannot attach and the program is still alive after 5 s, it is ended with
  `Processes.end`.
- `Launch`: the output gate keeps the end of the last piece of a line (`OutputGate`), so `ready` that comes as `rea` +
  `dy` is found; nothing is joined across line ends.
- `KotlinHome`: every `Files.list` goes through `Using.resource`.
- `ArchitectureChanges`: inline tables of `libs.versions.toml` are read by key, in any order, with their braces
  counted, so a table inside (`version = { ref = "v" }`) before `group` and `name` does not hide them (Codex review
  of PR #12). Braces in strings are text.
- `Lexer` / `DiagnosticsEngine`: a lexeme knows its closing text and whether it spans lines. The fix of an unclosed
  raw string of Rust adds `"#` (C++ `)x"`) at the end of the text instead of `"` at the end of its first line. C#
  verbatim strings are now treated as many-line strings too.

Checked: `scripts/check.sh CodeServer Launch ArchitectureChanges Lexer EditingFix` (5 suites, no failure, new cases
ran); `scripts/check.sh --all` on a Mac: 146 suites, exit 0; `scripts/format.sh --test` clean.

Not checked: the `JavaDebug` change has no test (it needs a JVM that stays alive without attaching); the applyEdit
answer is tested through `CodeServer.applied`, not with a running language program. A command whose edits the editor
drops because the text changed meanwhile is still told `applied: true`: the answer has to go out before the editor
decides, or the command never ends.
