# aivrelon-125: what was done

- `.github/workflows/rolling.yml`: after the Linux check of `main` passes, it tags the next patch number as `-rolling`,
  starts the three installers and keeps the last ten rolling releases.
- `SelfUpdate.scala`: on a Mac a script waits until the program is closed, checks the signature of the new one and puts
  it in place of the old one; a damaged one is not installed. **Restart now** does it at once.
- `build-mac.sh` removes old builds instead of keeping a copy of each.

All tests passed on the Mac, apart from one about the keyboard focus of a plugin panel, which fails when the computer
is in use and passes on its own.

Not checked: the workflow itself and an update from a published release — both work only after the merge into `main`.
