# aivrelon-146: done

Everything in [spec.md](spec.md) is done.

## 1. The vulnerability plugin on real projects

Cloned outside the repository and run through the plugin's own `Engine` (check, plan, update, build, the search for what
broke the build, a second check): Go `gin-gonic/gin` v1.7.0 and `spf13/cobra` v1.5.0; Maven `spring-projects/spring-petclinic`
and `google/gson` (multi-module); Gradle `JakeWharton/picnic` (Kotlin Multiplatform, version catalog) and a small Spring
Boot 4.0.0 build written for this check (catalog with `version.ref`, plain-string libraries, `[plugins]`); Cargo
`sharkdp/hexyl` v0.9.0 and `sharkdp/fd` v8.2.1; a uv and a Poetry project written for this check. Real tools: Go 1.27,
Maven 3.9/3.10 (wrappers), Gradle 9.9, cargo 1.101, uv 0.14, Poetry 2.5. What broke, each now with a test in
`test/plugin-harness/VulnerabilitiesCheck.java.txt` (fixtures are minimal manifests written here, shaped after what was seen):

- Go, gin: the update failed. `go get` of all repaired versions at once is refused when one needs another higher
  (`x/net@v0.64.0 requires x/crypto@v0.60.0`). Direct modules are raised together, then each module that others bring
  alone and only while the chosen version is still below the repaired one.
- Go: OSV repairs `x/crypto` in a pseudo-version (`0.58.1-0.2026…`), which the plugin ranked above `0.58.1`. Go, npm and
  Cargo versions are now compared as semantic versions (`Versions.compare(ecosystem, …)`).
- Go: after the update `go mod tidy` removes what nothing builds, but `go list -m all` still lists it, so every check
  offered the same update again. Modules that `go mod why -m` says are not needed (all systems, tests included) are
  left out, as govulncheck does.
- All: a hole kept by OSV under two records (GO- and GHSA-) was named twice.
- Maven, petclinic: the Spring Boot parent, which decides the starters' versions, was not in the plan; the starters were
  only "skipped". The parent from a repository is now a direct library; the project's own modules are not libraries.
- Maven, petclinic: the plugin raised the parent to 4.2.1 (which brings Tomcat 11.0.30) and forced Tomcat 11.0.29 in
  `dependencyManagement`, a downgrade. Where the tree follows the build files (Maven, Gradle) it is read again after the
  direct changes, and a library is forced only while some version of it is still below the repaired one.
