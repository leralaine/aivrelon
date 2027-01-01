# aivrelon-153: Completion and imports behind the language contract

Problem: completion (`EditorIntelligence` tables of words and short names per language, the `own` set, the guesses,
`IdeCompletion`, `WebSnippets`) and imports (`Imports`, `ImportTables`, `ClassIndex`, `EditorImports`) switch on
`Language.X` in some forty places, so a new language has to be taught in each of them (roadmap R1, 2.3, branch 2).

What changes: two contract parts in `LanguageSupport`, `Completing` and `Importing`, with defaults for a language that
has neither; every language object answers them and holds its own tables; the readers ask the registry and name no
language and no extension of one. Behaviour stays the same.

How we check: `LanguageSupportTest` ("the moved parts name no language": the five files whole, with extension
literals; "completion and imports come from each language"), the existing `CompletionTest`, `ImportsTest`,
`DotnetTest`, `ServicesTest`, `AdvancedServicesTest`, `EditingFixTest`, `LexerTest`, `AppEditingTest`;
`scripts/check.sh --all`; `scripts/format.sh --test`.
