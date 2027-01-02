# aivrelon-174: done

Built on aivrelon-173 (local tasks, PR 43), which this branch contains; merge 173 first.

What changed:

- `IdeAiMode` (a new part of `ForgeIde`): **IDE | AI** toggles in the top bar and View → AI Mode (Shortcut+Shift+A,
  reserved in `AppMenu.keys`). AI mode puts the AI screen in the centre of the window and takes the left panel away;
  both are set aside, not closed, so the open files, the file in front and its cursor stay. One screen per home folder
  is kept, with its chosen task, change and tab. Open in IDE (`jump`) goes to IDE mode at the file and line, at once
  when the working copy is the open project, else after `openProject` opens it (`afterProjectOpened`; a jump waits
  for one opening only). Closing the project to the demo leaves AI mode.
- `AiScreen`: top (title, the built-in process, stages with a colour and a word: Done, Running, Needs your decision,
  Failed, Not started), left (active and finished tasks, New task), centre (the run's dialog as bubbles, questions
  with option buttons and an answer field, Accept requirements / Approve / Redo / Publish / Run checks / Finish without
  publishing, which asks first, Send and Ask the AI to fix, the last journal entry, Go on, Stop), right (Requirements,
  Changes, Checks, Preview). Tabs read in the background and only when what they show changed. It drives runs like
  the Issue to Pull Request window: saves in order on one thread, switches taken by a running stage.
- `AiScreen.home`: a linked Git worktree shows the tasks of its main checkout.
- `TaskChanges`: the files of a working copy that differ from where the task began (the merge base with its base
  branch, of the remote when there is one), committed or not, the task's files apart from others; a file's diff (a
  new file whole); the first changed line of a diff.
- Two views of one run: `Pipeline.Store.find` and `moved`; a decision in the AI screen or the Issue to Pull Request
  window on a run the other view moved on is refused, and the run is shown as it is now (found by the JavaFX review
  of this change; this view's own save that has not landed yet is not taken for such a move).
- The Codex review of PR 45: a message or a setting (Allow tests) saved from one view onto a run the other view moved
  on now goes onto the saved run (`latest`), so it no longer puts an older state back; a setting made while the other
  view's stage works reaches that stage (`Pipeline.wish`, shared by the views of one project, replaces each view's own
  map); the dialog redraws on a new turn once it holds `ChatHistory.most` turns (the key is the turns, not their
  count); Open in IDE with New window gives the new window `--open=<file> --line=<n>`, and it opens the file at the
  line once the folder is open (`NewWindow.at`, `jumpOnOpening`).
- The second Codex review of PR 45: Go on in the AI screen (and Run in the Issue to Pull Request window) on a task the
  other view moved on shows the task as it is instead of running its older state; coming back to AI mode
  (`Screen.refresh`) lists tasks made elsewhere, reads the task on screen again when another view moved it, and
  makes the tabs read the working copy again; choosing a tab again reads it again. Messages of issue runs reach the
  AI through aivrelon-173 (65370c9), merged here.
- The third Codex review of PR 45 (small remarks, fixed without another review round):
  - the Issue to Pull Request window of a linked working copy uses the tasks of its main checkout, as AI mode does,
    so `/task` and AI mode show one list;
  - a remark refused because another view moved the task, or ran it, stays in the message field;
  - a diff that arrives late for another task or file is dropped.
- `resources/styles.css`: the switch and the screen's background from the theme's tokens.
- `docs/guide.md`: an AI mode section.

Checks that ran:

- `scripts/check.sh TaskChangesTest AiScreenTest AppAiModeTest AppMenuTest PipelineTest PipelineWindowTest`: passed.
  `AiScreenTest` walks the readiness scenario with a stand-in AI on a real Git working copy: New task, a question
  answered with an option, the requirements read and accepted, a failing check, the changes and the diff of a file,
  Open in IDE at line 1, the criteria of the Feature Passport, Ask the AI to fix, a passing check with a commit,
  Preview's unknown, Finish without publishing; and a task saved before, whose tabs say what is not known.
  `AppAiModeTest` switches with the button and the menu entry behind Shortcut+Shift+A, and checks open files, the
  cursor, the same screen and its chosen task, and a jump to a line.
- The JavaFX review (`javafx-review`) of `AiScreen`, `IdeAiMode` and the window: four findings, all fixed (stale
  decisions across two views, AI mode left on after closing the project, a save after the screen closed, a jump left
  waiting after a cancelled opening).
- `scripts/check.sh --all`: passed, 181 suites run, 15 skipped, 303 s, with no other full run on the machine.
- After the Codex review: `scripts/check.sh PipelineTest AiScreenTest NewWindowTest PipelineWindowTest AppAiModeTest`
  passed (AiScreenTest: a message and Allow tests saved onto what another view saved, the new turn of a full dialog
  shown; PipelineTest: a wish is shared by one project's views and no other project's).
- After the Codex review, `scripts/check.sh --all` under the shared lock: 181 suites, 15 skipped, 304 s; 3 tests
  failed, all of them Java Preferences writes read back (`ProjectTest` history and local profile, `LaunchTest`
  services), while test processes of other sessions ran on the machine (and a targeted run of aivrelon-182). None of
  them touches this change. Run alone again, `ProjectTest` passed; `LaunchTest` failed again while another session's
  full run was going. Linux CI is the clean full run for this push.
- After the second Codex review, with aivrelon-173 merged: `scripts/check.sh AiScreenTest PipelineTest
  PipelineWorkTest PipelineWindowTest AppAiModeTest AppLocalTaskTest` under the shared lock passed (4, 18, 9, 7, 2
  and 1 tests; AiScreenTest: Go on with a task another view moved on, and a task made elsewhere listed on return).
- After the third Codex review: `scripts/check.sh AiScreenTest AppLocalTaskTest PipelineWindowTest AppAiModeTest`
  under the shared lock passed (5, 1, 7 and 2 tests; AiScreenTest: a refused remark stays). The shared home of the
  Issue to Pull Request window in a linked working copy and the late diff are not covered by a test. The home is
  found beside the window for every project, so `WindowRuleTest` keeps `IdeViews.scala` at one disk call (passed).
- `scripts/format.sh --test`: clean.

Not checked or not done:

- The window was not opened on screen (the person did not say the screen is free): the layout, the colours of the
  Prism themes and the shortcut pressed as a key are not seen by eye; the menu entry is fired in the test.
- The readiness scenario ran with a stand-in AI, not a real one, and "checks the feature in the running app" has no
  preview: the Preview tab says it is unknown and offers Open working copy.
- The ideas' "Needs update" state, the choice of process, partial acceptance of changes and a per-criterion check table
  under the stages are not built.
- Open in IDE on a task whose working copy is not the open project asks This window / New window, as opening any
  project does. The new window's jump is checked by `NewWindowTest` (the arguments) only: no second window was started.
- The AI screen and the Issue to Pull Request window do not refresh each other live; a decision on an out-of-date
  view is refused instead.
