# aivrelon-142: done

What changed:
- `LanguageSupport` is now a trait, the contract of one language, with one implementation per language in
  `src/forge/languages/` (`JvmLanguages`, `NativeLanguages`, `ScriptLanguages`, `PlainLanguages`) and the registry
  `LanguageSupport.of(language)`. The data it held (comments, imports, debugger, promises) is the same, and its readers
  did not change.
- New part of the contract, `Running`: whether a file has a `main` (`runnable`, `starts`), the commands that run it
  alone (`alone`), how it runs in its project (`inProject`: build files, `.venv`, the Node.js package), several files
  without a build tool (`companions`, `compiled`, `together`), the JVM main class (`mainClass`), a .NET project that
  starts instead of the file (`byBuild`), the console title and the worksheet. `ProjectModels` carries what the window
  knows (Node.js packages, .NET projects) to the language.
- `Launch.scala` (`EntryPoint`, `JvmMain`, `InPlace`), `FindMain.scala`, the run parts of `IdeRunning.scala` (`run`,
  `runProgram`, `runWorksheet`) and the Run entry of the editor's menu ask the registry and name no language. Their
  public calls are kept, so the debugger, the run panel and the tests call them as before.
- A script of JavaScript or TypeScript now goes through `InPlace` like the other languages (its rule moved from the
  window into `NodeLanguage.inProject`); it runs with the same command, in the same folder, under the same title.
- `WindowRuleTest` walks `src/forge` with its folders, so the files in `languages/` are checked too.
- `docs/roadmap.md`, R1: what this branch did and what is left of 2.3, one branch each.

Checks:
- `scripts/check.sh LanguageSupport Launch FindMain Presets ReviewFixes Dotnet WebCode WindowRule`: 8 suites, green.
- `scripts/check.sh --all` on the Mac: 146 suites green, 10 skipped (they need real tools or are opt-in), 225 s.
  After it only `runWorksheet` was tidied; `scripts/check.sh LanguageSupport WindowRule ScalaDebug` ran green again.
- `scripts/format.sh --test`: clean.
- New tests in `LanguageSupportTest`: every `Language` walks through the registry to its own implementation (its
  `language` is its key, a sample with `main` runs alone, an empty file does not, a language that does not run has
  `Running.Never`); the Node.js package and the .NET project choose how a file runs; `Launch`, `FindMain` and the run
  parts of `IdeRunning` name no `Language.X`.

Not checked:
- Run in the window itself (no window was opened): `IdeRunning.run` has no test of its own, as before. The parts it
  calls are tested.
- Left for the next branches of 2.3: debugging, diagnostics and code servers, lexing, completion, imports, formatting
  and refactoring (`docs/roadmap.md`, R1).
