# aivrelon-180: Locked criteria and limits of automatic fixing (F1, F8)

Problem (roadmap F1 and F8 of aivrelon-175): in Apply the AI writes the code and the tests, and on a failed check it gets
another round. It may pass by removing, skipping or weakening the test, and the result looks like a real fix. A round
may also repeat one error without end, or keep rewriting working code because a dependency is missing.

What changes (the criteria are in `requirements.md` of this folder):

- `Guards` (new): the lock of the criteria, the guard against weaker checks, the split of test files from code, the
  limits, the kinds of failure, the flaky test, and the second opinion. Pure functions where it can be.
- Apply records the lock before its first answer: every criterion of `specs/*/requirements.md` of the working copy,
  its linked test parts (`spec: <feature>/AC-N.M`) and their result on the base version (run only with Allow tests).
  A linked test that appears later is added with the base result "new": a new test failing on the base is expected.
- After every answer the guard compares the linked parts with the lock: a test removed, a skip or ignore added, an
  assertion removed or its expected value changed. Any of these ends the round with "Needs your decision" (apply
  waits, nothing is committed) and the diff of the test beside the criterion. **Allow weaker checks** runs the checks,
  commits, and records the approval with the commit; Redo or remarks ask the AI again.
- The window lists test files apart from code files.
- `Run.limits` (rounds, minutes, thousands of tokens; `Limits.of(level)` for F4's levels, changeable per task) and
  `Run.spent`. Reaching one stops apply with what was tried (`Run.tried`). Tokens are estimated: 4 characters each.
- A failed check runs again once on the same version. A test that passed once and failed once is flaky: it stops the
  rounds and proves nothing (also in `Passport.verify`, state Flaky). The kind of a failure is told from the results
  and the log: code, missing dependency, broken build. A missing dependency stops at once (no answer of the AI, no
  change of the code); the same failure in two rounds in a row stops the rounds; both name the kind.
- `Run.reviewer`: an optional second model reviews a risky change (a linked file touched, a weaker check allowed, or
  more than ten files). It gets the criteria, the changes and the results; a finding must name a known criterion, a
  file and a reproduction, or it is dropped. Its silence or agreement is never called proof.

How we check: `GuardsTest` (lock, guard, kinds, limits, findings), `PipelineWorkTest` (a stand-in that deletes an
assertion waits with "Needs your decision" while the tests pass, allowing records the commit, a fix of the code goes
through; two identical failures of a missing module stop with "missing dependency" and no change to the code; a flaky
test stops; a limit stops; a reviewer without a reproduction gives no finding), `PipelineTest` (allow and the store),
`PassportTest` (flaky), `PipelineWindowTest` (tests apart, the decision). `scripts/check.sh GuardsTest PipelineWorkTest
PipelineTest PassportTest PipelineWindowTest`, then `scripts/check.sh --all`.
