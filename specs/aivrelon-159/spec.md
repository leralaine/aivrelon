# aivrelon-159: Settings pages as a component of the window

Problem: `IdeSettings` is a mixin of `ForgeIde` (R1 2.1): its pages read the window's fields (project, open file,
Send button, settings window, plugin themes) and set `refreshThemeList`, a `var` of `IdeProjects`.

What changes: a class `SettingsPages` with its dependencies in the constructor builds the pages (editor, runtime
profile, updates, appearance, AI, downloads), the theme, accent and size choices, the sliders, and the window of the
inspections; it owns `refreshThemes`. `IdeSettings` keeps only what holds the components (`appearance`, `downloads`,
`settings`, the inspection profiles) and the names `IdeSetup` calls, as one-line forwarders, until the R2+R8 branches
that change `IdeSetup` have merged. `moduleRow` and `compact` move to `IdePlugins`, their only user.

How we check: `AppSettingsTest` (new, on `AppSuite`: the first start's Appearance page is the component's and refuses
Custom without a made theme; plugin themes join the list on `refreshThemes`; a language for Reformat on save is kept),
`WindowRuleTest`; `scripts/check.sh`, `scripts/check.sh --all`, `scripts/format.sh --test`.
