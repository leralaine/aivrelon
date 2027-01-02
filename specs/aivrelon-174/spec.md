# aivrelon-174: IDE / AI mode switch

Problem (section 1 of the AI-mode ideas of 2027-01-02): a feature made with the AI lives in a separate window (Tools →
Issue to Pull Request) beside the editor; there is no screen where the work is only with the AI, reachable in one step,
over the same project. Since aivrelon-173 a task can start from a plain message, with questions, decisions, one
requirements document and its dialog, so such a screen has real data to show.

What changes:

- R1. The switch. The top bar gets **IDE | AI**; View → AI Mode (Shortcut+Shift+A) switches too. IDE mode is today's
  layout. AI mode puts the AI screen in place of the left panel, the editor with the assistant and the console; the
  top bar stays. The editor is only set aside, so switching back finds the open files, the file in front and its
  cursor as they were; the AI screen keeps the chosen task, the chosen change, the tab and what was typed.
- R2. Top: the task's title, the process (the built-in one: explore → propose → apply → archive), and its stages, each
  with a colour and a word: Done, Running, Needs your decision, Failed, Not started.
- R3. Left: the project's tasks, active first, then finished (archived), and **New task**, which takes a message and
  starts a local task (aivrelon-173).
- R4. Centre: the dialog of the task, the open questions with their options and an answer field, what waits for the
  person (Approve or Accept requirements, Redo, Publish, Run checks, Finish without publishing, which asks first), a
  field for a message or remarks ("Ask the AI to fix"), and the progress (the last entries of the journal; Stop).
- R5. Right, four tabs of real data only: **Requirements** (`specs/<branch>/requirements.md` of the working copy and the
  decisions), **Changes** (the files of the working copy that differ from where the task began, the task's files apart
  from others; a file shows its diff; **Open in IDE** goes to IDE mode at the first changed line, opening the working
  copy as the project when it is not the one open), **Checks** (Allow tests, the words of apply's last check, and the
  Feature Passport state of each criterion of the task), **Preview** (says plainly that aivrelon has no preview of the
  running app yet, with Open working copy to run it there). What is not known is called unknown.
- R6. One list of tasks over a project and its working copies: the AI screen of a linked Git worktree reads the tasks
  of its main checkout, so after Open in IDE the same task is there.

How we check: `TaskChangesTest` (new: changed, added, deleted and stray files of a working copy; a file's diff and its
first changed line), `AiScreenTest` (new, on `UiSuite` with a stand-in AI: the readiness scenario of the ideas file —
new task, a question answered, requirements accepted, changes and their diff, a failing check, "Ask the AI to fix", a
passing run, the commit, Finish — and the tabs' unknowns), `AppAiModeTest` (new, on `AppSuite`: the button and the
shortcut switch; open files, the cursor and the chosen task survive switching). `scripts/check.sh --all`.
