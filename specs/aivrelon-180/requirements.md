# Requirements: locked criteria (F1) and limits of automatic fixing (F8)

Copied from `specs/aivrelon-175/roadmap.md` (F1, F8) and numbered for `Specs`: R-1 to R-3 are F1's R-1.1 to R-1.3,
R-4 to R-6 are F8's R-8.1 to R-8.3.

## R-1 The criteria and their checks are fixed before the code

- AC-1.1 When requirements are approved, the task records, for each criterion, its test identifiers and their result
  on the base version. A new test that fails on the base version is expected.

## R-2 A weaker check stops the automatic acceptance

- AC-2.1 A round that removes a test linked to a criterion, marks it skipped or ignored, or changes an assertion's
  expected value puts the task in "Needs your decision". It shows the diff of the test next to the criterion.
- AC-2.2 After the person approves such a change, the criterion's record says so, with the commit.

## R-3 Changes to checks are shown apart

- AC-3.1 The Changes tab lists changes to test files separately from changes to the code.

## R-4 A task has limits: rounds, time and tokens

- AC-4.1 The limits come from the level of control (F4) and can be changed per task. Reaching one stops the task with
  what was tried.

## R-5 Kinds of failure are told apart: an error of the code, a missing dependency, a broken build, a flaky test

- AC-5.1 The same failure twice in a row stops the rounds and names its kind. A missing dependency never leads to a
  rewrite of the code.
- AC-5.2 A test that passes and fails on the same version is marked flaky, and is not counted as proof.

## R-6 A second model can review a risky change

- AC-6.1 It gets the criteria, the changes and the results. It must name a criterion, a file and a way to reproduce.
  An answer without them is not shown as a finding.
- AC-6.2 Agreement of two models is never shown as proof.
