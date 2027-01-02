# aivrelon-168: Passport: verdict per test, not per file

Problem:

Feature Passport (`src/forge/Passport.scala`) takes the results of the tests per test FILE. One passed test and no failed
one in a file make every criterion named in that file "Verified", even when the test of one criterion was skipped: the
skipped count shows only in the text. Example: one file, a test for AC-1.1 and a test for AC-1.2; the AC-1.2 test is
skipped, yet both criteria look verified. A green criterion must show which behaviour was checked, how and with what
result, so a criterion needs the result of its own tests.

What changes:

- R1. A criterion is linked to the specific tests that its marks name. The convention stays `spec: <feature>/AC-N.M`
  on any line; since 1.6 a mark names the part it stands on or above (the declaration and its body, `Passport.region`).
  A test result of a linked file belongs to the criterion when its name stands in that part, or the line the runner
  reports lies inside it. The name compared is the last piece of the runner's name (after ` > `), once whole and once
  without the parameter the runner adds (`pays(int)[1]`, `test_pay[2-3]`); the stored name keeps the parameter. A mark
  above a class covers every test in the class.
- R2. Each criterion keeps the results of its own tests (name, file, state) in `verification.json` and its own state:
  Verified (all its tests passed), Failed (one failed), Skipped (none failed, one was skipped: never Verified),
  Not run. Staleness stays first, per criterion, as before.
- R3. When a linked test file gave results but none of them can be told to be a test of this criterion (the runner
  gave only a file-level result, or the mark names no test), the state is Unknown: "File checked, result for this
  criterion unknown", never Verified. A run stored before this change has no per-test results and is Unknown too,
  until the tests run again.
- R4. The report and the command line say "k of n verified" for a feature; the Passport window shows the tests of the
  selected criterion with their results.

How we check (tests by name, `scripts/check.sh ...`):

- `PassportTest` "two tests of one file for two criteria: the skipped one is Skipped, the summary says 1 of 2" (R1, R2,
  R4).
- `PassportTest` "a change to the code both tests share makes both criteria out of date" (R4 staleness per criterion).
- `PassportTest` "a file-level result or a mark that names no test leaves the criterion unknown" (R3), and a run of
  the old format reads as Unknown.
- `PassportTest` "a parameterised test and a failed line inside the part belong to the criterion" (R1).
- The existing `PassportTest` cases, with test files that now hold the tests they name.
- `scripts/check.sh Passport`, then `scripts/check.sh --all`.
