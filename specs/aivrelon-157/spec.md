# aivrelon-157: Downloads as a component of the window

Problem: `IdeDownloads` is a mixin of `ForgeIde` (R1 2.1): its state (`activeDownload`, `downloadRunning`,
`downloadCancelled`) sits in `IdeProjects`, and any part of the window can read and change it. It also holds the AI
theme generator, which belongs to the look of the window.

What changes: a class `Downloads` with its dependencies in the constructor (status, Output console, task list, Scala CLI
lookup) and the surface `install`, `resolveLibrary`, `cancel`, `running`, `close`; the settings page holds it
(`IdeSettings.downloads`). `resolveUserPath` and `scalaCliPath` become `Downloads.userPath` and `Downloads.scalaCli`.
`generateTheme` and `themeGeneration` move to `IdeAppearance`. `IdeDownloads.scala` is gone; `IdeProjects` loses four
`var`s.

How we check: `AppDownloadsTest` (new, on `AppSuite`: the page's buttons call the window's component; a script standing
in for Scala CLI resolves a library and shows in the task list; one download at a time; Cancel stops the program),
`WindowRuleTest` (the component is read by the rule); `scripts/check.sh`, `scripts/check.sh --all`,
`scripts/format.sh --test`.
