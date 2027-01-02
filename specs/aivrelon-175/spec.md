# aivrelon-175: Specifications for AI-first features: processes and an agent swarm

Problem: the next features of aivrelon go towards work with AI, but only the local task and the IDE / AI switch are
specified (and being built in their own task). The review's remaining P0 gaps, the choice of process (SDD formats), the
arena and a swarm of agents have no specification. The person also wants aivrelon to be developed inside aivrelon,
without the Claude app or the Codex app.

What changes: `roadmap.md` in this folder, one specification per feature (F0–F11) with requirements in the `Specs`
form, checks and dependencies, and their order. No code.

How we check: every feature names its test; links are checked by hand; `scripts/check.sh` is not needed (no Scala
changes), `scripts/format.sh --test` stays clean.
