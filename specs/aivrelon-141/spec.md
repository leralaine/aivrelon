# aivrelon-141: Roadmap for the next stage: agents, light base, cleanup

Problem: everything in `docs/roadmap.md` and the Prism plan is merged, so the roadmap no longer says what comes next, and
`specs/README.md` and the roadmap still call merged work "not merged" or open.

What changes: a new top section of `docs/roadmap.md` with items R1 – R8, written from the owner's answers on 30.12.2026
(AI-agent IDE; architecture cleanup first; a light base with packs chosen at the first start; an issue-to-PR pipeline
with per-stage approvals; plugin catalog; import from IntelliJ and VS Code; errors at once; speed; real-project checks).
The old roadmap stays below as history, with A-06 and Q-01 marked done. Tasks 128 – 140 are marked Merged. No code.

How we check: documents only. `scripts/format.sh --test` stays clean; every merged status was checked with
`git merge-base --is-ancestor <branch> origin/main`.
