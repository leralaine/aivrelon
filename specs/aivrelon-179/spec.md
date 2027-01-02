# aivrelon-179: Changes by meaning: accept a group, reject another

Roadmap F7 (`specs/aivrelon-175/roadmap.md` of branch `aivrelon-175`); the criteria are in `requirements.md`.

Problem: `ChangeSets` applies a proposal of the AI as one piece. A feature has parts ("search by synonyms", "showing
the result", "the checks") that the person wants to accept apart. A file edited by hand while the AI prepared its
answer is either refused as a whole or, when the proposal is made after the edit, overwritten on apply.

What changes:

- `LineDiff`: a line diff (Myers) into hunks, and moving hunks over other edits, with touching edits as conflicts.
- `ChangeGroups`: a proposal keeps the text each file was written against and its hunks, split into groups by meaning
  (named by the AI as `groups` in its answer, otherwise by kind: code by folder, tests, documents, specifications,
  build). Each group has its files and hunks, the groups it needs (named by the AI, or found: a name that one group
  brings and another uses) and remarks on lines. A group is accepted, rejected, or remarked on a line. Accepting some
  groups writes exactly their hunks through `ChangeSets` (journal, Undo) and keeps the rest proposed; a missing
  dependency is told first and stops the accept unless the person goes on. A file that differs from the text the AI
  saw is a conflict: hunks apart from the hand edit move over it, hunks that touch it leave the group, the group is
  marked to be prepared again, and the hand edit is never written over. "Prepare again" asks the AI for that group
  only, with the current text, the conflict and the remarks. Checks of an accepted set choose tests by the accepted
  files only; its commit takes the accepted hunks onto `HEAD` in a separate index, so that neither other staged
  files nor hand edits of the same files go in.
- `ChangeGroupsView`: a reusable view (groups, their marks, the diff of one group with line numbers, remark, prepare
  again, apply decisions, run checks, commit) for the Proposals window now and the Changes tab of the AI screen.
- Agents write `groups` in their answer (`Battle.prompt`); a workflow step proposes against the texts it showed the AI
  and prepares a conflicting group again at once; `propose` of the command line and MCP takes `groups` and `base`.

How we check: `ChangeGroupsTest` (two groups, one accepted, the file of the other unchanged, the checks and the commit
see only the first; a hand edit during a proposal keeps its text and the touching part is prepared again; dependencies
and remarks), `LineDiffTest`, `ChangeGroupsViewTest` on `AppSuite`; `scripts/check.sh ChangeGroups LineDiff ChangeSets
ProposalPassportWindow Battle Workflow`, then `scripts/check.sh --all`.
