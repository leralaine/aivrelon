# Rules for AI assistants

Read this before any work in the repository.

## 1. Work only in aivrelon

aivrelon is our IDE, and this repository is its code. All development happens in it:

- open projects in aivrelon (`/Applications/aivrelon.app`);
- write and edit code and documents, run, test and debug there;
- do not open IntelliJ IDEA, VS Code, Xcode or other IDEs for work.

IntelliJ IDEA is needed only for comparison (section 2).

If the installed aivrelon is older than the code in the repository, build a fresh one (`./setup.sh`, then `./build.sh`) and say so.

You may leave aivrelon only when it cannot do the work itself: it refuses, a function is missing, or it is broken. Then you **must** write the details into [docs/ide-gaps.md](docs/ide-gaps.md) and tell the person, so that it gets fixed. Replacing aivrelon with another program silently is not allowed. Also write down there whatever in aivrelon gets in the way, even if you can work around it.

For now terminal commands, the build and the tests of aivrelon itself have to run outside aivrelon (details in the same file).

## 2. Compare with IntelliJ IDEA

Repeat every action you check in aivrelon (opening a project, completion, errors, fixes, run, debug, tests, Git) in the IntelliJ IDEA installed on this computer, and write the differences into [docs/intellij-comparison.md](docs/intellij-comparison.md).

- Compare on a separate trial project, not on the person's projects. Do not touch or capture the windows they have open.
- Write only what you saw yourself. Mark what you did not check as not checked.
- Do not change the settings of IntelliJ. Trust a folder ("Trust Project") only with the person's permission.
- Do not fix a difference on your own: write it down, the person decides what to do next.

## 3. Repository rules

- One branch per task: `aivrelon-<number>`. Before choosing a number, look at the branches on GitHub: others may be working in parallel.
- Commit titles are in English and start with the branch name.
- Every task has a folder `specs/aivrelon-<number>/` (`spec.md`, `done.md`) and a row in `specs/README.md`.
- Specifications, documents and plans are written in English. The one page in Russian is `README.ru.md`.
- Every change of `main` is published as a rolling release by itself ([docs/releases.md](docs/releases.md)), so merging is publishing: say so when you ask for permission to merge.
- Merge into `main` and publish a release only with the person's permission.
- `aivrelon` and `aivrelon-plugin-studio` are public (Apache License 2.0): put no passwords, keys, personal data or other people's files into them. Changes of others come through pull requests and are merged only with the owner's approval.
- The other repositories are private: do not make them public. Invite nobody to any of them.
- Mac, Windows and Linux share this one repository, `leralaine/aivrelon` (formerly `aivrelon-mac`): common code in `src/`, its own build scripts for every system (`build-mac.sh`, `build-linux.sh`, `build.cmd`) and checks in `.github/workflows/`. The old repositories `aivrelon-windows` and `aivrelon-linux` are no longer updated. Plugin Studio lives in `aivrelon-plugin-studio` (it takes some files from here; run its tests after `sync.sh`).
