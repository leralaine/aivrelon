# Packages and the catalog

The catalog in **Settings → Plugins → Catalog…** lists plugins that aivrelon recommends. Each comes as a *package*: one
file that aivrelon downloads, checks and installs only after you agreed to what the plugin may do. The same format is
meant for the packs of a light aivrelon (R2) later.

## The package

A package is a zip archive with the extension `.aivpackage`:

```
aivpackage.json        what the package is
files/plugin.json      the plugin, exactly as in its folder
files/main.py
...
```

`aivpackage.json`:

```json
{
  "format": 1,
  "kind": "plugin",
  "id": "todo-list",
  "version": "1.0.0",
  "api": "1.0",
  "systems": [],
  "files": 2,
  "size": 1797
}
```

| Field | Meaning |
|---|---|
| `format` | The format of the archive. A newer number needs a newer aivrelon. |
| `kind` | `plugin`, later `pack`. |
| `id`, `version` | As in `plugin.json`: the package must be the version the catalog promises. |
| `api` | The oldest plugin API it needs. `1.4` means every 1.x from 1.4 on: the major number equal, the minor not newer than `aivrelon.plugin.Api`. |
| `systems` | `mac`, `windows`, `linux`; empty means all. |
| `files`, `size` | How many files are under `files/` and how many bytes they unpack to. |
| `executable` | Optional: the files that are programs (packs of tools). They can be run after unpacking; Windows has no such bit. The field is left out when there are none. |

Beside every package its SHA-256 is published as `<name>.sha256` (the line `sha256sum` writes), and the catalog names
the same digest. The package of the catalog is stored, not compressed: the same files always give the same bytes, on
every computer, so the digest in `catalog.json` can be written before the package is uploaded.

### What aivrelon checks before a byte is written

1. The package comes from the release `plugins` of this repository and nowhere else (no `..`, `?` or `#` in the
   address); the download is not larger than the catalog says, and its SHA-256 is the one in the catalog.
2. Every path is inside `files/`: no `..`, no absolute path, no `\` or `:`, no name twice (also not in other letter
   case), no link and no special file (device, pipe) as Unix or macOS marks it, nothing encrypted.
3. No more than 5000 files and 200 MB; a file that unpacks to more than `aivpackage.json` says stops at the first byte
   more.
4. Kind, id, version, API and system are what the catalog says and fit this aivrelon.
5. `plugin.json` passes the check of `--check-plugin` (the part that runs nothing of the plugin).
6. The plugin asks for no more than the catalog showed you: the same kind (simple, script, full access) or less, no
   other permission, no other program to run, nothing else it needs.

A plugin with full access brings its Java sources; aivrelon builds the jar from them, as for a repository. A jar that
came along with the sources is deleted first, so what runs is always what the sources say. Records that came along
(`.source.json`) are deleted too; aivrelon writes its own: the method `catalog`, the address and version of the
package and its SHA-256. A failed check names the reason and installs nothing; a failed update leaves the old version
working, and a plugin that was switched off stays off after an update. While one plugin is installed or updated, the
buttons for another wait.

A package file can also be installed with **Install file…**. When a `.sha256` file lies beside it, the digest is
checked too.

## The catalog file

`catalog.json` at the root of the repository, read from `main`; without a network the last saved copy is shown.

```json
{
  "id": "todo-list",
  "name": "Todo list",
  "version": "1.0.0",
  "description": "A panel with every TODO of the open file. Click one to go to its line.",
  "repository": "https://github.com/leralaine/aivrelon",
  "ref": "newer-aivrelon-needed.lock",
  "api": "1.0",
  "systems": [],
  "access": "script",
  "permissions": ["files.read"],
  "runs": [],
  "needs": ["Python 3"],
  "starts": [["main", "main.py"]],
  "package": {
    "url": "https://github.com/leralaine/aivrelon/releases/download/plugins/todo-list-1.0.0-111bde6833b7.aivpackage",
    "sha256": "111bde6833b7...",
    "size": 2281
  }
}
```

`access` is `simple`, `script` or `full` (full access). `runs` are the programs its commands start, `needs` what has to
be on the computer. `starts` names the same programs part by part, after a word that says what starts them: `run` (a command
of the user), `main` (the script, by itself) or `class` (the class and its jar, by itself). An older aivrelon ignores it; this
one refuses a package that starts anything else. The window shows all of it, with the version and the size, before anything is downloaded, marks
what is installed and offers **Update** for every newer version and **Update all**.

Instead of `package`, an entry may name a folder of a repository: `"repository"`, `"ref"` and `"path"` (for example
`examples/plugins/todo-list`). It needs `version` and `api` as well; aivrelon downloads the archive of the repository
at that ref, takes the folder and checks it as a package (steps 4 to 6), without a digest.

Every generated entry also has `"repository": "https://github.com/leralaine/aivrelon"` and
`"ref": "newer-aivrelon-needed.lock"`. aivrelon before packages needs these two fields to read the list at all; the ref
passes its check, but Git never makes a ref that ends in `.lock`, so there Install fails at once with "GitHub answered
404" instead of the whole catalog being unreadable. This version reads `package` first and ignores them.

The cards of **Settings → Plugins** already say "Update to 1.2.0" when the saved copy of the catalog has a newer
version, without the network.

An entry of the older form, `{"id", "name", "repository", "ref"}`, still reads: such a plugin comes from its GitHub
repository, and you are asked after it was fetched and built. An entry this aivrelon cannot read (a newer form) is left
out and counted; entries with another `kind` are not plugins and are not shown here.

The digest in `catalog.json` on `main` is what aivrelon trusts. There is no signature with a private key.

## Publishing

`catalog.json` is never edited by hand. `scripts/catalog.sh` checks every folder of `examples/plugins`, packs it and
writes `catalog.json` from their `plugin.json` files. Only files that Git tracks are packed, with Git's executable
bit, so every checkout on every system makes the same bytes and nothing lying around (a built jar, a cache, a secret)
is published; the jar of a plugin with sources, `__pycache__`, `.venv`, `node_modules`, `.idea`, `.DS_Store`,
`Thumbs.db` and the records of aivrelon never are. The script refuses to write when an example changed but kept its
version: raise `version` first, or installed copies would never be offered the change. `PluginPublishTest` fails when the file differs from what the
script writes. After a change of an example:

```sh
scripts/catalog.sh          # writes catalog.json; commit it with the example
scripts/catalog.sh --check  # only says whether catalog.json is up to date
```

When `main` changes, `.github/workflows/rolling.yml` runs `scripts/catalog.sh --packages packages` and uploads every
package that is not there yet to the release `plugins` of this repository. The name of a package holds its id, its
version and the start of its digest, so a published package never changes and an older catalog still finds its files.
A package from anywhere else is not downloaded at all.
