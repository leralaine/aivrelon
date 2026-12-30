# aivrelon-140: Make AppWindowTest stable on Linux

Problem: "the window fits screens of 16:10, 16:9, 21:9 and small ones" failed once on Linux CI (run 52754313144,
`smallest Mac: the last button of the rail ends at 694.0, under the status bar at 672.0`) and passed on rerun. The rail
fits its gaps in code (`fitRail`, on a change of the viewport), but `styles.css` also gives `.nav-rail` a `-fx-spacing`.
An author stylesheet wins over a value set in code, so every later pass of CSS at the same height (the focus moves, a
style class changes) took the gaps back to 9 px, and nothing fitted them again. Whether such a pass came between the
resize and the measurement depended on timing. The window has the same bug: at a height of 700 the Settings button
went under the status bar after a focus change.

What changes: the rail's ScrollPane fits the gaps at each of its layouts from its own height, so it never uses a stale
viewport. Theme changes to the button sizes are covered too. The stylesheet no longer sets `-fx-spacing` on the rail.
The test forces a pass of CSS at each size before it measures, so the old fault shows every time.

How we check: `scripts/check.sh AppWindow` (fails with the CI message on the old code, passes with the fix), then
`scripts/check.sh --all`.
