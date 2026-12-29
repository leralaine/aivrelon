---
description: Compile and run the tests related to the changed files (or the named suites)
allowed-tools: Bash(scripts/check.sh:*)
---
Run `scripts/check.sh $ARGUMENTS` from the repository root (no arguments: the tests related to the changed files;
`--all`: every test). Report the last line and, if it failed, each compile error or failed test with its file and line.
Do not open the full log unless the printed lines do not explain the failure.
