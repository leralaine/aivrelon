# aivrelon-167: Pipeline: keep checks apart from publishing

Problem: in the issue-to-PR pipeline (`PipelineWork.apply`) a round whose tests were not allowed (`allowTests`, off by
default) counts as success and goes straight to `publish`: `git add --all`, a commit, a push and the pull request. So
unchecked work, and any stray file that appeared in the working copy during the task, is committed and pushed, and
the person's approval of apply comes only after the push.

Requirements:

- R1. Tests not run is not success. When tests are not allowed, apply commits the task's files in the working copy
  (a local draft) and fails with the words "Checks were not run: …". Nothing is pushed, no pull request is opened,
  and Publish is not offered for that draft.
- R2. Only the task's files go into a commit: the files that the stages reported as written (explore, propose and
  every round of apply), not `git add --all`. A file that changed in the working copy but is not among them is left
  out and named in the journal and in the words of apply.
- R3. Publishing (the push, the pull request, the answers in the bots' threads) is a step of its own. After a round
  whose checks passed, apply commits locally and waits, also when "AI goes on" is on, as long as there is a remote to
  publish to; the person starts publishing with **Publish** (`Pipeline.publish`), which sets `publish` on the run.
  `Run.publish` set before the run is the explicit setting that allows it for this branch. Once publishing is
  allowed, failed checks and bots' comments come back as remarks and later rounds push as before.
- R4. What is published is what the person approved. Publish remembers the approved draft commit (`Run.draft`);
  before the push, if the branch moved from it or one of the task's files changed since, nothing is pushed, apply
  fails with "Files changed after your approval: …", and `publish` is turned off, so the person is asked again.

How we check (`scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest`, then `--all`):

- `PipelineWorkTest` "tests not allowed: a local draft without the stray file, nothing is pushed" (R1, R2): a stray
  file appears in the copy during apply; apply fails with "Checks were not run", the commit has only the task's
  files, the stray file is named and stays uncommitted, the remote has no branch and no pull request is opened.
- `PipelineWorkTest` "checks passed: a local commit that waits for Publish; a change after the approval is not
  pushed" (R3, R4): with a trusted apply and passing checks the run waits with a local commit and nothing pushed;
  a file changed after Publish stops the push and turns `publish` off.
- `PipelineWorkTest` "an issue becomes a pull request…" (R3): Publish pushes the approved draft and opens the pull
  request; checks and bots' remarks come back and are pushed as before.
- `PipelineTest`: `Pipeline.publish` only for an apply that waits with a draft; `publish` and `draft` are saved.
- `PipelineWindowTest`: the Publish button starts publishing of the draft that waits.
