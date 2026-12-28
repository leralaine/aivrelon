# What was done

- `AGENTS.md`: all development in aivrelon; the wrong "build commands in Terminal" is removed.
- `docs/ide-gaps.md`: what is missing and what gets in the way.
- The analyzer reads `application*.properties` and `.yml` (`src/forge/OpenInView.scala`). If `open-in-view` is not off
  and the project has a controller, the database counts as open in a web request, and warnings of the others get a note.

## How it was checked

- All tests and the build on a Mac passed.
- In the built aivrelon on a copy of the example without the `open-in-view` line: the note is there, the controller is not in the list.

## Not done

- Kotlin is still checked by text and gets no indents: Kotlin libraries are needed, they have to be downloaded.
- Not compared with IntelliJ.
- Windows and Linux are not updated: carry over there after merging.
