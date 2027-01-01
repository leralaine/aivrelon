# aivrelon-158: done

What changed:
- `src/forge/Appearance.scala` (new): the look of aivrelon as a class with its dependencies in the constructor (the
  state, the preferences, `Ui`, the themes of plugins, the status, what to repaint, the macOS menu, how to lay the
  window out again, `Appearance.Ai` for the theme generator, the task list). It owns the icon and its worker, the
  system's darkness, the made theme, the CSS variables, the Darkness of the current theme and the AI request; its
  surface is `icon`, `systemDark`, `custom`, `tokens`, `originalDarkness`, `listen()`, `apply()`,
  `changeDarkness(by)`, `generate(mood)`, `generating`, `close()`. The code is that of `IdeAppearance` and of the
  generator, with the window's fields replaced by the constructor's; the listeners of the look (accent, font size,
  glass, strength, darkness, icon) are registered by `listen()`.
- `IdeState.load(preferences)` / `IdeState.save(preferences, custom)`: reading and keeping the settings, moved from
  `loadPreferences` / `savePreferences` without a change of keys or order.
- `IdeViews` has what the window does with the settings: `loadPreferences` (reads them, then its listeners),
  `savePreferences` (kept as a name: `IdeSetup` calls it and belongs to the R2+R8 branches), `applyAppearance`,
  `updateMetrics`. `IdeSettings` has the rows of its pages (`linkedCheck`, `moduleRow`, `compact`, `settingRow`) and
  holds `appearance`.
- `IdeAppearance.scala` is gone, so `ForgeIde` mixes in one trait less; `IdeProjects` lost `systemDark`, `appIcon`,
  `iconLook`, `iconPause`, `iconWorker`, `customTheme`; `ForgeIde` lost `themeTokens`. Their users read
  `appearance.*`; `ForgeIde.stop` calls `appearance.close()`.
- `WindowRuleTest`: `Appearance.scala` is a component read by the rule (no slow work in it).
- Tests: `AppAppearanceTest` (on `AppSuite`) and `IdeStateTest` (no window).

Checks:
- `scripts/check.sh AppAppearanceTest IdeStateTest WindowRuleTest`: exit 0.
- `scripts/check.sh` (32 related suites): all passed except `AppTasksTest`, whose `beforeAll` did not see the project
  open while another session ran `--all`; run alone it passes (exit 0).
- `scripts/check.sh --all`: 160 suites, 11 skipped; all passed except `SpeedTest` (`beforeAll`, the same) and
  `ModelCommandTest` (shares Java preferences); run alone both pass (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: the icon in the Dock and in the bundle (the worker runs `AppIcon.showInDock`, which the tests leave
alone, as before); the real window (rules).
