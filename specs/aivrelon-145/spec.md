# aivrelon-145: A real plugin catalog and package delivery (R5)

Problem: the catalog in Settings → Plugins → Catalog is empty (`catalog.json` is `[]`). A plugin can only come as a file,
a folder or a whole GitHub repository whose `plugin.json` names that repository (`PluginRepositories`, `PluginSource`,
`PluginCatalog`). The examples in `examples/plugins/` live in subfolders of this repository, so the catalog cannot offer
them. There are no versions in the catalog, no "update available", and nothing checks a download against what the
catalog promised. R2 (a light base with downloadable packs) needs a delivery format at the same time.

What changes:

1. **A package format** in its own file (for example `src/forge/Packages.scala`), general enough for plugins now and for
   the packs of R2 later: one zip archive with a small manifest (kind, id, version, the aivrelon plugin API range it
   needs, systems, size) and its SHA-256 published beside it. Reading a package checks the digest, the size limits and
   the paths (no file outside the target, no links), as `PluginRepositories.unpack` does today. Described in
   `docs/plugins/packages.md`.
2. **The catalog file** (`catalog.json` at the root, still read from `main` through `PluginCatalog.address` with the
   saved copy when offline) gains per entry: version, where the package is (a release asset URL of this repository, or
   a repository and ref as today, or a subfolder of this repository), its SHA-256, the API version it needs, systems,
   whether it asks for full access, and what it needs on the computer (Python 3, Node.js...). Old entries with only
   `id, name, repository, ref` still read.
3. **Publishing**: a script under `scripts/` (and a step in `.github/workflows/rolling.yml` if needed) packs every
   example of `examples/plugins/` into a package, writes its digest, and regenerates `catalog.json` from their
   `plugin.json` files, so `catalog.json` is never edited by hand and is never out of date with the examples. A test
   fails when `catalog.json` differs from what the script would write. The catalog is filled with all seven examples.
4. **Check before install**: the digest matches the catalog, the manifest passes `PluginCheck`, the API version fits
   `aivrelon.plugin.Api` (major equal, minor not newer), the system fits. Before anything is written the window shows
   what the plugin may do (full access, programs it runs, what it needs) and asks. A failed check says why and installs
   nothing.
5. **Versions and updates**: the catalog marks what is installed and what has a newer version; an installed plugin can
   be updated from the catalog (and all at once). An update that fails leaves the old version working.

How we check: tests in `test/src/forge/` for the package reader (good package, wrong digest, path outside, too large,
link), the catalog parser (new and old entries), the API and system checks, the "update available" decision, and the
generated `catalog.json` being up to date; a window test on `AppSuite` that the catalog shows the examples from a saved
copy without the network. `scripts/check.sh` for these, `scripts/check.sh --all` before the PR, `scripts/format.sh`.
No test uses the network.

Not in this task: the packs of R2 themselves (that session reuses the format); signing with a private key (a key must
never be committed; the digest in the catalog on `main` is the trust root).
