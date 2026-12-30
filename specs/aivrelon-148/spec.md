# aivrelon-148: Issue-to-PR pipeline window

Item R3 of [the roadmap](../../docs/roadmap.md), part 2 of 2, built on [aivrelon-143](../aivrelon-143/spec.md), which
decided the stages, the switches, what each stage writes and how bots' review comes back.

Problem: the pipeline of aivrelon-143 has no window: nobody can choose an issue, see the stages, flip a switch or answer
a stage that waits.

What changes:

- Tools → Issue to Pull Request…: a window that does not block the editor. It reads the open issues of the project's
  GitHub repository, takes a branch name (default `issue-<number>`) and starts a run.
- The stages stand in a row, one after another as in Jenkins, each with its state (pending, running, waiting, passed,
  failed) and its switch "AI goes on". A click on a stage shows what it did, its files and its remarks with the AI's
  answers.
- A stage that waits shows Approve, Redo and Remarks…; remarks are written one per paragraph. A failed stage offers
  Redo and Remarks. Archive, which waits before it starts, offers only Approve.
- A switch, Allow tests and the minutes to wait for the bots' review may change while a stage works: `Pipeline.drive`
  takes them at its next step (`steer`).
- Run, Stop, Open working copy (as a project), Open pull request, Merge… (asks first; refused by `mergeBlocker`), the
  journal of the run. Every minute while apply waits, new comments of bots are read and apply works again.
- Runs saved before are shown again when the window opens.

How we check: `PipelineWindowTest` (UiSuite, stand-ins for GitHub and the AI): an issue runs through the stages, remarks
are answered, a switch holds, Merge asks, archive waits when its switch is off and puts the run into the archive; saved
runs come back. `PipelineTest`: a switch changed during a drive is taken. `scripts/check.sh PipelineWindow Pipeline`,
then `scripts/check.sh --all`.
