# aivrelon-136: what else goes into this release

Asked on 29.12.2026: everything that was left goes in before the merge, because the next long-term release is far away.
Marked here when it is done and checked.

## The speed plan
- [ ] tree-sitter for highlighting, folds, outline, names and imports
- [ ] An own text model (rope) behind the editor
- [ ] A native image (GraalVM)
- [ ] Kotlin files parsed in parallel
- [ ] Plugins read at start beside the window

## New features
- [ ] The new design on every screen
- [ ] The task queue shown in the window
- [ ] Battle: an assistant may read more files and repair its answer
- [ ] Workflows: steps drawn with the mouse, steps for agents
- [ ] Feature Passport: history of the assistant's decisions, a mark of drift inside one file
- [ ] Architecture rules: public API changes, blocking calls in reactive chains, new dependencies, marks in the diff
- [ ] Live backend map checked with a real program

## The plan for the code (docs/architecture-plan.md)
- [ ] 0.2 the remaining unused-code warnings  - [ ] 0.3 one formatter  - [ ] 0.4 repository hygiene
- [ ] 0.1 a fast test job apart from packaging
- [ ] 1.1 one way to run background work  - [ ] 1.2 one way to start programs  - [ ] 1.3 no dropped errors
- [ ] 1.4 typed settings
- [ ] 2.1 components instead of mixins  - [ ] 2.2 packages with one direction  - [ ] 2.3 one contract per language
- [ ] 2.4 one contract for AI providers
- [ ] 3.1 plugins off the window thread  - [ ] 3.2 a versioned plugin API  - [ ] 3.3 the two open security remarks

## The older list (docs/roadmap.md)
- [ ] MySQL; PostgreSQL and a running Docker checked
- [ ] Compiler hints for Scala
- [ ] The vulnerability plugin: pyproject.toml, yarn and pnpm lock files, .NET
