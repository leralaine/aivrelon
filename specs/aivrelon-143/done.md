# Done

- `Pipeline`: the stages explore → propose → apply → archive, each with its switch (default: explore and archive
  trusted, propose and apply wait), Approve, Redo and Remarks, the rule that a stage with an open remark fails instead
  of asking again, bots' remarks that reopen apply, the reasons that stop a merge, a driver that runs stages until one
  waits or fails (one driver per run), and the runs saved in `.aivrelon/pipelines` (archived ones in its `archive`
  folder). The Flight Recorder gets `#<issue> <stage>: <state>` only.
- `PipelineWork`: a `git worktree` with the branch `issue-<number>` under `~/.aivrelon/tasks/` from the default branch
  of the remote; questions to the AI as in Battle (it may ask to read files three times and repair a wrong answer once;
  explore and propose may write only into `specs/<branch>/`, nothing under a dot); apply runs the tests when allowed,
  commits, pushes, opens the pull request with `Closes #<issue>`, waits for the checks and the bots, takes failed checks
  (with the end of their log) and bots' inline comments as remarks, at most three rounds, and answers the bots in their
  threads; `refresh` takes bots' new comments while apply waits; `merge` only on a person's word, refused while a
  remark is open, apply has not finished or a check failed; archive removes the working copy and deletes the local
  branch only when the remote has its last commit.
- `CodeHost`: open issues (pull requests left out) and one issue with its comments, for GitHub.

- After Codex's review of PR 16: a run refuses a branch or working copy that is already there (two runs of one issue
  shared one), a failed check answered without a change fails apply instead of passing as ready, and a failed archive
  can be tried again with Redo.

## Checks

- `scripts/check.sh PipelineWork Pipeline CodeHost`: 3 suites passed (`PipelineTest` 9 tests, `PipelineWorkTest` 3
  tests on a real Git repository with a bare remote, `CodeHostTest` with the new issues test); again after the fixes
  of the review: `scripts/check.sh PipelineWork Pipeline` passed.
- `scripts/check.sh --all`: 148 suites, all passed but `ProjectTest` (2 tests of recent projects and local AI profiles,
  which keep their data in the Java preferences of the user); other sessions ran their tests on this computer at the
  same time. `scripts/check.sh ProjectTest` alone passed. An earlier `--all` found the word `Stage(` of the stage enum
  in `WindowRuleTest` (fixed) and a timeout of `AppReviewFixesTest` under the same load (passed alone).

## Not checked

- Against the real GitHub and a real AI: the tests use stand-ins for both. The window that draws the pipeline is the
  next branch of R3.
