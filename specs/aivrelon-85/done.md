# aivrelon-85: what was done

A message about a new version and a "Download" button.

- The program looks for a release newer than its own in the chosen channel through the GitHub sign-in of Source control; the repository stays closed.
- A quiet message in the status bar: **Download**, **Not now**. On the Configure → Updates tab: **Check now**, the download and
  a checkbox that turns the check off.
- The file is downloaded into "Downloads" and verified by size and checksum; the token does not go to the file server. Nothing is
  installed or closed by itself.
- Builds on your own computer get the number of the last tag, so that they are not offered an old version.

Checked by tests with a trial server on this computer. Not checked with real GitHub: there is no release newer than 1.3.0. The
message itself and the tab in the window were not seen.
