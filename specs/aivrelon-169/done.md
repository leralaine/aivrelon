# aivrelon-169: done

What changed:

- New setting "Show tool names on the left panel" (`Settings.railNames`, key `rail.names`, off by default), on the
  Appearance page under Interface size and in the Look section of the setup window. `IdeState.railNames` is read by
  `load` and written by `save`. A change is also written and flushed at once by the listener in `loadPreferences`, so
  it survives a crash.
- With the setting on, `refreshNavigation` gives the rail the style class `named`. Every button of the rail shows its
  name, the first line of its accessible text, to the right of its icon. That covers the panels, the tools of a
  project, Settings, and plugin buttons (a command by its title, a panel by the panel's title). The icon stands in a
  box 24 px wide, so every name starts at the same place. `styles.css` makes the named rail 176 px wide (168 px in
  Prism) and cuts a name that is too long with an ellipsis. With the setting off, the buttons are icons only, as
  before.
- `RailTools` gives every built-in button of the rail a line on what it does. The tooltip is the name, then that
  line. The five lines of the report are word for word (in English, like the rest of the UI). The accessible text
  stays the name alone, so the tests and screen readers that find buttons by it are unchanged.
- The rail still scrolls in a short window; the width does not change how it scrolls.
- `docs/guide.md`: the setting, under Appearance.
- After the review of PR 39: the name of the selected tool takes `-forge-on-accent` (in Prism `-forge-accent-text`),
  like its icon, so it stays legible on the accent, for example Contrast with Lime. `AppRailNamesTest` checks that the
  selected name's colour differs from the others; without the rule it fails.

Checks:

- `scripts/check.sh RailTools AppRailNames`: exit 0.
  - `RailToolsTest`: every built-in button has a line, the report's five lines, and the shape of the tooltip.
  - `AppRailNamesTest`: the setting is off by default and the buttons have no text. The tooltip of Flight Recorder
    names what it does. The box of the Appearance page turns the setting on, and the preference is written at once.
    Every button then has its name, the rail is wider, and `IdeState.load` of the preferences reads the setting back.
    Turning it off takes the names away.
- `scripts/check.sh AppWords AppTasks WindowTest WindowRuleTest SettingsPages AppSettings`: exit 0.
- The rail with names was rendered once off screen (a snapshot in a test that was then deleted) in the default theme.
  The names are legible and line up; the selected button keeps its colour.
- `scripts/format.sh --test`: all files formatted.
- `scripts/check.sh --all`: exit 0, 174 suites, 15 skipped, 278 s, with no other test run on the machine.

Not checked:

- Only the default theme was looked at. Prism, Notepad and plugin themes were not rendered with names.
- No plugin was installed for the look; plugin buttons get their names by the same code, but were not seen.
- The window was not opened on screen.
