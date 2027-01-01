# aivrelon-154: Formatting and refactoring behind the language contract

Problem: the last places of R1 2.3 still name languages: Reformat Code and the layout on save (Java, Kotlin), the
on-save choices in the settings, the declarations for the rename question and the symbol index (javac for Java),
Safe Delete and Change Signature (Java), the files a rename reaches (Java and Kotlin), Find Duplicates (not Text),
the CLI's `symbols`, and in the window Run Tests (`.java/.kt/.py`, `.cs`), the backend map's class-to-file rule and
the order of the first file of a project.

What changes: a contract part `Refactoring` (layout, symbols, deletes, signatures, duplicates) with Java and Kotlin
filling it; `Importing.removesUnused`; `Running.tests` (`Testing.Build/Dotnet/Node`) and `Running.traced`;
`LanguageSupport.openOrder`, `named`, `related`, `titles`; `SourceFile.none`. `JavaCode.change` takes the Java files
and the foreign ones apart. Mark 2.3 done in `docs/roadmap.md`.

How we check: `LanguageSupportTest` ("formatting and refactoring come from each language"; "the moved parts name no
language" now covers `Reformat`, `SymbolIndex`, `JavaCode`, the CLI's `symbols` and every `Ide*.scala`),
`SignatureTest` (through the contract, Kotlin stops the change), `IgnoreTest` (symbols of several languages),
`ReformatTest`, `scripts/check.sh`, `scripts/check.sh --all`, `scripts/format.sh --test`.
