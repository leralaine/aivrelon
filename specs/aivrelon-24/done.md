# aivrelon-24: what was done

Everything from spec.md except what is listed in the "Not checked" section.

- The `source` block in `plugin.json`: `PluginFormat.source` (a new field kind `Single`), parsing in `PluginManifest.parse` and `sourceOf`. Model and addresses: `src/forge/PluginSource.scala`. The `catalog.json` catalogue is read by the same file.
- Getting the code: `src/forge/PluginRepositories.scala`. A GitHub archive (without the top folder, paths outside the folder are rejected, limit 200 MB and 5000 files), git (`clone --depth 1 --branch`; for a commit hash a clone and `checkout`; without git an understandable message). The commit GitHub chose for a tag is requested through the API; if the API did not answer, the commit in `.source.json` is empty.
- Building: `build: none` builds nothing; `build: javac` always builds `src/` anew through `PluginBuild.build` with `-proc:none`, even if the repository has a ready jar. Build scripts from the repository are not run.
- Checks: the repository address in `plugin.json` must match what the user typed; the platform (`platforms`) is checked before building.
- Installation and update: `src/forge/PluginPage.scala`. The buttons "From GitHub…", "Catalog…" and "Update" on the card of a plugin from a repository. Then everything as before: `prepare`, the permissions window, `install`. "Update" installs nothing if the version and commit match.
- Catalogue: `catalog.json` in the root of the main repository (an empty list for now). Without network the saved copy is shown with a note.
- Tests: `test/src/forge/PluginSourceTest.scala` (27 tests): parsing and errors of the `source` block, archive address, platforms, `.source.json`, catalogue, repository match, `javac` and `none` builds, compile failure with file and line, a build script is not run, archive unpacking and protection from paths outside.

## Not checked

- Installation from a real repository on GitHub and from git: the network was not used in this session; tests do not go to the internet.
- The "Plugins" window in a running IDE: buttons and dialogs were not opened.
- A check by hand on Linux and Windows: not done.
- There are no repositories yet for several plugins of `catalog.json`, so the catalogue is empty.
- The git output is read whole before waiting for the end: very large output or a hung git may delay the installation (the timeout is only on waiting for the process).
