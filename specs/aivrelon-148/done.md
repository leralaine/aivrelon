# Done

- Tools → Issue to Pull Request… (`PipelineWindow`, `IdeViews.showPipeline`): one window for a project that does not
  block the editor. It reads the open issues of the GitHub repository, takes the branch name (default `issue-<n>`) and
  starts a run; the runs saved before are listed and shown again.
- The stages in a row with arrows, each with its state (the colours of Workflows; running and the chosen stage are two
  new style classes) and its switch "AI goes on". What is shown follows the stage at work until the person clicks
  another stage: its words, files, and remarks with the AI's answers.
- A stage that waits: Approve, Redo, Remarks… (one remark per paragraph). A failed stage: Redo and Remarks; archive:
  Approve while it waits, Redo when it failed.
- Run, Stop (of the run on screen), Open working copy (as a project), Open pull request, Merge… (asks; `mergeBlocker`
  refuses), Allow tests, minutes for the bots' review, the journal. Every minute while apply waits, bots' new comments
  are read and apply works again.
- `Pipeline.drive` takes `steer`: a switch or setting changed while a stage works is taken at its next step; the window
  does not save a run that works (only the run that works does), so an older state is never written back.
- After a review of the window's threads (`javafx-review`): a run that works in the background updates only its row when
  another run is on screen; nothing that arrives after the window closed starts a run; the assistant is chosen on the
  thread of the window when a run starts.
- After Codex's review of PR 18: the value of a switch or of Allow tests is taken when it is clicked (a later run on
  screen does not change it); a look at the bots' comments is dropped when the person decided meanwhile; the window's
  saves go one after another and a run starts only after them; one window per project is kept for every project.
- `docs/guide.md` describes the window; R3 is marked done in `docs/roadmap.md`.

## Checks

- `scripts/check.sh PipelineWindow PipelineWork Pipeline WindowRule`: 4 suites passed, and
  `scripts/check.sh PipelineWindow Pipeline WindowRule` again after the fixes of the review (`PipelineWindowTest`: an issue
  runs through the stages with remarks, a switch, Merge and an archive that waits; saved runs come back).
- `scripts/check.sh --all`: 149 suites (aivrelon-143 merged in), all passed but `LaunchTest` and `PlacesTest`, which
  keep their data in the Java preferences of the user while two other sessions ran `--all` on this computer; once they
  ended, `scripts/check.sh LaunchTest PlacesTest ProjectTest` passed. An `--all` before the review fixes passed whole.

## Not checked

- The window by eye and against the real GitHub and a real AI (the owner uses the screen; the tests use stand-ins).
- Switching between two runs while both work, and closing the window while a stage works, have no test of their own.
