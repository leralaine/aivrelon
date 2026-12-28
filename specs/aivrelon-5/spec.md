# aivrelon-5: Linux, first of all Arch

Status: approved 25.12.2026
Branch: `aivrelon-5`. Done last, after 4, 6, 7, 8 and 9

## 1. Goal

aivrelon and Plugin Studio install on Arch and systems based on it (Manjaro, EndeavourOS, CachyOS) as an ordinary package and work as on Mac and Windows. Other Linux systems get an archive that runs without installation.

## 2. What is already there

The program is written in Scala and JavaFX, so almost all code is common. About thirty places that depend on the system were found in it, and most already handle "not Mac and not Windows": the ordinary window frame, keys with Ctrl, opening folders through `xdg-open`, file permissions.

In the previous version `portable.py` built an archive for Linux. It was never run on Linux, so we treat it as a draft.

## 3. What has to be done

| Place | Now on Linux | What we do |
|---|---|---|
| Build | Only for Mac and Windows | `build-linux.sh`, JavaFX for Linux |
| Code font | Menlo exists only on Mac, letters would be of different widths | Put an open monospaced font into the program |
| System theme | Always light | Ask the desktop: the common Linux portal, then GNOME |
| Search for Codex, Kimi, Claude, Git | Mac folders | Add the usual Linux places: `~/.local/bin`, npm, cargo |
| Icon | Changes in the window, not in the application menu | A `.desktop` file and icon in the package; the chosen icon goes into the user's folder |
| Plugin Studio | Looks for aivrelon in Mac and Windows folders | Add `/opt/aivrelon` and `/usr/bin` |
| GitHub sign-in | A Git helper is needed | A hint how to turn on `libsecret` |
| Voice button | Hidden: works on macOS means | Keep hidden, see section 8 |
| Downloads in settings | Hidden | Keep hidden: on Arch pacman installs programs |
| Menu at the top of the screen | Mac only | As on Windows: without it |

## 4. Wayland

Almost all new Arch-based systems work on Wayland, and JavaFX so far knows only X11. The program will go through XWayland, which is usually already installed. As of December 2026 I did not find ready Wayland support in JavaFX, only an early trial variant.

What follows from this:
- with fractional screen scale (125%, 150%) text may be blurry;
- in tiling window managers (Hyprland, Sway, i3) windows may be narrower than 1100 points, so the smallest width has to be reduced;
- these cases are checked separately.

## 5. Requirements

- **LR-01. Package for Arch.** A file `aivrelon-<version>-x86_64.pkg.tar.zst`: installed with `pacman -U` or by double click where Pamac exists. Removed without traces, user settings remain.
- **LR-02. Inside** its own Java. The system one is not needed and does not interfere. The program lies in `/opt/aivrelon`, the command is `aivrelon`.
- **LR-03. Application menu:** icon, name, `.aivplugin` files open in aivrelon.
- **LR-04. Other systems:** a `tar.gz` archive that runs without installation.
- **LR-05. Everything that works on Windows works here too:** projects, Git, run, AI, plugins of three levels, themes, Darkness.
- **LR-06. Plugin Studio** comes out the same way, as a package and an archive.
- **LR-07. Check at every build:** tests, installing the package on a clean Arch, 15 starts, plugin check.

## 6. Order of work

1. Build and first start on Linux.
2. System differences: font, theme, program search, narrow window.
3. Package for Arch and archive for others.
4. Automatic check on GitHub servers on a clean Arch.
5. Check by eye: KDE and GNOME on Wayland, one tiling manager.
6. Plugin Studio for Linux.
7. Instructions and release.

## 7. How we will know it is done

1. On a clean Arch the package installs with one command, the window opens from the application menu.
2. A project opens, is edited, saved and pushed with Git.
3. AI answers if its program is installed.
4. All six plugin examples work.
5. Removing the package leaves no files in the system.

## 8. What there will not be yet

- **Voice input.** On a Mac it works on Apple's means. On Linux a separate recognition program is needed; that is its own feature.
- **AUR.** Everything is open there, and the repositories must stay private. The package is handed out as a file. If you decide to open the source code, adding AUR will be easy.
- **Flatpak and Snap**, and ARM processors.

## 9. Risks

- **XWayland** is the main one. Blurry text at fractional scale cannot be fixed on our side, we can only hint at a setting.
- **Arch updates.** The system changes every day, so own Java inside and a check on a fresh Arch are mandatory.
- **Check on a real computer.** GitHub servers will not show how it looks on a screen. A virtual machine is needed; this Mac has UTM, but Arch for ordinary processors will be slow in it.

## 10. Decisions

1. **Separate repositories.** Linux gets its own private `aivrelon-linux`, and `aivrelon-mac` and `aivrelon-windows` stay as they are.
2. **We check on a virtual machine** on this Mac. There is no computer with Arch at hand.

Sources: [Java package rules on Arch](https://wiki.archlinux.org/title/Java_package_guidelines), [creating packages](https://wiki.archlinux.org/title/Creating_packages), [jpackage](https://docs.oracle.com/en/java/javase/25/jpackage/packaging-overview.html), [JavaFX and Wayland](https://bugs.openjdk.org/browse/JDK-8326710), [Wayland discussion in 2026](http://www.mail-archive.com/openjfx-dev@openjdk.org/msg29207.html).
