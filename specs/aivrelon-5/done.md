# aivrelon-5: what was done

Branch `aivrelon-5` in four repositories: common code here, the build and package for Arch in the new private `aivrelon-linux`, the Plugin Studio package in `aivrelon-plugin-studio`.

## Linux differences in the program

- The System theme asks the desktop: the common portal, then the GNOME setting.
- Codex, Kimi, Claude, Git and Go are searched in the usual Linux folders too.
- The chosen icon is put into the user's folder so that the application menu sees it.
- The smallest window width is 800 points instead of 1100 (for tiling managers).
- At the GitHub sign-in there is a hint how to turn on `libsecret`.
- An `.aivplugin` file opened from a file manager opens in aivrelon.
- Plugin Studio finds aivrelon in `/opt/aivrelon` and `/usr/bin`.

## Difference from the spec

No font is put into the program: on Linux the standard monospaced Java font (`Monospaced`) is used, with letters of one width. The package depends on `ttf-dejavu`, so it is always there.

## Build and check

`aivrelon-linux`: `build-linux.sh` makes a `.pkg.tar.zst` package and a `.tar.gz` archive. On every push GitHub takes a fresh Arch, runs the tests, installs the package, starts the program 15 times under an invisible screen, checks the example plugins and removes the package.
Plugin Studio is checked the same way, with one start.

## What the check on Windows found and what was fixed

- Programs named by a path (for example Python from `.venv`) did not start from the project folder.
- On long lines and a lone apostrophe the file parsing could crash (stack overflow).
- If a command left a background process behind (Gradle does so), the program waited forever.
- The C++ compiler of Visual Studio crashed: started programs received both `Path` and `PATH`.

At the end everything passed: the installer and checks of all languages on Windows, the build, package and 15 starts on Arch.

## Not checked

- How it looks on a real screen: KDE, GNOME, a tiling manager, Wayland through XWayland, 125% and 150% scale. A virtual machine and an Arch image are needed.
- The GitHub sign-in with `libsecret` and AI answers on Linux.
- Opening `.aivplugin` by double click.
