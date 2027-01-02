# aivrelon-185: done

What changed:

- `project.scala`: `//> using test.javaOpt "-Djava.util.prefs.PreferencesFactory=forge.MemoryPreferencesFactory"`.
  Only the test JVM gets it; the app keeps the preferences store of the system.
- `test/src/forge/MemoryPreferences.scala`: `MemoryPreferencesFactory` gives every test JVM one user root and one system
  root in its memory. A removed node now leaves its parent, so a node made again under its name starts empty.
- New `PreferencesIsolationTest`: the factory is in use (it fails at once if the option is lost), and a removed node
  comes back empty.
- `AGENTS.md`: full runs in several worktrees may go at the same time.

Checks:

- `scripts/check.sh PreferencesIsolationTest AppSettingsTest`: exit 0.
- Two `scripts/check.sh --all` at the same time, in this worktree and a second one on the same commit, twice:
  - first pair: one run exit 0 (178 suites); the other had one failure, `TreeMenuTest`, a NullPointerException inside
    JavaFX's scroll gesture (`scrollGesture.sceneCoords` is null) in `Ui.prompt`. It is not about preferences; the suite
    passed three times alone;
  - second pair: both exit 0, 178 suites, 15 skipped, 270 s and 266 s.
  Other sessions ran their own tests on the machine at the same time.
- `scripts/format.sh --test`: all files formatted.

Not checked:

- That no test writes the person's preferences file: other programs wrote it during the runs, so its time says nothing;
  the test checks that the store of the test JVM is the memory one.
- `TreeMenuTest`'s JavaFX error under load was seen once and not fixed.
- Windows and Linux store preferences differently (registry, files under the home folder); the option applies there too
  and CI will show it.
