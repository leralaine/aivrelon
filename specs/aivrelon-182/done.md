# aivrelon-182: done

F4 of the roadmap. Built on aivrelon-173 and aivrelon-174 (PRs 43 and 45), which this branch contains; merge them
first.

What changed:

- `Pipeline.Control`: Fast, Approved (the default), Step by step. `Run.control` is saved with the run; old files read
  as Approved. `Pipeline.local` and `Pipeline.create` take a level, which sets the trust of the stages.
  `Pipeline.control` changes the level of a run: the stages that have not passed trust the AI as the level says, and a
  stage that waited to start may start when the new level has no such wait.
- Step by step: every stage waits before it starts (`startsAfterApproval`, `Run.waitsToStart`; **Start explore** and
  so on approve the start) and again after its work. Redo and remarks are refused before a stage has begun. Asking for
  a stage again counts as the approval to start it. Apply makes one round and no automatic retries
  (`PipelineWork.apply`). A stage that has begun is `cleared`, so a later change of level never takes its wait after the
  work for a wait to start.
- Fast: explore, propose and apply go on by themselves. A question becomes an assumption (`Decision.assumed`, its
  default as the answer, "No default given: the AI decides" without options). It is shown in the dialog, the questions
  box and the requirements, and the person may change it (`decide`, "assumption N changed").
- Questions (`Pipeline.Asked`, `Pipeline.ask`):
  - each has a kind: behaviour, compatibility, data access or cost; a question of another kind, or of none, is not
    asked, and the journal says so;
  - each has options, each with what it would change (`effects`), and a default, one of the options (the first when
    the AI names none);
  - `Run.question` is the one to answer: `decide` refuses another open question ("Answer question 1 first"), and a
    decision or an assumption can still change at any time.

  `PipelineWork.questions` reads the new form and the old one. The prompt asks the AI to study the project first, to
  ask only such questions, the most important first, and at Fast to give a default it stands by.
- The level of the project: a setting per project folder (`Settings.level`, read and kept through `Pipeline.Levels`). In the AI screen, New task
  has a level chooser preset to the project's level, with the stages of the chosen level (`Pipeline.plan`,
  `AiScreen.planText`) and "Keep this level for the project". **Level** at the top changes the level of the task on
  screen. The Issue to Pull Request window has "Level of a new run" with the same keep box.
- Both views draw questions with `PipelineWindow.questionNodes`: the question to answer now, with its kind, its options
  with what each would change and the default; the others under "Waiting after it"; the assumptions, each with a field
  for another answer.
- After the Codex review of PR 52:
  - the project's level went from a file of the project to `Settings` (AGENTS.md: a setting only through `Settings`);
  - a change made while a stage works is named (`Pipeline.wish(root, run, what, edit)`), so a newer level, switch
    or Allow tests replaces the older one instead of being replayed; before, a level changed back and forth kept a
    step-by-step task from ever waiting before explore;
  - changing a decision or an assumption that later stages already went by makes those stages go again (archive
    aside) and drops the checked draft, so Publish cannot push work made from the old answer.
- `docs/guide.md`: the levels in the AI mode section, and questions in the local-task paragraph.

Checks that ran:

- `scripts/check.sh PipelineTest PipelineWorkTest`: passed (23 and 11 tests).
  - `PipelineTest`: Fast skips the approval of requirements and records its assumptions; Approved waits; Step by step
    waits before each write and after it, archive too, and a redo starts at once; one open question at a time, kinds
    and defaults; the level of a project, the level of a run, a change of level (also after a stage worked) and old
    files.
  - `PipelineWorkTest`: the new question form with effects and default, a question of another kind left out, both forms
    parsed; step by step waits before every stage, and a failing check ends apply after one round.
- `scripts/check.sh AiScreenTest PipelineWindowTest`: passed (5 and 7 tests). AiScreenTest: the project's level
  preset in New task, the stages of each level shown, a step-by-step task waiting before explore and starting on Start
  explore; one question at a time with the others listed; Fast's assumption in the questions box and the requirements.
- `scripts/check.sh --all` under the shared lock: passed, 181 suites run, 15 skipped, 307 s.
  After merging the Codex fixes of aivrelon-173 and aivrelon-174 again: passed, 181 suites, 15 skipped, 314 s.
- After the Codex fixes of PR 52: `scripts/check.sh PipelineTest PipelineWorkTest AiScreenTest PipelineWindowTest
  AppAiModeTest AppLocalTaskTest` under the shared lock passed (24, 11, 7, 7, 2 and 1 tests: the level as a setting,
  a level changed back and forth, an assumption changed after a checked draft).
- Then `scripts/check.sh --all` under the shared lock, after merging aivrelon-174 again: 181 suites, 15 skipped; one
  failure, the start of `AppRailNamesTest` (the window did not come up in time), which passed when run alone under the
  lock. An earlier full run failed in PluginTest and AiAccessTest (real Java Preferences) while another worktree ran
  its full check without the lock; the same suites failed in aivrelon-174 then too. The new level test uses
  `MemoryPreferences`.
- `scripts/format.sh --test`: clean.

Not checked or not done:

- The window was not opened on screen: the layout of the choosers is not seen by eye.
- The prompt's new guidance was not tried with a real AI; the stand-ins answer in the new form.
- Changing the level of a task leaves its open questions open; at Fast they are not turned into assumptions.
- The limits of automatic fixing per level beyond "one round step by step" belong to F8.
