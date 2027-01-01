# aivrelon-158: Appearance as a component of the window

Problem: `IdeAppearance` is a mixin of `ForgeIde` (R1 2.1) that mixes four things: the colours, Darkness and icon of
the theme (with their state in `IdeProjects` and `ForgeIde`: `customTheme`, `systemDark`, `appIcon`, `iconLook`,
`iconPause`, `iconWorker`, `themeTokens`), the AI theme generator, reading and keeping the settings, and the rows of
the settings pages.

What changes: a class `Appearance` (theme colours on every window, Darkness per theme, the icon, the AI theme) with its
dependencies in the constructor; the settings hold it (`IdeSettings.appearance`). Reading and keeping the settings
becomes `IdeState.load` / `IdeState.save`, without a window; the window's reaction to them stays in `IdeViews`
(`loadPreferences`, `applyAppearance`, `updateMetrics`). The rows of the settings pages move to `IdeSettings`.
`IdeAppearance.scala` is gone; `IdeProjects` and `ForgeIde` lose eight members.

How we check: `AppAppearanceTest` (new, on `AppSuite`: the icon and colours of the window are the component's; a
theme's Darkness is kept for it and forgotten at its original; a theme an AI made is applied only with a yes),
`IdeStateTest` (new: settings kept and read back; a missing made theme falls back; a first start is simple, without
AI), `WindowRuleTest`; `scripts/check.sh`, `scripts/check.sh --all`, `scripts/format.sh --test`.
