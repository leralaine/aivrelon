# aivrelon-135: what was done

`docs/architecture-plan.md` is written. The numbers in it were counted on `main` at `e4783c3` with searches over `src/`,
`test/` and `.github/workflows/`; selected files were read, not every line.

Not done and not checked: the tests were not run and the application was not started; items 4 and 10 of the review of
27.12.2026 (section 3.3 of the plan) were not looked at again. No item of the plan is started: the owner chooses them.

## Phase 0

- 865 unused imports removed; `-Wunused:imports -deprecation -feature -Werror` is on.
- `return` inside a delayed block of the test run replaced (it could not leave the method once the block ran later).
- The Linux checks run for pull requests from forks.

Left: the other unused-code warnings (about 35), one formatter (it would collide with every open branch), a separate fast
test job, tests on macOS, and phases 1 to 3.
