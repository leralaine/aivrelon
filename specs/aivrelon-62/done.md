# aivrelon-62: what was done

The plugin `examples/plugins/vulnerabilities` (full access). Install: **Settings → Plugins → Install folder…**.

- **Check** reads the whole dependency tree (Maven, Gradle, npm, `requirements.txt`, Go, Cargo), asks osv.dev and shows
  vulnerable libraries, who brought them and in which version they are fixed.
- **Update all dependencies** gives direct dependencies the newest stable versions, vulnerable indirect ones the fixed one, and at once
  builds the project. If the build fails, it shows the errors, checks whether it built before the update, and finds which changes
  break it. The update stays in the files, **Undo update** returns the former.
- `saveAll()` and `filesChanged()` were added to the full-access interface.

Checked: tests of parsing trees, writing versions and the whole path with a stand-in server; in the window on a trial project a check
with real osv.dev data (npm and Python), update, a message about a broken build and undo. The build in the window had no internet
access, so a successful build after a real update was not checked. Maven, Gradle, Go and Cargo were not run with real
programs (there is no `mvn`, `gradle`, `cargo` here). Not run on Windows and Linux. Not compared with IntelliJ.
