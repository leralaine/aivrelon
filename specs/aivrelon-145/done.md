# aivrelon-145: done

Designed by a competition of three versions (A, B and C) built independently from the same specification; a judge
chose C and named the best parts of A and B, which were then taken into C (see "Taken from A and B" below).

- **Package format** (`src/forge/Packages.scala`, `docs/plugins/packages.md`): a zip `.aivpackage` with
  `aivpackage.json` (format, kind, id, version, api, systems, files, size) and the contents under `files/`; its SHA-256
  beside it as `<name>.sha256`. `Packages.write` stores the files uncompressed in a fixed order with a fixed time, so the
  same files give the same bytes on every computer and zlib. `Packages.read` checks the size of the archive, the digest,
  every path (inside `files/`, no `..`, no absolute path, no `\` or `:`, no name twice also in other case), links and
  encryption (read from the central directory itself), the number of files and the bytes (stops at the first byte more
  than the manifest says), and leaves nothing behind when it fails. `PackageLimits` lets the packs of R2 have more.
  `ApiVersion` is the API a package needs: the major equal, the minor not newer than `aivrelon.plugin.Api`.
- **Catalog file** (`PluginSource.scala`): `CatalogEntry` has a version, `CatalogOrigin.Package(url, sha256, size)` or
  `Repository(repository, ref)`, API, systems, access (`simple`/`script`/`full`), permissions, `runs` (programs its
  commands start) and `needs` (Python 3, Node.js, git...). Old entries with `id, name, repository, ref` still read. An
  entry this version cannot read is left out and counted instead of hiding the whole list; another `kind` (packs) is
  left out quietly; an id twice is left out. `PluginCatalog.state` decides Available / Installed / UpdateAvailable /
  Unfit (API or system), `unfit` and `newer` (versions as numbers).
- **Publishing** (`PluginPublish.scala`, `scripts/catalog.sh`, `--write-catalog` in `Main`): checks every folder of
  `examples/plugins` (plugin.json, folder name = id), packs it, names the package `<id>-<version>-<12 hex of the
  digest>.aivpackage` and writes `catalog.json` with all seven examples. The API an example needs follows from what it
  uses (background thread 1.6, `saveAll`/`filesChanged` 1.4, source block 1.3, languages of 1.2, snippet fields 1.1).
  `rolling.yml` has two jobs: `packages` (read-only token, no credentials kept by checkout) runs the script, fails when
  `catalog.json` is out of date and hands the packages on as a workflow artifact; `upload-packages` (only
  `contents: write`, builds nothing) uploads those not yet in the prerelease `plugins` (`--latest=false`; the updater
  ignores tags that are not `v...`).
  `.gitattributes`: `examples/plugins/** -text` and `catalog.json eol=lf`, so a Windows checkout packs the same bytes.
- **Check before install** (`PluginDelivery.scala`, `PluginCheck.manifest`): API and system before the download; the
  download no larger than the catalog says; the package read with the catalog's digest; kind, id, version, API and
  system of `aivpackage.json`; plugin.json through `PluginCheck.manifest` (the part that runs nothing); and the plugin
  asks for no more than the entry showed (access, permissions, programs, needs). Records a package brings and the jar
  of a plugin with sources are deleted (`PluginDelivery.clean`), so full access is always built from its sources;
  aivrelon writes `.source.json` with the method `catalog`, the address, the version and the SHA-256.
- **Window** (`PluginPage.scala`): the catalog shows version, kind, needs and size, marks installed versions, offers
  Install, Update and Update all. Before a package is downloaded the user sees what the plugin may do, the programs it
  runs, what it needs and the warning for scripts and full access. Update all asks once and shows in full what each
  plugin may do when it asks for more than before: permissions or access beyond the user's answer, other programs to
  run or other needs than the installed version, or no installed manifest (`PluginPage.asksMore`); a failure names the
  plugin and keeps its old version. A plugin installed from the catalog has an
  Update button on its card. An update keeps a switched-off plugin off. Install file… also takes an `.aivpackage`
  (checked against a `.sha256` beside it when there is one, and refused for another system). One install or update from
  the catalog runs at a time (`busy`): it is taken before the catalog is read for a card's Update, before the question,
  and given back exactly once on every way out.
- `CatalogNetwork` lets tests give the catalog, the packages and repository archives; no test uses the network.

## Taken from A and B

1. A built jar is never used: publishing leaves the jar of a plugin with sources out (A `pack`, B `leave`), and
   `PluginDelivery.clean` deletes it after the download (fixed zip times would have made `PluginBuild.update` keep it).
2. B `unchangedVersions`: changed files under an unchanged version stop `scripts/catalog.sh` (write mode refuses).
3. A: package addresses only under `PluginCatalog.packages`, no `..`, `?`, `#`, in the parser and in the download.
4. Only files Git tracks are packed (`git ls-files -s` through `Processes`, with Git's executable bit); A's
   `skipped` names (`__pycache__`, `.venv`, `node_modules`, `Thumbs.db`), `.idea` and both record files never are.
5. B `known` / A `savedCatalog`: a card says "Update to X" from the saved catalog, without the network.
6. B `Delivery.Folder`: an entry may name a folder of a repository (`repository`, `ref`, `path`); it goes through the
   same `beyond` check and record cleaning.
7. Links from host 19 (macOS) as well as 3 (B), and special files refused (A).
8. Install, Update, Update all and the card's update wait while one runs (`busy`, bound to the buttons).
9. Every generated entry carries `"repository": "https://github.com/leralaine/aivrelon"` and
   `"ref": "newer-aivrelon-needed.lock"`, so released versions list the plugins and fail at Install with a 404; the
   parser still prefers `package`.
10. A's second window case: a later version updates through Update all, a damaged one changes nothing.
11. One record file: `.package.json` folded into `.source.json` (method `catalog`, `sha256`), as A does.
12. Executable bits for R2: `aivpackage.json` lists `executable` (only when there are some, so plugin packages keep
    their bytes) and unpacking sets them.
Not taken: A's `--clobber` and asset deletion, A's CRLF rewriting, B's kept `.source.json`, B's deletion of an
existing target folder, the strict parsers.

## Checks

- New suites: `PackagesTest` (good package, same bytes twice, wrong digest, paths outside, outside `files/`, limits and
  lying sizes, a link, a link in a folder, a name twice, no manifest, newer format, API and system),
  `PluginCatalogTest` (new and old entries, broken entries left out, packs, an id twice, API/system fit, the state of
  an entry, versions, consent text), `PluginPublishTest` (catalog.json equals what the script writes, all seven
  examples with readable packages, a package holds exactly its example, API rules, a broken example stops publishing),
  `PluginDeliveryTest` (install from a package, full access built from sources, wrong download, a package asking for
  more, unfit entry not downloaded, update and failed updates leave the old version on, a record inside a package not
  believed, a chosen package file and its `.sha256`, a jar in a package replaced by a build, a folder of a repository),
  `AppCatalogTest` (the saved list without the network shows the seven examples, Install asks, installs from the
  package and the row says Installed; Update all brings 1.1.0, the card offers "Update to 1.2.0" from the saved copy
  and a damaged 1.2.0 changes nothing; a switched-off plugin stays off after an update; an update whose install fails
  after the old version was stopped leaves the old version and its state, with no staging folders left). Also:
  `asksMore` (other programs, more needs, no answer, no installed manifest), a package file for another system. Also: URL restriction, folder entries, entries with the fields for older
  versions, `unchangedVersions`, Git-tracked packing with the executable bit, the built jar left out, links from macOS,
  special files, executable bits after unpacking, skipped names.
- `scripts/check.sh Packages PluginCatalog PluginPublish PluginDelivery PluginSource AppCatalog`: all passed.
- After the review's five fixes: `scripts/check.sh --all` `exit=0 suites_run=151 skipped=10 time=204s`, no other test run at the same time; then (after routing a card update of a repository entry back to the repository install) `scripts/check.sh Packages PluginCatalog PluginPublish PluginDelivery PluginSource AppCatalog` passed (PackagesTest 16, PluginCatalogTest 14, PluginPublishTest 8, PluginDeliveryTest 11, PluginSourceTest 28, AppCatalogTest 4); `scripts/format.sh --test` clean.
- `scripts/check.sh --all` after taking the parts of A and B: `exit=0 suites_run=151 skipped=10 time=208s`, no other test run at the same time; `scripts/check.sh Packages PluginCatalog PluginPublish PluginDelivery PluginSource AppCatalog` passed (PackagesTest 16, PluginCatalogTest 13, PluginPublishTest 8, PluginDeliveryTest 10, AppCatalogTest 2); `scripts/catalog.sh` rewrote catalog.json with the same digests (only the two fields for older versions were added)
- Before it, for version C alone: `exit=0 suites_run=151 skipped=10 time=205s`. Runs started while other worktrees ran
  their suites failed in suites that use the shared user Preferences (`ProjectTest`, `SessionMemoryTest`,
  `AiAccessTest`, `LaunchTest`, `PluginTest`, once `PluginDeliveryTest`); each passed alone and in a clean run.
- `scripts/catalog.sh --packages <folder>` wrote catalog.json and the seven packages with `.sha256` files.
- `scripts/format.sh`: done, `scripts/format.sh --test` clean.

## Not checked

- The `packages` job of `rolling.yml` has not run: it runs on `main` only. Until it has, the URLs in catalog.json lead
  nowhere and Install says the package cannot be downloaded.
- A real download from GitHub (redirect to the file server) was not tried; tests use `CatalogNetwork`.
- A folder entry downloads the archive of the whole repository (for aivrelon, tens of MB) and has no digest; the
  generated catalog uses packages only.
- `busy` has no test of its own; Install while another runs was not tried by hand.
- The split `rolling.yml` jobs have not run; `actions/download-artifact@v8` is the latest tag on GitHub today.
- Released versions with the new catalog.json were not started: that they list the plugins and fail at Install with a
  404 follows from their `validRef` and Git's rule on `.lock`, checked by a test of `validRef` only.
- The window by eye; Windows and Linux (the Linux check of the branch runs on push).
- The API needed by a script plugin is not derived from its script (1.5 added `column`); examples need 1.0 there.

Codex on PR 19 (P2, fixed): a folder entry did not check the plugin's own `source.platforms`; `PluginDelivery.fetch`
now refuses it as `PluginRepositories.finish` does (test: "a folder whose plugin.json names other systems is refused",
which fails without the fix). `scripts/check.sh PluginDelivery PluginCatalog AppCatalog Packages PluginPublish`: exit 0.
