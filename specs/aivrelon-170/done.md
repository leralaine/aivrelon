# aivrelon-170: done

What changed:

- `aivrelon --cli <folder> verify <feature> --allow-run` ends with 0 only when every criterion is Verified. Failed,
  Skipped, Unknown, Not run, Out of date and No test end it with 3 (`Cli.verdict`). A line on the errors names what is
  not proved: "1 of 3 verified; not proved: AC-1.2 Skipped, AC-1.3 No test" (`Found.notes`, printed also with
  `--json`).
- `--allow-unproved` keeps the old rule: only Failed ends with 3; the note then says "(allowed by --allow-unproved)".
- The options come in any order; an unknown option ends with 1 ("Unknown option …"); `--allow-run` is still required.
- The rows of `verify` and `passport` carry `proved` (the criterion is Verified); `failed` says whether the row fails
  the command, as in `workflow`.
- `passport` and `report` are unchanged: `passport` ends with 3 only on a stored Failed, `report` with 0, so old
  stored runs (Unknown) turn nothing red. `verify` runs the tests first, so an old run never shows there.
- The usage text and the Feature Passport part of `docs/guide.md` give the end codes (0, 3, 1 and 2).
- Decided in the arena of 2027-01-02 (question 1, the judge's verdict, approved): the default is strict, No test fails
  too.

Checks:

- `scripts/check.sh PassportTest CliTest`: exit 0 (13 and 6 tests). New `PassportTest` "verify fails unless every
  criterion is proved; --allow-unproved fails only on Failed": rows, `proved` and the note for Verified + Skipped +
  No test, Unknown from a mark whose file holds no result of its test, Failed with `--allow-unproved`, all Verified
  with no note; `--allow-unproved` without `--allow-run` and `--strikt` end with 1. "a file-level result…" now also
  checks that `passport` ends with 0 on an old-format run.
- `scripts/check.sh --all`: exit 0, 177 suites, 15 skipped, 297 s, with no other test run on the machine.
- `scripts/format.sh --test`: all files formatted.

Not checked:

- The end code of `verify` through `Cli.main` with real tests: the test builds the feature with stub runs and checks
  `Cli.verdict`; `main` turns any `failed` row into 3 as before.
- Scripts of users that call `verify`: they may turn red after the update, as intended. No workflow in `.github/`
  calls it.
