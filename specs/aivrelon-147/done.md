# aivrelon-147: done

Stacked on aivrelon-142 (PR 15); its diff against `main` holds 142 too until that merges.

What changed:
- Contract (`src/forge/LanguageSupport.scala`):
  - `Debugging`: the engine (`DebugEngine.Jvm`, `Python`, `Node`), `conditionHint`, `places` (the files that tell the
    JVM debugger where a program stands) and `program` (how a JVM program is built). `debugger` is now
    `debugging.nonEmpty`.
  - `Lexing` (slash, nested and `#` comments, `'` strings, character quotes, triple quotes, verbatim, backtick and raw
    strings) in place of `slashComments` and `nestedComments`; `webKind`, `masker`, `colours`, `folding` and `outline`.
- Languages: Java and Kotlin debug through `JvmDebugging` (Gradle or Maven, else `javac` or `kotlinc`), Scala through
  `JavaProgram.ofScala` (sbt or Scala CLI). Java's outline is its compiler's parser. C# brings its own masker and
  colours. Python folds by indentation, plain text not at all.
- Readers of the contract, which now name no language: `JavaProgram` (split into `of`, `built`, `ofScala` and
  `javac`), `IdeDebugging.debugFile` and `debugJava`, the condition hint in `IdeEditor`, `Lexer`, `Folds`,
  `WebKind.of(language)`, `SyntaxHighlighter.compute`, `CodeText.mask`, `Outline`, `TextTools.commentMark`,
  `Replacement`, `Structural`, `CompletionEngine.inText` and the C# mask of `DiagnosticsEngine`.
- The message "Debugging works for …" is made from the registry. It reads the same as before.
- `docs/roadmap.md`, R1: debugging and lexing are marked done; diagnostics, completion, imports, formatting and
  refactoring are left.

Checks:
- `scripts/check.sh LanguageSupport Lexer Folds WebCode SpanChange Structural AppMenu Replacement JavaDebug ScalaDebug
  Completion Launch Reliability Report`: 12 suites green.
- `scripts/check.sh --all`, three times, while other sessions ran their suites on the same Mac (load about 8): each
  run had 1 to 3 failures, each time in other suites that share state or wait for a window: `TreeMenuTest`,
  `ReportTest`, `AiAccessTest`, `PluginTest`, `RunPanelTest`. Run apart, `Report`, `AiAccess`, `Plugin` and
  `RunPanel` passed at once; `TreeMenu` failed once more on a window that did not come in time under the same load,
  then passed (`scripts/check.sh TreeMenu Plugin RunPanel`, and three times alone). Two of the
  races are fixed here: `TreeMenuTest` now waits for the renamed class as well as its user, and `ReportTest` uses a
  preferences node of its own. All 146 suites need one more `--all` on a quiet Mac before merging.
- `scripts/format.sh --test`: clean.
- New tests in `LanguageSupportTest`: each language's engine, web kind, own reader, folding and lexing flags are what
  the old matches said; the moved files and parts name no `Language.X`, and each part the test names is there.

Small remarks (not fixed here):
- `PluginTest` removes every `aivrelon-plugin-test-*` preferences node after it ends, also those of a run in another
  worktree; `AiAccessTest` lost a decision once under load. Both are test isolation, not this change.

Not checked:
- Debugging in the window (no window was opened). `JavaDebugTest` and `ScalaDebugTest` build and debug real programs
  through `JavaProgram.of`.
