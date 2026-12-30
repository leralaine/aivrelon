# aivrelon-141: done

- `docs/roadmap.md`: a new section "The next stage" with the order R1 – R8, what each item needs first, and what its own
  specification must decide. It was written from the owner's answers to questions on 30.12.2026. The old roadmap is kept
  below as history; A-06 (plugins off the window thread, done in aivrelon-136) and Q-01 (checks on GitHub run) are
  marked done, UX-02 moved to "Waiting on others".
- `specs/README.md`: aivrelon-128 – 140 marked Merged (each branch checked as an ancestor of `origin/main`).
- Facts in R2 were measured on the installed Mac app of 30.12.2026 (`du` of `/Applications/aivrelon.app`). The
  Dependabot alert in R6 was read with `gh api`.

Checks: documents only, no code changed; `scripts/format.sh --test` clean.

Not checked: the R4 rows of the IntelliJ comparison against the current code (R4 starts with that check); the sizes on
Windows and Linux.
