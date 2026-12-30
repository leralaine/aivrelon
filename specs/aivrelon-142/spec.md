# aivrelon-142: Finish the language contract (R1, 2.3)

Problem: `LanguageSupport` is a table of data (comments, imports, debugger, promises), while running, completion and
diagnostics still match on `Language.X` in about 260 places in 45 files. A new language, or a language pack of R2, means
editing most of them, the window traits included.

What changes (this branch: running; the contract and one implementation per language):
- `LanguageSupport` becomes a trait with one implementation per language in `src/forge/languages/`, and the registry
  `LanguageSupport.of(language)` keyed by `Language`. The data it held stays (`slashComments`, `nestedComments`,
  `imports`, `debugger`, `abilities`), so the lexer, imports, debugger and settings read it as before.
- New part of the contract, `Running`: whether a file has a `main`, the commands that run it alone, how it runs in its
  project (build files, `.venv`, Node.js packages, a .NET project), several files without a build tool, the JVM main
  class, the worksheet.
- `Launch.scala` (`EntryPoint`, `JvmMain`, `InPlace`), `FindMain.scala`, the run parts of `IdeRunning.scala` and the Run
  entry of the editor's menu ask the registry instead of naming languages. Their public calls stay, so the debugger,
  the run panel and the tests do not change.
- Left for the next branches of 2.3 (listed in the R1 section of `docs/roadmap.md`): debugging (`JavaProgram`,
  `IdeDebugging`), diagnostics and code servers (`Analyzer`, `CheckerState`, `JvmHelp`, `IdeEditor`, `IdeProjects`,
  `IdeRunning.analyze`, `checkScala`), completion (`EditorIntelligence`, `IdeCompletion`), lexing (`Lexer`, `Folds`,
  `WebCode`, `SyntaxHighlighter`), imports (`Imports`, `EditorImports`), formatting and refactoring.

How we check:
- `LanguageSupportTest`: a new test walks every `Language` through the registry: one implementation each, its
  `language` is its key, a language that does not run has no commands, every runnable sample has commands.
- The existing run tests stay unchanged and pass: `LaunchTest`, `FindMainTest`, `PresetsTest`, `ReviewFixesTest`,
  `DotnetTest`, `WebCodeTest`, `RunPanelTest`, `JavaDebugTest`, `ScalaDebugTest`.
- A test that `Launch.scala`, `FindMain.scala` and `IdeRunning.scala`'s run parts name no `Language.X`.
- `scripts/check.sh`, then `scripts/check.sh --all` before asking to merge.
