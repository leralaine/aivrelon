# aivrelon-152: done

Second branch of R2, on top of aivrelon-144.

## What changed

- `ContentPacks`: the packs of aivrelon's own code.
  - Kotlin code: the Kotlin compiler with its libraries, and ktfmt as `ktfmt.jar`.
  - Java formatting: google-java-format with Guava.
  - Each names its libraries by jar name, the version the base fits, and its glue package.
- The glue moved into `forge.packs.kotlinpack` (`KotlinLazy`, `KotlinParser`, new `KotlinGlue`) and
  `forge.packs.javapack` (new `JavaGlue`, the google-java-format part of `Reformat`).
- `PackLoader` and `GlueLoader`: the base reaches the glue only through `KotlinPackCode` and `JavaPackCode`.
  - A build from the sources uses the class path.
  - An installed pack gets a loader of its jars plus the glue classes read from the base jar.
  - Without the pack, `Analyzer` keeps the simpler check of Kotlin, and Reformat Code names the pack it needs.
  - `Ktfmt` takes its jar from the resources or from the pack.
- `BaseSplit` (`forge.Main --split-base`): `build-mac.sh`, `build-linux.sh` and `build.cmd` assemble the whole jar, then
  leave out every entry that only a pack's jars hold, ktfmt, and the folders that end up empty.
- scala-cli is no longer copied into the Mac app. `scalaCliPath` also finds the Scala pack's scala-cli on the path of
  the tools.
- Packs are packages of the kind `pack`:
  - `scripts/catalog.sh` makes them from the jars of the class path and writes `packs.json`, keeping older versions;
  - it refuses to write when a pack changed under the same version;
  - `rolling.yml` fetches ktfmt first and uploads the packs to the release "plugins".
  - Kept in `packs.json`, not `catalog.json`, so that aivrelon before packages never lists them as plugins.
- `Toolchain.kotlinCode` and `javaFormat`, tools of the Kotlin and Java packs. They always come into aivrelon's folder
  from `packs.json`:
  - the digest is checked;
  - the package is read by `Packages.read`, at most 100 files and 400 MB;
  - its kind, id and version must be the ones promised;
  - only the version the base fits counts as found.
- Those who set aivrelon up before packs existed see the packs window once (`packs.offered`).
- Docs: `docs/plugins/packages.md` (Packs of aivrelon's code), `docs/guide.md`.

## Checks

- `scripts/check.sh ContentPacksTest ToolchainTest ToolInstallTest PacksTest ArchivesTest PluginPublishTest ReformatTest
  SettingsTest AppPackWindowTest`: green. `ContentPacksTest` has 11 tests, among them:
  - the Kotlin and the Java glue run from the pack's jars on a parent loader that hides the libraries;
  - a whole install from a fake network.
- `scripts/check.sh --all` on macOS: exit 0, 162 suites, 12 skipped, 249 s.
- `scripts/format.sh --test`: exit 0.
- By hand on this Mac, with no app built or installed:
  - a whole jar was assembled from the class path and split: base 27 MB of 156 MB, no Kotlin, Guava or ktfmt left;
  - `--check-plugin` runs on the base;
  - `--cli examples/spring-hibernate-kotlin problems` gives 25 lines with the whole jar, the simpler result without the
    pack, and the same 25 lines on the base with the Kotlin pack unpacked into a temporary tool folder.

## Not checked

- `build-mac.sh`, `build-linux.sh` and `build.cmd` were not run: they replace the app. The split they call is the one
  checked by hand above. The extra `scala-cli compile --print-class-path --server=false` may compile once more in a
  build.
- The packages are not published yet. They are uploaded by `rolling.yml` after the merge, so until then the pack tools
  answer that `packs.json` has no such pack.
- The digest of the packs on Linux (CI) is expected to match this Mac, since the jars come from Maven and the package is
  stored. `git diff --exit-code packs.json` in `rolling.yml` would show a difference.
- The AOT training (`--train`) runs on the base; it opens a Java file and needs neither pack. Not run here.

## Review (Codex, P2, fixed)

- Windows does not delete a jar that a class loader keeps open, and removing a pack after its code had run left files
  behind while the window said "removed". `PackLoader` now keeps the loader of each pack. `PackLoader.release(id)`
  closes it, and ktfmt's loader too, before `ToolFolder.remove` and before `ToolInstall` replaces a tool's folder.
  `ToolFolder.remove` answers "removed" only when the folder is gone. A loader is also closed when the pack's folder
  changes. Checked by `ContentPacksTest` (remove after install; ktfmt loads again after release). The Windows case
  itself was not checked on Windows.
