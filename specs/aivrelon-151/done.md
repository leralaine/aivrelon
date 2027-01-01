# aivrelon-151: done

What changed:
- Contract (`src/forge/LanguageSupport.scala`): a new part `Diagnostics`, with `Diagnostics.Plain` (brackets and quotes
  only) as the default. Its answers: `brackets`, `naming` (`Naming.Style`: how methods are declared, the extension of a
  file that bears its public class's name), `semicolons`, `parser` (javac), `analyzer` (an `Analyzer.Reader`; Java and
  Kotlin share `Analyzer.Jvm`, Python has `Analyzer.Python`, JavaScript and TypeScript `Analyzer.Scripts`), `live`,
  `jvm` (`JvmAnalysis`: the lazy-loading parser, javac's unused names, properties, constructor-only classes, `==` on
  strings), `download` (`HelpDownload`: the code help of Java and Kotlin), `server` (the program that starts the shared
  `CodeServer` for the open file, from a `HelpPlace` with the root, the Node.js packages, the .NET projects, the trust,
  the computer's TypeScript and the C# server), `serverNotice`, `definition` (`Definition.Server` or `Tag(in)`),
  `linter` (`Linter.Ruff`, `Linter.Eslint`), `merged`, `projectChecks` (Python), `compilerCheck` (Scala) and `packages`
  (`PackageSyntax.Semicolons` for Java, `Lines` for Kotlin).
- Readers of the contract, which now name no language and no extension of one:
  - `Analyzer.find` sends each file to its language's reader; `Analyzer.reads(language)` replaces the set written out
    in `IdeRunning.analyze`, `Cli` (`problems`) and `Workflow` (the analyzer step: only that line).
  - `CheckerState` (who looked, the notice, the empty list), `Naming.hits` and `semicolons`, `JvmHelp`
    (`javaInstalled`, `kotlinInstalled`, `javaProgram`, `kotlinProgram` in place of the switches on the language),
    `Firewall` and `ArchitectureChanges` (`Firewall.syntax` and `Firewall.source`).
  - The window: `IdeProjects.help.program` is one call to the registry; `IdeEditor` (the code help check, the analyzer
    of the open file, the linter split into `ruff` and `eslint`, the merge, and Enter after `:` where blocks fold by
    indent); `IdeCodeNavigation` (`offerHelp`, `installHelp`, Go to Definition, the notice); `IdeMenus` builds "Check …
    Project", "Install … Checks" and "Install … Code Help…" from the languages (the labels are the same);
    `IdeRunning` (`checkProject(language)`, `offerProjectChecks`, `installChecks`, the project checks after Analyze
    Code one after another); `IdeBottomPanel`.
- `DiagnosticsEngine` already reads `Lexer` tokens since aivrelon-147; nothing left there for this branch.
- `docs/roadmap.md`, R1: diagnostics and code servers are marked done; completion with imports, then formatting and
  refactoring are left.

Checks:
- `scripts/check.sh` (the 37 suites related to the changed files): green.
- `scripts/check.sh LanguageSupport AppProblems AppMenu TreeMenu Naming CodeHelp`: green.
- New tests: `LanguageSupportTest` "diagnostics and code servers come from each language" (which language has which
  part; no server without what the project has; `Analyzer.reads`; `Firewall.source` and `syntax`), and "the moved
  parts name no language" covers the new files and parts, with a check for extension literals such as `".java"`;
  `AppProblemsTest` "the menus offer the checks and code helps that the languages have" on the window.
- `scripts/check.sh --all`: 156 suites green, 12 tests skipped by their own conditions, 251 s.
- `scripts/format.sh --test`: clean (exit 0).

Not checked: a real code server (the Java, Kotlin, Python, TypeScript or C# one) started through the new path in the
window; the tests of `CodeHelp` and the window's problems cover the choice without starting one.

Small remarks (not fixed here):
- `JvmHelp.sourceRoots` still looks for `.java` files: it is the Java server's own setup, as `JavaCode` is javac's.
- `Cli` `symbols` filters Java and Kotlin for `SymbolIndex`; it moves with `SymbolIndex` in the formatting and
  refactoring branch.
