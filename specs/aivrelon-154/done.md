# aivrelon-154: done

What changed:
- Contract (`src/forge/LanguageSupport.scala`): a new part `Refactoring` (default `Refactoring.Never`):
  - `layout`: Reformat Code and the layout on save (`Reformat.layout` for Java, `Reformat.kotlin` for Kotlin).
  - `symbols`: a `SymbolReader` that reads the declarations of several files in one run (javac for Java); the symbol
    index asks each reader once for all of its files and falls back to the shared `Outline` for the others.
  - `deletes`: the method around a line for Safe Delete (Java).
  - `signatures`: `Signatures(find, change)` for Change Signature (Java). `JavaCode.change` now takes the Java files
    and the foreign ones apart; Java's entry splits them, so a Kotlin file that names the method still stops it.
  - `duplicates`: false for plain text, which Find Duplicates leaves out.
- Also in the contract: `Importing.removesUnused` (Java, Kotlin, Go: the languages offered for imports on save);
  `Running.tests` (`Testing.Build` for Java, Kotlin, Python; `Testing.Dotnet` for C#; `Testing.Node` otherwise) and
  `Running.traced` (Java, Kotlin, Scala, Python: a trace names the code by the path of the file);
  `LanguageSupport.openOrder(name)` (HTML, CSS, JSON 2, Text 3, C#'s `Program.cs` -1); helpers
  `LanguageSupport.named(path)`, `related(a, b)` (languages that see each other's classes, so a rename reaches them)
  and `titles(having)` (messages such as "Reformat Code works for Java and Kotlin" come from the registry);
  `SourceFile.none` for the editor with no file.
- Readers that no longer name a language: `Reformat`, `SymbolIndex`, `JavaCode`, `IdeRefactoring`, `IdeFiles`
  (Safe Delete, Change Signature, Find Duplicates), `IdeSettings` (on-save choices), `IdeProjects` (save, Run Tests,
  the first file of a project, no file), `IdeViews` (the backend map), the CLI's `symbols` (files of the JVM class
  space, as before: Java and Kotlin).
- `LanguageSupportTest`: "formatting and refactoring come from each language"; "the moved parts name no language"
  now checks `Reformat`, `SymbolIndex`, `JavaCode` whole, the CLI's `symbols`, and every `Ide*.scala` and
  `ForgeIde.scala` (a language is added without editing the window). `SignatureTest` goes through the contract and
  checks that a Kotlin file stops the change; `IgnoreTest` checks symbols of several languages at once.
- `docs/roadmap.md`: R1 2.3 is marked done.
- Small differences in behaviour, all deliberate: Run Tests treats a `.kts` file in front like a `.kt` one (the
  build's tests); the backend map also finds `.kts`, `.sc` and `.sbt` files whose path matches a trace (the language
  decides, not the last letters).

Checks:
- `scripts/check.sh` (59 related suites): exit 0. `scripts/check.sh AppEditing` (with the new window test
  "refactoring in a language without it says which languages have it"): exit 0.
- `scripts/check.sh --all`, twice, while another session ran its tests: 156 suites; every suite passed except window
  suites whose `beforeAll` timed out (`AppEditingTest` in the first run, `AppReviewFixesTest` in the second) and
  `PluginTest`. Alone, `AppEditingTest` and `AppReviewFixesTest` pass. `PluginTest` fails alone too, and fails the
  same way on `aivrelon-153` without this change (shared Java preferences; PR 23 has a fix for its race).
- `scripts/format.sh --test`: exit 0.

Not checked: the real window (rule: no real aivrelon window). Run Tests and the backend map are not driven in a test;
Safe Delete, Change Signature and Reformat Code are, through the menus of `AppEditingTest`.

## Map for the next branch (4: R1 2.1, components instead of mixins)

`docs/architecture-plan.md` 2.1: each part of the window becomes a class with its dependencies in the constructor,
leaves first (`IdeVoice` 225 lines, `IdeDownloads` 174, `IdeAppearance` 282, `IdeSettings` 401), then running and
debugging, the editor, `IdeProjects` last; window-independent state (`project`, open files, generation counters)
moves into a `Workbench` model without JavaFX; one `AppSuite` test per component before it moves. Several small PRs,
each on `main` once PRs 21, 24 and this one are merged (or stacked on this branch until then).
