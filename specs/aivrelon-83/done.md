# aivrelon-83: what was done

The Mac, Windows and Linux repositories were joined into this one (private, formerly only for Mac).

- The code was the same. The differences were brought together so: JavaFX in `project.scala` is given without a system and takes the needed one itself; the code
  font for Windows and Linux is substituted by the program (`Stylesheet.scala`); `build.sh`, `setup.sh`, `run.sh` choose
  the script of their system.
- The history of both repositories was carried over (without their version tags).
- GitHub checks: a separate file for each system; all three publish into one release.
- The old repositories were not changed or removed, but are no longer updated.

Checked: the build with tests on a Mac and a start; compilation with tests "as for Windows". The choice of JavaFX on Linux was checked
only by the library's description. Not run on real Windows and Linux: GitHub checks are stopped because of payment.
