# aivrelon-175: done

What changed:

- `specs/aivrelon-175/roadmap.md`: twelve feature specifications for the work with AI, each with its problem,
  requirements (`R-N`, `AC-N.M`, the form `Specs` reads), its check and what it needs first, and their order:
  - F0 aivrelon developed inside aivrelon (the goal; a table of each step of today's work and what is missing);
  - F1 locked criteria and F2 the scope of a run (the review's P0 gaps no task has closed), F3 project recipes;
  - F4 process and level of control, F5 one source of requirements with adapters (OpenSpec first, then Spec Kit and
    Kiro), F6 the context of every answer, F7 changes by meaning, F8 limits of fixing and a second opinion;
  - F9 the arena with a judge, as run by hand on 2027-01-02;
  - F10 a swarm of agents (coordinator, workers with roles in their own copies, a shared board, a supply budget, one
    integration branch and one approval), F11 the return of the agents (cost and outcome per agent, three counts that
    must stay at zero);
  - the pilot scenarios of the review.
- The local task and the IDE / AI switch are listed as being built in their own task, not specified again.

Checks:

- Seven external links answer 200 (`curl -L`).
- No personal data or user paths in the folder.
- No Scala changed, so `scripts/check.sh` was not run.

Not checked:

- The descriptions of Spec Kit, OpenSpec, Kiro and BMad come from their documentation and write-ups as of 2027-01-02;
  command names change between versions, so F5 should check them again when it starts.
- Whether the macOS sandbox profile and a Linux namespace sandbox are usable from aivrelon (F2) was not tried.
