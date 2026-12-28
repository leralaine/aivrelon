# aivrelon-67: what was done

Remarks T-01, Q-01 and A-02 from the review report of `1300c17`.

- No compiler warnings remain (deliberate catches and preview APIs are marked in the code).
- `build.sh` after the tests writes how many of them were skipped and which: a green run does not mean everything was checked.
- Search and the analyzer do not read what is named in `.gitignore` (such files are visible in the tree).
- Classes and methods for search are parsed again only in changed files, and in all project files, not the first 3000.

`.gitignore` from user settings (`core.excludesfile`) and `.git/info/exclude` are not read. Checked by tests on a Mac.
