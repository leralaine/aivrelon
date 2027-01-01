# aivrelon-151: Diagnostics and code servers behind the language contract

R1, 2.3, third branch (after aivrelon-142 running and aivrelon-147 debugging and lexing).

Problem: how problems are found still names languages in the window and in shared code. `Analyzer.find` picks Java,
Kotlin, Python and scripts by hand; `CheckerState` knows that javac reads Java and that Java and Kotlin have a code help
to download; `Naming` has Java and Kotlin rules inline; `JvmHelp.installed/server` switch on the language; `Firewall`
and `ArchitectureChanges` test `.java`/`.kt`; the window chooses the code server (`IdeProjects.help.program`), the
linter, the merge of Python's problems, the notice above the code, Go to Definition for pages, the menus "Install Java
Code Help", "Install Python Checks" and "Check Scala Project", and the analyzer's language set is written out three
times (`IdeRunning`, `Cli`, `Workflow`). A new language means editing the window.

What changes:
- A new part of `LanguageSupport`: `Diagnostics` (default: brackets and quotes only). It says: whether brackets are
  looked at, the naming conventions, the `;` check, the parser of the compiler (javac), the analyzer reader that reads
  the project (languages that read each other share one), whether it reads the open file while it is written, the JVM
  dialect of the analyzer (lazy loading, javac's unused names, properties, constructor-only classes, `==` on strings),
  the code help to download, the code server of the open file (`CodeServer` stays the shared service; a language only
  says which program starts it, from a `HelpPlace` with the project's models), the notice before a server first runs,
  Go to Definition (server or page tag), the linter (`Linter.Ruff`, `Linter.Eslint`), how exact and lint problems merge,
  the project checks installed on request (Python) and the compiler check of the whole project (Scala), and the package
  syntax the architecture checks read (Java, Kotlin).
- `Analyzer.find` groups sources by their reader; `Analyzer.reads(language)` replaces the three written-out sets.
- `CheckerState`, `Naming`, `JvmHelp`, `Firewall`, `ArchitectureChanges`, `IdeCodeNavigation`, `IdeMenus` and the
  named parts of `IdeEditor`, `IdeProjects`, `IdeRunning`, `Cli` and `Workflow` ask the registry. Menu labels and
  texts stay the same.

How we check: `LanguageSupportTest` "the moved parts name no language" gets the new files and parts (and a check for
`.java`/`.kt` literals in them); a new test "diagnostics come from each language" pins which language has which
part. Existing suites keep their answers: `AnalyzerTest`, `CheckerStateTest`, `NamingTest`, `FirewallTest`,
`ArchitectureChangesTest`, `JvmHelpTest`, `SpringExampleSpec`, `KotlinLazySpec`, `PythonHelpTest`, window tests.
`scripts/check.sh --all` before the PR, `scripts/format.sh --test`.
