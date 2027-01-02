# aivrelon-180: done

What changed (criteria in `requirements.md`, marks `spec: aivrelon-180/AC-N.M` on the tests):

- `Guards` (new, pure where it can be): the lock of the criteria (`lock`, `extend`, `allow`), the guard against weaker
  checks (`weaker` over the text of the marked parts, `skippedNow` over the results), `split` of test files from code,
  `Limits` with `Limits.of(level)` for F4's levels, `Spent` and `reached`, the kinds of failure (`kind`, `signature`),
  `judge` for two runs on one version (flaky tests), the second opinion (`risky`, `review`, `findings`, `opinion`),
  and `Record` with its JSON.
- `Pipeline.Run.guards` (one field, saved under `"guards"`, old runs read with the usual values);
  `Pipeline.allowWeaker`, `Pipeline.limit`, `Pipeline.reviewer`, `Pipeline.create(level = …)`. Approve and Publish
  are refused while a weaker check waits; Redo and remarks clear it.
- `PipelineWork.apply`: locks before the first answer (the linked tests run on the base version with Allow tests);
  guards every answer and Run checks; a weaker check waits with "Needs your decision" and commits nothing; allowing
  checks, commits and records the approval with the commit. A failed check runs again once on the same version
  (only the files of the failed tests when there are any): flaky stops the rounds, a missing dependency stops at once
  without asking the AI, the same failure in two rounds in a row stops; the remark to the AI names the kind, the failed
  tests or the end of the log. Limits of rounds, time and tokens are checked before every question; reaching one
  stops with what was tried. A second model reviews a risky change before the commit; findings wait for the person.
  The Propose prompt asks for `requirements.md`; the Apply prompt tells the AI the marked tests are locked.
- `Passport.verify`: a failed test runs again once; one that passes then is flaky, the criterion is `Flaky`, not
  proved (the CLI's verdict fails on it without `--allow-unproved`).
- The pipeline window: code and test files apart, the decision with each diff beside its criterion, **Allow weaker
  checks** (asks first), the lock, limits, spent and tried in the details, a **Limits** row and **Second opinion**.
  `IdeViews` gives the window the assistants by name. `docs/guide.md` describes it.

Checks:

- `scripts/check.sh GuardsTest PipelineWorkTest PipelineTest PassportTest PipelineWindowTest`: all passed.
- `scripts/check.sh --all` (under the shared lock): 178 suites, one failure, `AppAgentChatTest.beforeAll` ("the
  project is opened" timed out) while other sessions ran tests beside it: the known loss of shared Java preferences.
  All 24 `App*Test` suites then ran alone under the lock: passed. Linux CI on the pushed commit: passed.
- After the review rounds, `scripts/check.sh --all` again (19b2491, under the lock): 178 suites, seven failures, all
  in suites that keep shared Java preferences (`AppTabsTest`, `AppFindTest`, `AppPackWindowTest`,
  `ProposalPassportWindowTest` waiting for "the project is opened", two of `PluginTest`, `SessionMemoryTest`) while
  other sessions ran tests. Those six suites then ran alone under the lock: passed. Linux CI on 19b2491: passed.

Review (ChatGPT Codex connector): seven rounds with findings, all fixed with tests:

- a test added to a part already locked is locked too; Allow weaker checks allows only the weakening shown;
- assertions are compared whole over several lines and with chained matchers (`expect(got)` / `.toBe(4)`);
- a test flaky on the task must pass three runs in a row, each run passing whole, before it counts again; the
  passport marks a test flaky whether it turned from fail to pass or from pass to fail;
- the budget is checked after an answer and before the commit; Stop during the second opinion commits nothing;
- a retry that broke or found a dependency missing gives the kind; an allowed skip is not asked about again.
- only additions to a locked test pass (a changed input line waits too), and a run that leaves a locked test out
  waits for the person.

Not checked, and limits of the approach:

- The guard reads the text of the marked parts. Only additions pass: a removed test, a new skip, an assertion removed
  or changed (over several lines and chained matchers), or any other line changed or gone (`val want = 4`) waits for
  the person. A moved or reformatted test counts too and waits for the person.
- A locked test counts as left out by a run only when its name came from a run on the base version (tests allowed at
  the lock); names read from declarations are not compared with a runner's names, which may differ.
- Tokens are estimated from characters; the assistants do not report them.
- F4 does not exist yet: `Pipeline.create` takes its level by name and the window starts every task as "Approved".
- The Changes tab of the AI screen is being built in another session: `Guards.split` is there for it; here the
  pipeline window lists test files apart.
- The aivrelon window was not opened on screen; the window is tested on `AppSuite`/`UiSuite` only.
