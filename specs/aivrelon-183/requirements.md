# Requirements: swarm, one feature split between many agents (F10)

Copied from `specs/aivrelon-175/roadmap.md` (F10) and numbered for `Specs`: R-1 to R-5 are F10's R-10.1 to R-10.5, and
AC-N.M is AC-10.N.M.

## R-1 The coordinator splits a feature by its tasks and criteria into a graph of subtasks

- AC-1.1 A subtask names its criteria, the files it may change, and what it needs from others. Two subtasks that may
  change the same file are not run at once.
- AC-1.2 With fewer than two independent subtasks, the swarm is not offered, and one agent does the task.

## R-2 Each worker has a role and a working copy of its own

- AC-2.1 There are five roles: explorer (reads, writes facts), implementer, test writer, reviewer and fixer. A role
  limits the tools: an explorer never writes code, and a reviewer never changes files.
- AC-2.2 Workers run through `Threads` and `Processes`, each in its own copy, under the scope of the task's checks.

## R-3 Workers share one board, the task store, not each other's dialogs

- AC-3.1 Facts with their source, decisions of the person, and the state of each subtask are on the board. A worker
  reads the board, not the others' dialogs.

## R-4 The swarm has a supply: at most N workers at once, a token budget and a time budget

- AC-4.1 Reaching the supply stops new workers, lets running ones finish, and shows the remaining subtasks.
- AC-4.2 The swarm view shows each subtask's state, role, cost so far, and the criterion it serves; it is a component
  the AI screen can place.

## R-5 The parts come together, then are checked as one

- AC-5.1 Finished subtasks are merged into one integration branch of the task. A conflict stops that merge and goes to
  a fixer or to the person. The checks and the Passport run on the integration branch.
- AC-5.2 The person approves once, on the whole, with every part listed. Publishing stays a separate step.
