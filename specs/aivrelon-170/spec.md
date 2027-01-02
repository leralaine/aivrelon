# aivrelon-170: Verify passes only when every criterion is proved

Problem: `aivrelon verify <feature> --allow-run` ends with 3 only when a criterion Failed. A criterion that is
Skipped, Unknown (a mark that reaches no test), Not run, Out of date or has No test ends with 0, so a script reads
"nothing failed" as "proved". (Decided in the arena of 2027-01-02: the judge's verdict on question 1, approved.)

What changes:

- `verify` ends with 0 only when every criterion of the feature is Verified, and with 3 otherwise.
- `--allow-unproved` keeps the old rule: only Failed ends with 3.
- Options may come in any order; an unknown option ends with 1.
- A line on stderr says what is not proved: "1 of 3 verified; not proved: AC-1.2 Skipped, AC-1.3 Unknown".
- In the JSON, `failed` means "this row fails the command", and a new field `proved` says whether the criterion is
  Verified.
- `passport` and `report` do not change: they show what is stored and run nothing, so old runs never turn them red.
- The usage text and `docs/guide.md` state the exit codes.

How we check: `PassportTest` "verify fails unless every criterion is proved; --allow-unproved fails only on Failed"
(the rows and the note from Verified, Skipped, Unknown and No test criteria made with stub runs; all Verified passes;
an old-format run keeps `passport` at 0; `--allow-unproved` without `--allow-run` and an unknown option end with 1).
`scripts/check.sh PassportTest CliTest`, then `scripts/check.sh --all`.
