# aivrelon-172: done

Built on aivrelon-171 (PR 41, merged before this one).

What changed:

- **Run checks** in the pipeline window, beside Approve and Redo. It is shown when apply failed and its working copy
  holds work of the task, and enabled only with Allow tests and no open remark.
- `Pipeline.check(run)` refuses otherwise ("Allow tests first…", "A remark is still open…", "There is no work of apply
  to check…", or an archived run). It puts apply back to Pending with `Run.recheck`, and the journal says "a person
  asked to run the checks without a new answer". `recheck` is saved in the run's JSON and reads as false when
  missing. Redo and remarks on apply clear it.
- `PipelineWork.apply` with `recheck` clears it and never asks the AI. It shares one function with the rounds
  (`checked`): the guard against changed files outside the task, the checks, the commit of the task's files (HEAD
  when nothing changed).
  - A pass goes the usual way: it waits with the draft and Publish ("Checked without a new answer; the checks passed
    …"), pushes when publishing was allowed, or stays committed without a remote.
  - A failure ends apply: "The tests did not pass: …. Redo asks the AI for a new answer, or write remarks".
  - Tests turned off in between: "Tests are not allowed, so nothing was checked".
  - With publishing already on, a pass pushes and watches the pull request as before, but remarks that come back
    (failed checks, bot reviews) are kept and end apply: "Remarks came back from the pull request (1). Nothing was
    asked of the AI: Redo asks it to answer them". Before, they started a round of the AI (Codex review of PR 42):
    `published` takes the same `again` as `checked`; Publish of an approved draft keeps its rounds.
- The words of "Checks were not run" now end "Allow tests, then Run checks (Redo asks the AI for a new answer)". The
  guard's words say "then press Run checks, or redo apply". `docs/guide.md` describes the button.
- Decided in the arena of 2027-01-02 (question 4, the judge's verdict, approved).

Checks:

- `scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest`: exit 0 (8, 12 and 4 tests) before and after the Codex fix.
  - New `PipelineWorkTest` "Run checks checks the draft whose checks never ran without asking the AI; a failure ends
    there":
    - the words name Run checks, and the button is refused without tests;
    - a failing check ends apply with no new question to the AI and the commit unchanged;
    - tests turned off after the button run nothing;
    - a pass makes the earlier commit the draft that waits for Publish, with the AI asked no more and nothing pushed.
    - with publishing on, the pull request opens, its failed check comes back as an open remark, apply fails with
      the words above, the AI is not asked and the pushed branch and the file stay as they were.
  - New `PipelineTest` "Run checks is for an apply that failed with work in its copy, tests allowed and no open
    remark": the refusals, the journal, the JSON round trip and an old run without the field, and Redo and remarks
    clearing it.
  - New `PipelineWindowTest` "Run checks shows for an apply that failed…": the button is shown and disabled, enabled
    after Allow tests, and pressing it runs apply again.
- `scripts/check.sh --all`: exit 0, 177 suites, 15 skipped, 299 s after the Codex fix and the merge of 171 (295 s before), with no other test run on the machine.
- `scripts/format.sh --test`: all files formatted.

Not checked:

- The window was not looked at on screen. A disabled JavaFX button shows no tooltip, so the reason it is disabled is
  told by the words of apply ("Allow tests, then Run checks") rather than by the tooltip.
- As at apply, a new untracked source file passes the guard: it is tested but not committed (the comment in `checked`
  accepts this). Setting such files aside before the checks, with the helper of aivrelon-171, is a possible follow-up.
- Publish pressed after Run checks was not driven to a pull request in the test; the state it leaves (waiting,
  `draft` = the commit) is the one the Publish tests start from.
