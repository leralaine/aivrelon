# aivrelon-107: review remarks of 27.12.2026 — errors, waits, repeats, update hash

Items 2, 3, 6, 7, 9 and the small ones from docs/code-review-2026-12-27.md.

- An update without a checksum is not downloaded.
- Swallowed errors are written into the window's log; one way to get the text of an error (`Problems`).
- The theme at start is read in parallel with building the window; waits through events or `Waiting`.
- Repeating `sout`/`println` starters are removed.
