# aivrelon-3: what was done

## Darkness slider — 25.12.2026

- Settings → Appearance → **Darkness**: from 0 (the lightest) to 100 (the darkest). The **Original** button returns the original look.
- Original marks: Graphite 60, Forest 61, Rose 65, Ocean 68, Light 9. For themes from AI and plugins the mark is counted from their colours. Contrast does not change.
- Every theme remembers its own value.
- Below 30 a theme becomes light, below 10 the editor lightens too.
- On a Mac: View → Lighter Theme and Darker Theme, by 10%.

**Where the code is:** `Shade.scala` — colours, `ForgeIde.scala` — the slider and storage.

**How it was checked**
- `ShadeTest.scala`: 14 tests. Contrast is calculated for ten themes at each of 101 values, with different Liquid Glass, Theme strength and accents.
- On window snapshots the violet theme was looked through at 0, 20, 35, 60, 80 and 100 and the green one at 20 and 90.
- On Windows (a GitHub server) all tests passed, the program installed and opened a window 15 times in a row. The slider was not moved by hand there.
