# aivrelon-159: done

What changed:
- `src/forge/SettingsPages.scala` (new): the pages of the settings as a class with its dependencies in the
  constructor (state, preferences, `Appearance`, `Downloads`, `UpdateNotice`, `Ui`, the status, the plugin themes,
  how a page is laid out, the number field, the owner of a folder chooser, the open file and its language, the
  inspections and what to redraw after them, `SettingsPages.Ai` for the AI page). Its surface: `editor()`,
  `performance()`, `updatesPage()`, `appearancePage()`, `aiPage()`, `downloadsPage()`, `themeChoice()`,
  `accentChoice()`, `sizeChoice()`, `level(...)`, `showInspections(...)`, `refreshThemes()`; the companion has
  `linkedCheck`. The code is that of `IdeSettings`, with the window's fields replaced by the constructor's;
  `refreshThemeList` (a `var` of `IdeProjects`) became the component's `refreshThemes`.
- `IdeSettings` is now the holder of the settings' components (`appearance`, `downloads`, `settings`, the inspection
  profiles), plus one-line forwarders for the names `IdeSetup` calls (`constructor*`, `themeChoice`, `accentChoice`,
  `sizeChoice`, `level`, `linkedCheck`): `IdeSetup` belongs to the open R2+R8 branches (PRs 22, 25, 28), so it is not
  touched here. When they have merged, `IdeSetup` calls `settings.*` and the forwarders go.
- `moduleRow` and `compact` moved to `IdePlugins`, their only user; `IdePlugins` calls `settings.refreshThemes()`.
- `WindowRuleTest`: `SettingsPages.scala` is a component read by the rule.
- `MemoryPreferences` (new, tests only): preferences that live in one test. `IdeStateTest` and `AppAppearanceTest`
  (both from aivrelon-158) use it, because the store of the system is one file per user on macOS, shared with every
  other test run: during `--all` a write of `IdeStateTest` was lost to another run once.
- `AppSettingsTest` (new, on `AppSuite`): the first start's Appearance page comes from the component and refuses
  Custom without a made theme; plugin themes join the list on `refreshThemes` with their titles; a language chosen
  for Reformat on save is kept and shown.

Checks:
- `scripts/check.sh AppSettingsTest WindowRuleTest`, `scripts/check.sh IdeStateTest AppAppearanceTest`: exit 0.
- `scripts/check.sh --all`: 161 suites, 12 skipped; all passed except `AppDownloadsTest` (`beforeAll`: the project
  did not open while other sessions ran checks), `IdeStateTest`, `PlacesTest` and `NewWindowTest` (Java preferences
  shared between test runs). Run alone all four pass (exit 0); `IdeStateTest` now uses `MemoryPreferences`.
- `scripts/format.sh --test`: exit 0.

Not checked: the real settings window (rules); the Updates page's buttons (they ask GitHub; `UpdateNotice` has its
own tests).

## Map for the next branches of R1 2.1

Done as components: `VoiceInput` (156), `Downloads` (157), `Appearance` (158), `SettingsPages` (159). Mixins left in
`ForgeIde` (lines today): `IdeDebugging` 150, `IdeRunning` 371, `IdeBottomPanel` 145, `IdeRefactoring` 185,
`IdeCompletion` 269, `IdeCodeNavigation` 277, `IdeFiles` 306, `IdeMenus` 358, `IdeSides` 470, `IdeViews` 559,
`IdePlugins` 568, `IdeAssistant` 678 (+ `IdeAssistantSetup` 31), `IdeEditor` 685, `IdeSetup` 533 (R2+R8 owns it now),
`IdeProjects` 1001, `IdeSettings` 82 (holder only).

Next, in order: running and debugging (`IdeDebugging` first: 150 lines, its state is `debugger` and the debug view),
then `IdeRunning` (the run panel, `jvm`, `activeBuild`, `tests`), then the editor group (`IdeCompletion`,
`IdeCodeNavigation`, `IdeRefactoring`, `IdeEditor`), then `IdeProjects` with a `Workbench` model without JavaFX
(`project`, the open files, `generation` and the other counters). Pattern: a class with the window's fields it needs
in its constructor (a small case class for a group of callbacks, like `Appearance.Ai`), held by the trait that shows
it, an `AppSuite` test, and the file added to `components` in `WindowRuleTest`. Check the stacked PRs (27 → 29 → 30
→ this one) have merged before basing the next branch on `origin/main`.
