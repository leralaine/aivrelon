# aivrelon-153: done

What changed:
- Contract (`src/forge/LanguageSupport.scala`): two new parts.
  - `Completing` (default `Completing.Plain`): `words`, `templates` (the short names; a word of the same name gives way
    to them), `common` (whether the shared `if`/`for`/`println` and the shared guesses fit; false for C#, JavaScript,
    TypeScript, HTML, CSS and JSON, the old `own` set), `predict` (JavaScript and TypeScript: `if (…)` gets its
    block), `whileTyping` (false for JSON and Text), `libraries` (the Node.js library pieces, JavaScript and
    TypeScript).
  - `Importing` (default `Importing.Lines`; `Importing.Never` for HTML, CSS, JSON and Text): `written`, `brackets`
    (false for C++), `ending` (`ImportEnd.Backslash` for Python, `Semicolon` for Rust), `lists` (Go), `stays` (Python's
    `__future__`, web imports without a name), `order` (C#), `commentsAbove` (Python), `classImports` and `semicolon`
    (Java, Kotlin; `class ClassImporting` in `languages/JvmLanguages.scala`), `classes` (`ClassSpace.Jvm` for Java and
    Kotlin, `ClassSpace.Dotnet` for C#; `ClassSpace.libraries` says whether the build's libraries count), `standard`,
    `builtIn` (Kotlin), `scan`, `everywhere` (C#'s implicit usings from `.csproj`/`.props`), `missing`, `put`,
    `removeUnused`.
- The tables moved into the language objects: every word list and short name of `CompletionEngine`, Kotlin's built-in
  names and library classes (`KotlinClasses`), .NET's standard index (`CSharpNames.standard`). `Completion.snippet` is
  the shared helper.
- Readers that now name no language and no extension of one: `EditorIntelligence` (whole file; the shared guesses are
  `CompletionEngine.usual`; `DiagnosticsEngine.analyze(code)` with Scala as the default is gone, the tests pass the
  language), `IdeCompletion`, `WebSnippets` (React pieces by `WebKind`), `Imports` (whole file: `ImportTables` is
  split into `packages`, `modules`, `headers`, `addPackage`; `Imports.missingClasses`, `removeUnusedClasses`,
  `removeUnusedPackages`, `ClassIndex.scanClasses`), `EditorImports` (the class index is grouped by `ClassSpace`, not
  by `.cs`; the libraries and what every file sees are keyed `/libraries/<space>` and `/<language>`).
- Small differences in behaviour, all deliberate: React pieces treat `.mjs`/`.cjs` as JavaScript and `.mts`/`.cts` as
  typed (before only the last letters counted); in Complete Code, the project's own classes rank first only when they
  are of the same family (C# classes no longer rank first in a Java file); `Imports.block` answers None for a language
  without imports before masking the text (it answered None already).
- `docs/roadmap.md`, R1: completion and imports are marked done; formatting and refactoring are left.

Checks:
- `scripts/check.sh` (47 related suites): exit 0.
- `scripts/check.sh --all`: exit 0, 156 suites (12 skipped). After it, C#'s `everywhere` was changed to leave out a
  build file that cannot be read (as before); `scripts/check.sh` (47 suites) ran again: exit 0.
- `scripts/format.sh --test`: exit 0.
- Every string of the moved completion tables is found again in the language files (a script compared the literals).

Not checked: the real window (rule: no real aivrelon window); `AppEditingTest` covers the editor on `AppSuite`.

## Map for the next branch (3: formatting and refactoring), checked 01.01.2027 on this branch

- `Reformat`:21/24/50 (Java|Kotlin only, Kotlin's own `kotlin(code)` vs `layout`), `IdeProjects.actOnSave`:29 (same
  choice), `IdeSettings`:49/54 (on-save choices: format for Java, Kotlin; imports for Java, Kotlin, Go; the imports
  one could ask `importing.removeUnused` is not identity, but a flag is clearer).
- `IdeRefactoring`:59 (declarations read by javac for Java), :129 (files of Java and Kotlin for rename).
- `IdeFiles`:166 (Safe Delete for Java methods), :221 (signature change for Java), :233 (Java and Kotlin callers),
  :271 (Text is left out of the search).
- `JavaCode.change`:231/280 (Java files, Kotlin callers), `SymbolIndex`:79/87 (javac symbols for Java, the shared reader
  for others), `Cli`:170 (`symbols` takes Java and Kotlin files).
- Also in `IdeProjects`: 648/662 (extension literals for the code help choice and C#), 752 (`Language.Text` for "No
  file", may stay), 774–775 (size limits by language): decide whether they belong to this branch.
- Idea: a part `Refactoring` (formatter: `Option[String => String]`, `renames: Option[RenameReader]`, `safeDelete`,
  `signature`, `symbols` from the parser) with Java and Kotlin sharing the JVM reader.
