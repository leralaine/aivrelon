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
- A release is made by a tag and only with the permission of the repository owner. Merging into `main` alone releases nothing.

## How the program learns about a new version

- Twenty seconds after start and then every six hours (the "Look for new versions by itself" checkbox), and also on the
  **Check now** button. The list of releases is taken from this repository; the GitHub sign-in from
  Source control is used if there is one.
- If the chosen channel has a newer release with a file for this system, a message appears in the status bar with
  **Download** and **Not now** buttons. Nothing is closed.
- The file is downloaded into Downloads, its size and checksum are verified. A person installs it.
- A build on your own computer gets the number of the last `v*` tag.
