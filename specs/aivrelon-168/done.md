# aivrelon-168: done

What changed:

- `Passport.verify` no longer counts a whole test file for every criterion named in it. For each criterion it keeps
  only the results of the tests its marks name: the test's name (the last piece of the runner's name, whole or without
  the parameter, as in `pays(int)[1]` or `test_pay[2-3]`) stands in the part of a mark, or the line the runner gave
  lies inside it. A mark above a class names every test of the class. `Passport.names` does the matching.
- `Passport.region` now lets annotations and decorators (`@Test`, `@pytest.mark...`) belong to the declaration under
  them. Before, a mark above `@Test` named only the `@Test` line, so the test body was outside the part that the
  staleness check hashes, and its name could not be found.
- After the review of PR 38: an annotation on the line of its declaration (`@Test void pays() {}`) ends the part
  there; before, the part ran on to the next declaration, so a skipped or failed neighbour spoilt the criterion.
  Annotations alone on their line, with or without arguments, still take the declaration under them.
  `PassportTest` checks both; the old code fails it.
- `Run` keeps `tests` (file, name, state of each test of the criterion) and `unknown` (linked test files that ran but
  had no test of this criterion) in `verification.json`.
- New states `Skipped` and `Unknown`. A failed test gives Failed; a linked file with no test told apart gives Unknown
  ("File checked, result for this criterion unknown: ..."); a skipped test gives Skipped, never Verified; only when
  every test of the criterion passed is it Verified, and the reason names the tests. A run written before this change
  has no per-test results and reads as Unknown until the tests run again.
- `Passport.summary` gives "k of n verified"; the report says "n criteria, k of n verified: ...", and the Passport
  window shows it with the results of each test of the selected criterion.
- Staleness (criterion text changed, linked part changed, linked file gone) is unchanged and still comes first, per
  criterion.
- `docs/guide.md` describes where to put the mark in a test file and the new states.

Checks:

- `scripts/check.sh PassportTest`: 12 tests, 0 failed. New cases: two tests of one file for two criteria with the
  second skipped (Verified, Skipped, "1 of 2 verified", round trip through `verification.json`); a change to the code
  both share makes both out of date; a file-level result, and a run in the old format, give Unknown; parameterised
  names, a failed line inside the part, pytest names and word boundaries (`pay` does not match `test_pay`).
- The existing cases now have test files that hold the tests they name (the old fixtures had empty classes, which is
  exactly the per-file verdict this task removes).
- `scripts/format.sh`: done.
- `scripts/check.sh --all`: exit 0, 172 suites, 15 skipped, 279 s (the third run).
  - The first two runs failed other suites (PluginTest, AppCatalogTest, AppEditingTest, SpeedTest, ProjectTest,
    AiAccessTest, AppReviewFixesTest) while the session of aivrelon-167 ran its tests at the same time; they keep
    consent, history and settings in the shared user preferences. Rerun alone they passed. AppCatalogTest failed
    three times alone (once in a clean checkout of `main` with this change, once passing there without it), then
    passed 5 of 5 here with the change: it is flaky, and nothing of it touches the passport.

Not checked:

- No real Maven, Gradle, pytest or JS run against a project with marks: the runner's names were taken from the readers
  (`ProjectTests` JUnit XML, `Tests.jest`, `Tests.node`, `Dotnet`) and fed to `verify` by hand in the tests.
- The Passport window text was not looked at on screen; only `ProposalPassportWindowTest` opens the window.
- JUnit 5 `@DisplayName` names and Kotlin backtick names work when the text stands in the mark's part; a dynamic name
  built at run time does not match and gives Unknown.
- `aivrelon verify` on the command line still fails (exit 1) only for Failed; Skipped and Unknown do not fail it.
