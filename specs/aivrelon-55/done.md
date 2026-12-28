# aivrelon-55: what was done

Remarks A-02 and A-09 from the review report of `1300c17`.

- Walking a project does not go into caches in hidden folders (`.venv`, `.tools`, `.gradle`, `.scala-build` and others).
- The limit is raised from 5,000 to 20,000 files; an incomplete list is reported in the status bar.
- Files up to 8 MiB open. More than a million characters is plain text without colouring, checks and suggestions.
- Search and the analyzer still read files up to 1 MiB.

Not done: `.gitignore` and own exclusions, a background incremental index.

Checked by a test on a Mac. A large file was not opened in the window, speed on 20,000 files was not measured.
