# Changes by meaning: requirements

Copied from roadmap F7 (`specs/aivrelon-175/roadmap.md`), with the details this task decided.

## R-7.1 A proposal is split into groups by meaning, each with its files and hunks
- AC-7.1.1 A group can be accepted, rejected, or remarked on a line. Dependencies between groups are shown before a
  partial accept.
- AC-7.1.2 The AI names the groups and what they need; without names the hunks are grouped by the kind of file, and
  a dependency is also found when one group uses a name that another brings.

## R-7.2 A hand edit is never lost
- AC-7.2.1 A file edited by hand while the AI prepared a proposal is a conflict. The hand edit stays, and the part
  that touches it is prepared again.
- AC-7.2.2 A hand edit made after the proposal was saved is treated the same way when the proposal is shown or
  accepted.

## R-7.3 Checks run on what was accepted
- AC-7.3.1 After a partial accept, the checks and the commit take exactly the accepted set.
