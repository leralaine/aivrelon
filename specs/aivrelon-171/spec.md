# aivrelon-171: Archive moves stray files aside; finish without publishing asks first

Problem (the judge's verdict on questions 2 and 3 of the arena of 2027-01-02, approved):

- Apply commits only the files the task wrote. Any other new file in the working copy (output of the checks that
  `.gitignore` does not cover, a file made by hand) then makes archive refuse, and the person has to delete it outside
  the IDE and press Redo.
- While a checked draft waits, Approve and Publish look the same. Approve ends apply without pushing; archive follows
  at once, and the run can never be published. The texts say archive removes the branch, but it keeps a branch whose
  commit the remote does not have.

What changes:

- Archive still refuses on changed or deleted committed files: "Changes to committed files would be lost: … Commit
  or undo them, then Redo archive". New files that are not ignored are moved, not deleted, to
  `~/.aivrelon/tasks/<copy>-left-<run id>` with their paths, and named: "moved 2 files the task did not write to …".
  A move never overwrites, moves a link as a link and stays inside the copy; a failed move leaves archive Failed and
  Redo repeats it. Apply's note on left-out files adds "archive will move them aside".
- While a checked draft waits, Publish is the only primary button; Approve reads **Finish without publishing…**, is
  plain, and asks first: the commit is not pushed, no pull request is opened, the commit stays on the local branch.
  The journal says "approved without publishing <commit>", and archive's words name the branch and the commit.
- The guide, `Stage.Archive.about` and the window's note say that archive keeps a branch the remote does not have.

How we check: `PipelineWorkTest` "archive moves new files aside and refuses on changed committed files" (the stray
file of the test without tests is in the kept folder with its text, archive's words name it, the copy is gone; a
committed file changed after apply fails archive and stays), `PipelineWorkTest` "finishing without publishing keeps
the draft on the local branch" (journal, archive words, branch at the draft, nothing on the server),
`PipelineWindowTest` (the label and the question before finishing). `scripts/check.sh PipelineWorkTest PipelineTest
PipelineWindowTest`, then `scripts/check.sh --all`.
