# aivrelon-147: Debugging and lexing behind the language contract (R1, 2.3)

Stacked on aivrelon-142 (PR 15), which made `LanguageSupport` a trait with one implementation per language and moved
running there.

Problem: the debugger, the lexer and its neighbours still name languages: `JavaProgram` builds Scala and Kotlin its own
way, `IdeDebugging` picks the debugger by `Language.Python` and a set of JVM languages, `Lexer` knows Python's `#`,
Rust's and C++'s raw strings, C#'s `@"…"` and Go's backticks, and `Folds`, `WebKind`, `SyntaxHighlighter`, `CodeText`,
`Outline`, `TextTools.commentMark`, `Replacement`, `Structural` and `CompletionEngine.inText` each match on a language.

What changes:
- `Debugging` part of the contract: the engine (`Jvm`, `Python`, `Node`), the example of a breakpoint condition, which
  files tell the JVM debugger where a program stands, and how a JVM program is built (`JavaProgram.built` with the
  language's compiler, `JavaProgram.ofScala`). `debugger` is now "has `debugging`". The message about which languages
  can be debugged is made from the registry.
- `Lexing` data of the contract (slash, nested and `#` comments, `'` strings, character quotes, triple quotes,
  verbatim, backtick and raw strings) replaces `slashComments` and `nestedComments`; plus `webKind`, `masker` and
  `colours` (C#'s own reader), `folding` (`Brackets`, `Indent`, `Never`) and `outline` (Java's compiler parser).
- The files above read the contract and name no `Language.X`.

How we check:
- `LanguageSupportTest`: every language's engine, web kind, own reader, folding and lexing flags are what the matches
  said before; the moved files and parts name no `Language.X`.
- Unchanged suites: `LexerTest`, `FoldsTest`, `WebCodeTest`, `SpanChangeTest`, `StructuralTest`, `AppMenuTest`,
  `ReplacementTest`, `JavaDebugTest`, `ScalaDebugTest`, `CompletionTest`, `ReliabilityTest`, `ReportTest`.
- `scripts/check.sh --all` before asking to merge.
