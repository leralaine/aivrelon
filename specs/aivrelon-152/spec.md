# aivrelon-152: Base without pack contents (R2)

Second branch of R2, on top of aivrelon-144 (packs and the first-start window).

Problem: the Mac app is 467 MB. `aivrelon.jar` alone is 162 MB, and most of it is the Kotlin compiler, ktfmt and
google-java-format, which only Kotlin and Java work needs. The app also carries scala-cli (123 MB), which only the
Scala pack needs. A person who chose "Editor only" still downloads all of it.

What changes:

- `ContentPacks`: the packs of aivrelon's own code. Kotlin code (the Kotlin compiler and ktfmt) and Java formatting
  (google-java-format). Each lists its libraries by jar name, the version the base fits, and the package of its glue.
- The glue moves to `forge.packs.kotlinpack` (`KotlinLazy`, `KotlinParser`, `KotlinGlue`) and
  `forge.packs.javapack` (`JavaGlue`). The rest of the code reaches it only through `KotlinPackCode` / `JavaPackCode`
  and `PackLoader`:
  - a build from the sources finds it on the class path;
  - an installed pack gets a `GlueLoader`: the pack's jars, plus the glue classes taken from the base jar;
  - otherwise nothing, and the simpler check or the message "needs the … pack" is left.
- `BaseSplit` (`forge.Main --split-base`): the build scripts assemble the whole jar, then leave out everything only
  a pack's jars hold, and ktfmt. `build-mac.sh` no longer copies scala-cli into the app; `scalaCliPath` also finds the
  Scala pack's scala-cli.
- Packs are packages of the kind `pack` (the R5 format). `scripts/catalog.sh` makes them from the jars of the class path
  and lists them in `packs.json` on main, older versions included. `rolling.yml` fetches ktfmt and uploads them to the
  release "plugins". The guard stops the script when a pack changes under the same version.
- `Toolchain.kotlinCode` / `javaFormat`: tools of the Kotlin and Java packs. They always come into aivrelon's folder,
  from packs.json, with the digest checked and the package read by `Packages.read`. Only the version the base fits
  counts.
- Those who set aivrelon up before packs existed are shown the packs window once.

How we check:

- `ContentPacksTest`:
  - every jar of the class path is of the base, of a pack or of the tests;
  - packs.json is up to date, and the guard works;
  - the split keeps exactly the right entries;
  - the Kotlin glue and the Java glue run from the pack's jars on a parent that hides the libraries;
  - the recipe reads packs.json;
  - a whole install from a fake network, and a package that claims another pack is refused;
  - nothing outside `forge.packs` names the libraries or the glue.
- `PacksTest`, `ToolchainTest`, `ReformatTest`, `KotlinParserTest`, `KotlinLazySpec`; `scripts/check.sh --all`.
- By hand, once: a whole jar is assembled from the class path, split, and `--cli problems` runs on the Kotlin example
  with the whole jar, with the base alone, and with the base plus the unpacked Kotlin pack.
