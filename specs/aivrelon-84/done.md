# aivrelon-84: what was done

Three update channels.

- **Configure → Updates:** LTS, Stable (default), Rolling release. The choice is kept.
- The channel of a release is set by the tag: `v1.4.0-lts`, `v1.4.1`, `v1.5.0-rolling`; the rules are in `docs/releases.md`, choosing the needed
  release is `Updates.scala`.
- Release checks on GitHub: rolling is published as a pre-release, LTS does not become "latest".

The program does not yet search for and download an update (the next step), which is said on the tab itself. Nothing was
released, the release scripts on GitHub were not run. The choosing rules were checked by a test; the tab is visible in the window, but its
contents were not opened.
