# aivrelon-146: Checks on real projects (R6)

Problem: item R6 of `docs/roadmap.md`. Parts of aivrelon were tested only on what the tests write: the vulnerability
plugin never met a real Maven, Gradle, Go or Cargo project, self-update never met a real release, and the look of what
aivrelon-137 changed was never looked at. Two Codex remarks on PR 9 and Dependabot alert 1 are still open.

What changes:

1. The vulnerability plugin is run on small public projects of each build system (cloned outside the repository); what
   breaks is fixed and becomes a fixture made of a minimal manifest written here (no third-party files).
2. `Python.changedPyproject` puts a forced version into the runtime table chosen by its name (`[project] dependencies`,
   `[tool.poetry.dependencies]`), never into `[project.optional-dependencies]` or a Poetry group that comes first.
3. `Python.apply` refreshes `poetry.lock` / `uv.lock` after it changed `pyproject.toml`; both are in `files()`, so undo
   puts them back.
4. `pytest` in `examples/angular-python-tasks/backend/requirements.txt` is raised to a version without the alert.
5. Self-update is checked against the real latest rolling release (read-only: metadata and version compare).
6. The pictures that `ShowcaseShotsTest` makes of Go to Line, the Find bar and the rail are looked at; what is wrong is fixed.
7. The plugin's version is raised and `catalog.json` regenerated.

Tests: `VulnerabilityPluginTest` (harness `test/plugin-harness/VulnerabilitiesCheck.java.txt`) for 1–3, the self-update
suite for 5, `ShowcaseShotsTest` for 6, `PluginPublishTest` for 7; `scripts/check.sh --all` before the PR.
