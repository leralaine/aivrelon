# aivrelon-185: Full test runs in parallel: preferences of each run in memory

Problem: on macOS every JVM of the user writes its Java preferences into one file
(`~/Library/Preferences/com.apple.java.util.prefs.plist`). Two full test runs at once, in two worktrees, lose each
other's writes, so app suites such as `AppFindTest` and `ReportTest` fail at random. Sessions had to queue
`scripts/check.sh --all` behind a lock, one worktree at a time, which slows the work down.

What changes:

- Tests get `-Djava.util.prefs.PreferencesFactory=forge.MemoryPreferencesFactory` (`//> using test.javaOpt` in
  `project.scala`): the preferences of a test JVM live in its memory, with nothing written to the user's file. The app
  itself keeps the system store.
- `MemoryPreferencesFactory` (test sources) gives one user root and one system root per JVM, built on the existing
  `MemoryPreferences`.
- A test proves the factory is in use, so that a lost option shows as a failure, not as random failures later.
- `AGENTS.md` no longer asks for full runs one at a time.

How we check: `PreferencesIsolationTest`; `scripts/check.sh --all` in two worktrees at the same time, both exit 0;
the user's preferences file is not touched by a run (its modification time stays).
