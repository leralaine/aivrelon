# aivrelon-125: rolling releases by themselves and self-update

Branch `aivrelon-125`. Asked 28.12.2026: one copy of the program on the computer, which pulls new versions by itself,
with every smallest change (a rolling release).

## What is needed

1. Every change of `main` that passes the checks is published as a rolling release.
2. On a Mac the program installs a downloaded version itself, without changing settings. On the rolling channel it also
   downloads it itself.
3. Old builds do not pile up on the computer of a developer.

## Done when

- `rolling.yml` publishes after a merge, and at most ten rolling releases are kept.
- A test replaces a small signed program from a disk image, and refuses a damaged one.
- `build-mac.sh` keeps no old builds.

Windows and Linux keep installing by hand.
