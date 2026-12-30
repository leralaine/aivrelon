# aivrelon-133: GitHub without the browser

## Why

To finish a pull request one had to leave aivrelon: to see whether the checks passed, to read why one failed, to run it
again and to merge. An agent that drives aivrelon from the command line could not do any of it.

## What

- AC-133.1 A pull request shows its checks: passed, failed or running.
- AC-133.2 The log of a check can be read; the token is not sent to the address the log is stored at.
- AC-133.3 A check can be run again.
- AC-133.4 A pull request can be merged only when no check failed or runs, it is not a draft, and it is still at the
  commit whose checks were read. In the window the person confirms it.
- AC-133.5 The window has this in the Pull Requests tab.
- AC-133.6 `aivrelon --cli` has `pulls`, `pull`, `checks`, `log`, `comment`, `rerun` and `merge`. Writing needs
  `--allow-post`, merging needs `--allow-merge`.
- AC-133.7 `aivrelon --mcp` reads pull requests and checks only with `--allow pulls`; `--allow post` lets it comment and run a check again. It does
  not merge.
- AC-133.8 The sign-in is the one the person made in aivrelon (Git's credential store). No command prints it.

## Not in this task

Checks and merging for GitLab and Bitbucket, and GitHub Enterprise on the command line.
