# aivrelon-171: done

What changed:

- Archive (`PipelineWork.archive`):
  - Changed or deleted committed files stop it: "Changes to committed files would be lost: … Commit or undo them,
    then Redo archive". The working copy and the change stay.
  - New files that are not ignored are moved, not deleted, to `<copy>-left-<run id>` beside the copy in
    `~/.aivrelon/tasks`, with their paths (`aside`). A folder nobody committed moves whole, as git lists it. The move
    never overwrites, moves a link as a link, refuses a path outside the copy, and a move that fails leaves archive
    Failed for Redo. The words name them: "moved 2 files the task did not write to …: out, test-output.txt".
  - A kept local branch is named with its commit: "the local branch issue-7 stays with commit abc1234, which the remote
    does not have: push it or delete it yourself".
- Apply's note on left-out files ends with "archive will move them aside".
- While a checked draft waits for Publish (`Pipeline.unpublished`):
  - Approve reads **Finish without publishing…**, loses the primary style (Publish is the one primary button), and
    asks first: "Commit abc1234 is not pushed and no pull request is opened. Archive removes the working copy; the
    commit stays on the local branch issue-7 of this project, and you can push it later with Git."
  - The journal says "approved without publishing abc1234".
  - The dialog has its own headline and button, "Finish without publishing?" and "Finish": the window's `confirm`
    takes a `PipelineWindow.Question` (headline, text, button, danger), so the IDE no longer shows the merge dialog's
    "Merge the pull request?" and "Merge" for it (Codex review of PR 41).
- `Stage.Archive.about`, the note under the window and `docs/guide.md` no longer say that archive always removes the
  branch.
- Decided in the arena of 2027-01-02 (questions 2 and 3, the judge's verdict, approved): move aside, not delete.

Checks:

- `scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest`: exit 0 (7, 11 and 3 tests).
  - New `PipelineWorkTest` "finishing without publishing keeps the draft on the local branch; archive moves new files
    aside": a committed file changed after apply stops archive with the message and keeps the change; after undoing
    it, Redo archives; `test-output.txt` and the folder `out` (with `report 1.xml`) are in the kept folder with their
    text; the words name them, the branch and the commit; the local branch points at the draft and the server has no
    branch.
  - New `PipelineWindowTest` "with a checked draft waiting, approving is finishing without publishing and asks first":
    the label, no primary style, the question names the commit and the branch and has the headline "Finish without
    publishing?" and the button "Finish", a no leaves apply waiting, a yes archives with the journal line. The merge
    test checks "Merge the pull request?" and "Merge".
  - `PipelineWorkTest` "without a sign-in…" checks the new words of a kept branch.
- `scripts/check.sh --all`: exit 0, 177 suites, 15 skipped, 300 s after the Codex fix (294 s before), with no other test run on the machine.
- `scripts/format.sh --test`: all files formatted.

Not checked:

- The window was not looked at on screen; the label and the question are checked through `PipelineWindowTest`.
- Kept folders are never cleaned up by aivrelon; the words say where each one is.
- Ignored files still go with the working copy (`worktree remove --force`), as before.
- A move across disks (a tasks folder that is a link to another disk) was not tried; the kept folder is beside the
  copy, so it is a rename on one disk.
