# aivrelon-24: installing plugins from repositories

Asked 25.12.2026.

## What is needed

Anyone can write a plugin for aivrelon and put it into their GitHub repository. The user must install such a plugin in one action: paste the repository address or choose a plugin from the catalogue. The application finds the sources itself, builds them on the user's computer and puts the plugin into `PluginStore`.

Plugins differ: simple ones (only `plugin.json`), with a script and with Java code. Building is needed only for code.

## How we get a plugin

Two ways, the user chooses. The default is the archive.

- **Archive.** The application downloads a zip archive of the repository from GitHub (`https://github.com/<owner>/<repository>/archive/<ref>.zip`). Git is not needed.
- **Git.** The application runs `git clone --depth 1 --branch <ref>`. An installed git is needed. If ref is a commit hash, the application clones without `--branch` and switches to it. If git is not found, the application says git is needed and offers the archive.

Only `https://github.com/...` addresses are supported. Other hosts are not accepted in this version.

## The `source` block in `plugin.json`

The block is optional. A plugin without it installs as before, from a local `.aivplugin` or folder.

```json
"source": {
  "repository": "https://github.com/leralaine/aivrelon-plugin-tidy",
  "ref": "v1.2.0",
  "build": "javac",
  "platforms": ["mac", "windows", "linux"]
}
```

| Field | Required | Value |
|---|---|---|
| `repository` | yes | address of the repository on GitHub |
| `ref` | yes | tag, branch or commit hash. For a release a tag, for example `v1.2.0` |
| `build` | yes | `none` or `javac`. Other values in later versions |
| `platforms` | no | which systems the plugin supports: `mac`, `windows`, `linux`. No field means all |

An error in any field gives a message with the field name and a hint, as for other fields of `plugin.json`. The plugin is not installed then.

## Building

- `build: none` — no build needed. The files are taken as they are.
- `build: javac` — the application compiles all `.java` from `src/` with the built-in compiler (`PluginBuild.build`) and puts the result into the file named in the `jar` field. If `jar` is not given and `build` is `javac`, it is a manifest error.
- Build scripts from the repository (`build.sh`, `Makefile` and the like) are not run. In this version there is only the built-in build.
- The compiler runs with `-proc:none`: annotation processors from the repository are not executed.
- Compile errors are shown in the installation window with file and line.

## Catalogue

The catalogue is an ordinary file `catalog.json` in the root of the main repository `aivrelon-mac`. It lists the plugins we recommend and says where to get them:

```json
[
  {
    "id": "tidy-text",
    "name": "Tidy text",
    "repository": "https://github.com/leralaine/aivrelon-plugin-tidy",
    "ref": "v1.2.0",
    "description": "Removes extra spaces and blank lines."
  }
]
```

- The application reads the file at `https://raw.githubusercontent.com/leralaine/aivrelon-mac/main/catalog.json`. The read list is saved to work without network.
- The catalogue only lists. Installation still goes through `source`, and the user sees the repository address and permissions before installing.
- Plugins that are not in the catalogue install by repository address. The catalogue gives no rights, it only points.

Searching by the GitHub topic (`aivrelon-plugin`) is not part of this version.

## Installation

1. The user pastes a repository address or chooses a plugin from the catalogue, chooses archive or git.
2. The application gets `plugin.json` and checks the `api` field (it must match exactly), `platforms` and `source`.
3. The application downloads or clones the code and builds it by `build`.
4. It writes the found commit into `.source.json` in the plugin folder. It shows which code is installed.
5. It shows the repository address, version, permissions and access level. For the "Full access" level a separate confirmation naming the repository address is needed.
6. It installs the plugin through `PluginStore.install`. A new plugin is not turned on until the user confirms the permissions (as now).

Update: in the list of installed plugins the "Update" button repeats installation by `source.ref` from the new `plugin.json`. If the version did not change, the application says there are no updates.

Removal: as now, through `PluginStore.remove`.

## Limits

- Size and number of files: the same limits as for `.aivplugin` (200 MB, 5000 files).
- Links in a repository that lead outside the plugin folder are rejected.
- Native code (Swift, C++ and the like) is not built in this version. Such plugins are so far only for pure Java, scripts and data.

## How to know it is done

- **SR-01.** `plugin.json` with a `source` block is accepted. An error in any field names the field and says how to fix it.
- **SR-02.** Installation from an archive by tag: it downloads, reads `plugin.json`, shows the address and permissions, installs after confirmation.
- **SR-03.** Installation through git: the clone runs; without git the application says so and offers the archive.
- **SR-04.** `build: javac` compiles `src/` into the file of `jar`. A compile error shows file and line.
- **SR-05.** `build: none` does not start the compiler.
- **SR-06.** `.source.json` holds the found commit. "Update" installs the version of the new `ref`; if the version is the same, it says there are no updates.
- **SR-07.** The catalogue tab reads `catalog.json` from the main repository. Without network it shows the saved list and a message that the list is old.
- **SR-08.** A plugin with "Full access" is not installed without a separate confirmation naming the repository address.
- **SR-09.** A plugin whose `platforms` does not include the current system is not installed, and the application says why.
- **SR-10.** Build scripts from the repository are not run, the compiler works with `-proc:none`. Checked by a test: a `build.sh` that creates a mark file is added to the repository, and the file must not exist after installation.
- **SR-11.** Removing a plugin installed from a repository works as for others.
- **SR-12.** Tests: parsing and checking `source`, building the archive address, parsing `catalog.json`, `none` and `javac` builds in a temporary folder.
- **SR-13.** A check by hand on Mac, Windows and Linux: installing two examples (a simple plugin and a plugin with Java) from an archive and through git, update and removal. The examples are from `examples/plugins/`, moved into separate repositories.

## What we do not do in this version

- Plugin signatures and verification of the author.
- Search by GitHub topic.
- Building Scala and Kotlin through `build` (can be added later the same way).
- Sets of plugins by one button (`bundle`).
- Automatic update without the user's confirmation.
- Porting code of paid JetBrains plugins.

## Open questions

1. If `ref` is not given, take the default branch? Now the field is required so that installation is reproducible.
2. Is `platforms` needed in the first version or is `api` enough? The field is optional and can be removed from the first version if it is not needed before the first outside plugins.
3. Names of plugin repositories: `aivrelon-plugin-<name>` — do we accept it?
