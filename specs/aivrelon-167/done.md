# aivrelon-167: done

What changed:

- `PipelineWork.apply` no longer goes from a round to `git add --all`, a commit and a push. After the AI's answer is
  written:
  - tests not allowed (R1): the task's files are committed in the working copy and apply fails with "Checks were not
    run: … a local draft … nothing was pushed. Allow tests and redo apply to check it". No push, no pull request, no
    Publish for it, also when `publish` is on;
  - tests failed: as before (a remark and another round, at most `rounds`);
  - tests passed: a local commit. With `publish` on, the push, the pull request, the answers in the bots' threads and
    the watch of checks and bots follow as before. Without it and with a remote, the commit is kept as `Run.draft`
    and apply waits (`Outcome.waits`), also when "AI goes on" is on (R3). Without a remote it ends as before,
    committed in the working copy.
- R2: `commit` stages only the files the stages reported as written (explore, propose and every round of apply, from
  `Step.files` and the round's `write`), from `git status --porcelain=v1 -z --untracked-files=all`, after a
  `git reset -q` so that nothing staged earlier slips in. Other changed files are left out and named in the journal
  ("left out of the commit, the task did not write them: …") and in the words of apply.
- R3: `Pipeline.publish(run)` (the **Publish** button of the window, shown only when apply waits with a draft) sets
  `Run.publish` and starts apply again; apply then pushes the approved draft without asking the AI. `Run.publish`
  set before the run is the explicit setting for the branch. Later rounds (remarks from the pull request) push.
- R4: before pushing the draft, apply compares `HEAD` with `Run.draft` and the task's files with `HEAD`; if either
  changed, nothing is pushed, apply fails with "Files changed after your approval: …", and `publish` and `draft` are
  cleared, so the person must Publish again.
- `Run.publish` and `Run.draft` are saved in the run's JSON. A run saved before this change that already has a pull
  request reads as `publish = true`, so its remark rounds keep pushing.
- `PipelineWork` takes `check` (the tests of the copy, `Battle.tests` by default) so that tests can pass without a
  real build.
- Window: the Publish button, the words of apply that waits with a draft, a "Publishing: …" line in the stage's
  detail, the note under the window; `Stage.Apply.about`; `docs/guide.md`.
- After the review of PR 37:
  - Before the checks, apply looks for changed or deleted tracked files outside the task. If there are any, it runs no
    checks, commits nothing and fails with "Files outside the task changed: …", because the checks would test a tree the
    commit does not have. New untracked files are still left out and named, as before: the reports and logs of earlier
    checks are such files. A new untracked source file made by another tool is therefore not caught.
  - The files apply wrote are saved in the run (`Pipeline.wrote`) right after each write, before the checks run. After
    a stop during the checks they are still the task's files, not strays.
  - Remarks on apply and Redo of apply clear `Run.draft`, and the Publish shortcut also needs no open remarks. A publish
    that failed (a network error, say) followed by remarks no longer pushes the old draft without asking the AI.
  - Tests: `PipelineWorkTest` "a tracked file changed outside the task stops the checks; the files written are kept
    before the checks", and the failed-publish case in `PipelineTest` "Publish is only for…". Both fail on the earlier
    code, and the first also fails with only the early saving of files removed.

Checks:

- `scripts/check.sh PipelineWorkTest PipelineTest PipelineWindowTest`: exit 0 (11, 5 and 2 tests).
  - New `PipelineWorkTest` "tests not allowed: a local draft without the stray file, nothing is pushed" and "checks
    passed: a local commit that waits for Publish; a change after the approval is not pushed".
  - `PipelineWorkTest` "an issue becomes a pull request…" now waits for Publish before the pull request;
    "a failed check answered without a change…" allows tests and publishing up front; the test without a remote
    allows tests.
  - New `PipelineTest` "Publish is only for an apply that waits with a checked draft…"; `PipelineWindowTest` presses
    Publish.
- `scripts/check.sh --all`, twice: 172 suites, 15 skipped, exit 1 both times, with different failures unrelated to the
  pipeline (run 1: ModelCommandTest, AppEditingTest, AppTasksTest, AppDownloadsTest start-ups, PluginTest, LaunchTest,
  AppPackWindowTest; run 2: AppEditingTest, AppTasksTest, AppVoiceTest start-ups, PluginTest, ProjectTest,
  AiAccessTest). The worktree aivrelon-164 ran its tests at the same time, and these suites share the user's
  Preferences and settings. The seven suites of run 1 passed when run again alone
  (`scripts/check.sh ModelCommandTest AppEditingTest AppTasksTest PluginTest LaunchTest AppPackWindowTest
  AppDownloadsTest`: exit 0). A third `scripts/check.sh --all`, with no other test run on the machine: 172 suites,
  15 skipped, all passed (exit 0).
- `scripts/format.sh --test`: all files formatted.

Not checked:

- The window was not opened by hand; the Publish button is checked through `PipelineWindowTest` only.
- No real GitHub: the push and the pull request are checked against a local bare remote and a stand-in `CodeHost`.
- Changed behaviour the person may notice: a file left in the working copy (for example output of the tests that
  `.gitignore` does not cover) is no longer committed, so archive refuses until it is removed, as it says.
- Redo after "Checks were not run" asks the AI again; checking the existing draft without a new answer is a possible
  follow-up.
