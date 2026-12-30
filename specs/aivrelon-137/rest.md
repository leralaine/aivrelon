# aivrelon-137: left for later

Codex reviewed the pull request twice; every remark of both rounds is fixed (see `done.md`). A third round was not
asked for: each round was finding a few small edge cases, and the owner stops the loop there.

- Tests (`Tests` tab) and Services runs end through the same `buildEnded` and do not yet remember their project the way
  Build does. Switching projects during a test run could put its failures in the other project's Problems.
- The Windows path of a kotlinc file address is converted by `Path.of(URI)`, but no Windows machine ran it; the weekly
  Windows check of GitHub will.
