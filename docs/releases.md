# Releases and update channels

The user chooses a channel in **Configure → Updates**. The channel of a release is set by the version tag:

| Channel | Tag | What those who chose it receive |
| --- | --- | --- |
| LTS | `v1.4.0-lts` | only LTS |
| Stable (ordinary, the default) | `v1.4.1` | ordinary and LTS |
| Rolling release | `v1.5.0-rolling` | everything |

- Numbers `X.Y.Z` are not repeated between channels: the release with the larger number is newer.
- The program gets the number without the suffix.
- Rolling is published on GitHub as a pre-release, LTS does not become "latest": the `releases/latest` links lead to the ordinary one.
- LTS and ordinary releases are made by a tag and only with the permission of the repository owner.
- Rolling releases are made by themselves: every change of `main` that passes the Linux check gets the next patch number
  and is published (`.github/workflows/rolling.yml`). Permission to merge into `main` is therefore permission to publish
  a rolling release. Only the last ten rolling releases are kept, so the list does not hide the ordinary ones.

## How the program learns about a new version

- Twenty seconds after start and then every six hours (the "Look for new versions by itself" checkbox), and also on the
  **Check now** button. A look that did not succeed by itself is repeated after twenty minutes. The list of releases is taken from this repository; the GitHub sign-in from
  Source control is used if there is one.
- If the chosen channel has a newer release with a file for this system, a message appears in the status bar with
  **Download** and **Not now** buttons. Nothing is closed.
- A slow or broken connection is changed for another one, which goes on from the same place; what has arrived is kept
  for the next time. The size and checksum of the whole file are verified.
- On a Mac the program installs it itself: the file waits in `~/Library/Caches/aivrelon/updates`, and after the last
  window of this copy is closed it takes the place of the program. **Restart now** does this at once. Settings are kept.
  On the rolling channel the download also starts by itself.
- On Windows and Linux the file is downloaded into Downloads, and a person installs it.
- A build on your own computer gets the number of the last `v*` tag.
