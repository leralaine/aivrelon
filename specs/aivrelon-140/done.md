# aivrelon-140: done

- Cause: `.nav-rail` had a `-fx-spacing` in `styles.css`, and `fitRail` set the gaps in code only when the rail's
  viewport changed. A value from an author stylesheet wins over one set in code, so every later pass of CSS at the same
  height (a focus change, a style class added) set the gaps back to 9 px and nothing fitted them again. At 1100×700 the
  last button then ended at 694, under the status bar at 672. CI saw it only when such a pass happened to come between
  the resize and the measurement. The window had the same bug.
- `IdeSides`: the rail's ScrollPane fits the gaps at each of its layouts, from its own height. There is no stale
  viewport, and a theme change of the button sizes is covered too. The listeners on the viewport and on the buttons are
  gone. `styles.css`: no `-fx-spacing` on `.nav-rail` or `.prism .nav-rail` (the code's 9 px was already the gap in both
  themes).
- `AppWindowTest` "the window fits screens...": at each size it forces a pass of CSS on the rail before it measures, as
  a focus change does. The check itself is unchanged.

Checked on a Mac: with the old `IdeSides.scala` and `styles.css` the new test fails every time with the CI message
(`smallest Mac: the last button of the rail ends at 694.0, under the status bar at 672.0`). With the fix,
`scripts/check.sh AppWindow` passed three times in a row, and again within `--all`. `scripts/check.sh --all`: exit 0, 146 suites, 10 skipped,
199 s. `scripts/format.sh` changed nothing.

Not checked: Linux itself on this machine (the branch's GitHub checks run it); the window by eye.