- Maven, gson: OSV names only `-android` Guava versions; a `-jre` user was offered `33.7.2-android`. The repaired
  version keeps the flavour in use. A library that is direct somewhere is never forced below the written version, one
  forced library takes the highest repair of all its versions, and a forced version goes into the root's
  `dependencyManagement` even when one module writes it (a module's version does not reach the others).
- Gradle, picnic: Kotlin Multiplatform has no `runtimeClasspath` (`jvmRuntimeClasspath`, `jsRuntimeClasspath`), so the
  check failed. The plugin reads every runtime classpath from one `dependencies` report per project.
- Gradle, Spring Boot: constraint lines `(c)` of `productionRuntimeClasspath` made all 54 libraries direct.
- Gradle: catalog libraries written as one text (`jackson = "g:a:2.13.0"`) and plugin versions (`id(…) version "…"`,
  `[plugins]` of the catalog) were not read or written. Plugins are now direct libraries (their marker artifact); the
  Plugin Portal is asked when Maven Central does not have one.
- Cargo, hexyl: `[dependencies.clap]` tables with `version = "2"` were neither read nor written; with two locked versions
  of one crate (`ansi_term` 0.11 and 0.12) both counted as direct. The direct ones now come from the project's own entry
  in `Cargo.lock`.
- Python, uv and Poetry: see 2.

Seen working after the fixes: gin updated, built (`go build`, `go vet`) and the second check is clean; petclinic moves
only the parent and builds; the Gradle build moves the catalog, the plugins and a plain-string library and builds, and
the second check is clean; hexyl updates everything and names `clap` 2→4 and `thiserror` 1→2 as what broke the build;
the uv project with `requires-python >=3.10` refreshes `uv.lock` and its second check is clean.

## 2. Codex on PR 9

- `Python.changedPyproject` puts forced versions into `[project] dependencies` or `[tool.poetry.dependencies]`, chosen by
  name; never into `[project.optional-dependencies]` or a Poetry group that comes first. With no runtime table the
  version is reported as not written.
- `poetry.lock` and `uv.lock` are in `files()`, so undo puts them back, and `poetry lock` / `uv lock` is the first step of
  the build. It is a build step rather than a part of writing because of what the real tools showed: the newest
  `requests` needs Python 3.10, a project that allows 3.9 cannot lock it, while pip on Python 3.15 installed it without a
  word. Now the build fails and the search names the culprit.

## 2a. Codex on PR 23

- The first version of this change dropped the forced repair of a library that was also raised directly. In npm and
  yarn a raised direct `a` does not move the copy that `consumer` brings (seen with real npm 11: `optimist` 0.6.1 keeps
  its own `minimist` 0.0.10 beside a direct `minimist` 1.2.8). The copy is forced again, to at least the direct version;
  only the tree read again after the direct changes (Maven, Gradle) may drop it.
- npm refuses an override of a library the project names itself unless the specs are the same (`EOVERRIDE`, seen with
  real npm). For such a library the override is `"$name"`, the project's own spec; real npm then takes 1.2.8 for the
  nested copy. Yarn `resolutions` and pnpm keep the version itself.
- Tests: Codex's case (direct `a@2.0.0`, `consumer@3.0.0` bringing `a@1.0.0`, repaired and newest 3.0.0) for yarn and
  npm, from the plan to `package.json`; a raised direct library whose brought copy the re-read tree shows repaired.
  Putting the old skip back, or writing the version instead of `"$a"`, makes them fail.
- `catalog.json` was taken from `main` and written again, so the plugin stays 1.2.0 (never published).

## 3. Dependabot alert 1

`pytest==9.2.0` in `examples/angular-python-tasks/backend/requirements.txt` (CVE-2025-71176, fixed in 9.0.3; 9.2.0 has no
known hole). The example's six tests pass with it on Python 3.12.

## 4. Self-update on a real release

`UpdateRealReleaseTest` (runs only with `AIVRELON_REAL_RELEASE`) reads the real releases of GitHub without a login:
the newest rolling release is `v1.6.7-rolling` with `aivrelon-mac.dmg` (231 643 303 bytes), a SHA-256 and an address
inside the releases; it is not offered to itself; the tag `plugins` is no version; Stable takes no rolling release;
GitHub redirects the file to an https address (only the headers were read). The installed `/Applications/aivrelon.app`
says 1.6.7 (read from `Info.plist`), so it is offered nothing.

Found on the way: the merge of PR 20 is not released. Its Linux check on `main` failed in `PluginTest` ("A folder that does
not rest is not copied…"), so `rolling.yml` skipped it. The test's writer thread could start late or pause long enough
for a whole copy to pass; it now writes without a pause and the test waits for its first writes. Passed six
times here; one run failed while another suite compiled at the same time, its cause not seen. The failed run on `main`
was not started again: that would publish a release.

Not checked: downloading the image, the install script that swaps the app, the restart, Windows and Linux files, a run
with a GitHub login.

## 5. The look of aivrelon-137

`ShowcaseShotsTest` has a second test, run with `AIVRELON_LOOK=<folder>`: the find bar, Replace, Go to Line and its "past
the end" status, in Prism and Light at 1280×800 and in Prism at 1100×700, drawn by the invisible window. Seen and fixed:

- The off switches W and .* had JavaFX's own light grey (a `ToggleButton` is not a `.button`), brighter than the on one
  on dark themes.
- The bar took the colours of the side panels, while the editor is dark in every theme: in Light it was a grey band with
  faint words. It now takes the editor's colours, as the start page does.

Seen and right: the count "1 of 3", the filled Aa, the marks, the Replace row, the Go to Line prompt "Line number, 1–36",
"Line 100 does not exist, went to 36", and at 1100×700 every button of the rail with the task tools under their line.

## Checks

- `scripts/check.sh VulnerabilityPlugin`: exit 0. A reverted table choice in `Python.java` made it fail, as it should.
- `AIVRELON_REAL_RELEASE=1 scripts/check.sh UpdateRealRelease`: exit 0, 2 tests.
- `AIVRELON_LOOK=… scripts/check.sh ShowcaseShots`: exit 0; the pictures were looked at.
- `scripts/check.sh PluginTest`: exit 0 in six runs, one failure while another suite compiled beside it.
- `scripts/catalog.sh`: the plugin is 1.2.0, `catalog.json` regenerated (again after the PR 23 fix; `--check` up to date).
- After the PR 23 fix: `scripts/check.sh VulnerabilityPlugin PluginPublish` exit 0; the two mutations above fail;
  `scripts/format.sh --test` exit 0; `scripts/check.sh --all` exit 0, 157 suites (15 skipped), 244 s.
- `scripts/format.sh --test`: exit 0. `scripts/check.sh --all`: exit 0, 157 suites (15 skipped by their switches), 246 s.

Remarks, left as they are:

- The search for what broke the build tries one change at a time on top of those that built. A forced library that only
  fits the new version of a direct one is named too when that direct one broke the build (seen on uv: `urllib3` 2.8
  with the old `requests` 2.25). Its words say why.
- gson does not build with `mvn test-compile` before the update either (`test-jpms`: "module not found"); the plugin
  says so, as it should. The Gradle build of petclinic needs a Java 17 toolchain, which this computer lacks.
- Gradle projects without a wrapper on Java 25 need Gradle 9.1 or newer; the plugin gives Gradle the JDK of aivrelon
  when `JAVA_HOME` is not set. Every project tried had a new wrapper.
