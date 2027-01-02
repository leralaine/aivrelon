# aivrelon-179: done

Roadmap F7, changes by meaning. The criteria are in `requirements.md`.

What changed:

- `LineDiff`: a line diff (Myers, at most 2000 changed lines before it counts the middle as one hunk) into hunks that
  keep the endings of their lines; `move` puts a hunk over other edits of the same text, and an edit that shares a
  line with it or begins where it ends is a conflict; `make` refuses a hunk that does not find its old lines.
- `ChangeGroups`: a proposal keeps, beside the changes of `ChangeSets`, the text each file was written against and its
  hunks split into groups (`grouped` in the proposal's JSON, written and vouched for like the rest).
  - Groups come from the assistant (`groups` with titles, files, lines of the new text as `path:10-40`, and `needs`);
    hunks it did not name go by the kind of their file: code by folder, tests, documents, specifications, build. A
    proposal written without groups (`ChangeSets.propose`, Battle) gets them by kind when it is shown.
  - Dependencies: those the assistant named, and a group that uses a name another group brings (declares it, or makes
    the file of that name) needs it, with the names as the reason. `decide` refuses an accept that leaves out what it
    needs, or that rejects it, unless `despite`; the view shows them under the groups before the accept and asks.
  - `decide` accepts some groups and rejects others; undecided groups wait, moved over the accepted hunks. The accepted
    hunks are one entry of the `ChangeSets` journal (Undo takes them back), made only while each file is as the
    proposal says. A group in conflict, unsaved edits, or a proposal that changed since it was shown stop it.
  - A file that differs from the text of the proposal (edited by hand while the assistant answered, when `seen` says
    what it was shown, or after the proposal was saved) is found on every read: hunks apart from the edit move over it,
    hunks that touch it leave their group as `stale` and the group is marked "touches your edit: prepare again". The
    hand edit is never written over.
  - `remark` keeps a remark on a line of the group's own text with that line. `againPrompt`/`prepareAgain`/`again` ask
    the assistant for that group only, with the files as they are now, the conflict and the remarks, and put its answer
    in place of the group's hunks; hunks of other groups that the new ones touch become conflicts of those groups.
  - `checks`/`check` choose the tests by the accepted files only. `commit` puts the accepted hunks onto `HEAD` in an
    index of its own (`GIT_INDEX_FILE`, through a new `environment` of `VersionControl.execute`), commits that tree and
    moves `HEAD`; other staged files and hand edits of the same files stay out, what the person staged stays staged.
    A hunk that touches lines not committed yet refuses the commit of that file.
- `ChangeGroupsView`: the reusable view for the Changes tab of the AI screen: groups with their marks (accept, reject,
  undecided), files, needs, conflicts and remarks; the lines of the chosen group with their numbers; Accept, Reject,
  Undecided, Remark on Line…, Prepare Again, Accept All, Apply Decisions; after an accept Run Checks and Commit
  Accepted…. The place gives `Hooks` (unsaved files, confirm, ask, provider, project files, changed, decided).
- Tools → Proposed Changes shows the view under the list of proposals (the architecture marks above it, Undo Last
  Applied below).
- A workflow agent step asks for `groups` (`Battle.prompt(grouped = true)`), proposes against the texts it showed the
  assistant, and prepares a conflicting group again at once; a file it did not show and that was saved meanwhile still
  stops the answer. `propose` of the command line and of MCP take `groups` and `base`.
- `docs/guide.md`: Proposed Changes and the MCP `propose` describe groups, conflicts, checks and the commit.

Checks:

- `scripts/check.sh Workflow ChangeGroups ChangeGroupsView LineDiff ChangeSets ProposalPassportWindow Battle Mcp Cli`:
  exit 0. New: `ChangeGroupsTest` (9), `LineDiffTest` (5), `ChangeGroupsViewTest` (1), one more `WorkflowTest`.
- `scripts/check.sh --all` twice (180 suites each, under the shared lock while other sessions' runs were queued):
  one failure each, in tests this change does not touch: `AppFindTest` waiting for its project in `beforeAll`, then
  `ReportTest` "a project chooses what each rule says" (Java preferences). Each passes alone (`scripts/check.sh
  AppFind`, `scripts/check.sh Report`: exit 0). The later review fixes were checked with `scripts/check.sh
  ChangeGroups ChangeGroupsView Workflow`.

Review (Codex, PR 47):

- Prepare Again now puts the answer against the texts it sent (`snapshot`, `again(seen)`): an edit saved while the
  question was out moves under the answer or keeps the group in conflict, never reverted.
- Rejecting a group that an undecided group needs marks that group ("it needs …, which was rejected"), so it is not
  accepted later without a word. The refusal says "must be prepared again, or rejected" with the reason.
- Second round: the commit reads Git's texts with `cat-file --filters` (CRLF checkouts, attributes), moves the
  person's staged edits of an accepted file onto the new commit instead of leaving a staged reversal (files that
  cannot be moved are named, `Committed.staged`), and the view shows what is left before the Proposals window
  chooses the next proposal.
- Third round: the commit refuses while `index.lock` exists, prepares the person's index entries before `HEAD` moves
  and moves `HEAD` back when the index cannot be written; Run Checks without a file list runs every test when a folder
  of the project cannot be read, instead of leaving it out.
- Fourth round (both small, fixed without another round): a listing cut at 50000 files also runs every test; a
  workflow keeps the texts of the files as each round sent them, so the answer is put against what it last saw.

Not checked:

- The view was tested on `UiSuite` only; the aivrelon window was not opened on screen, and the Changes tab of the AI
  screen (another session) does not place it yet.
- The commit was tested in a fresh repository; signing of commits (`commit.gpgSign`) and hooks were not tried:
  `commit-tree` runs no hooks.
