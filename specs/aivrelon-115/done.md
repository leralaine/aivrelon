# aivrelon-115: what was done

## Tests

Tests were added that start the application itself in an invisible window: editor and tabs, Git, file tree, Node, .NET, run and conflict panels. The tests found and two mistakes were fixed: a crash when removing several cursors and an empty editor after reopening a file.

## Review remarks (ChatGPT — 19, Kimi — 8, partly the same)

- A folder with foreign Git or Mercurial settings that run programs is read only after "Trust this repository".
- A plugin repository cannot write outside its folder through its links; unpacking, downloading and `git` are limited in size and time.
- Edits made while a command was running are not lost when the folder is reread. Before writing several files all are checked; on an error the written ones are returned.
- Moving a package changes only what is moved and does not touch lines in quotes. Change Signature does not touch library calls.
- Safe Delete refuses if not all files were read. On a failed save nothing is started; a crashed test run does not look successful.
- A command that finished instantly now always reports its result (found by the check on Linux).
- Late answers of AI, Git and language programs do not change what is already different.
- The terminal does not pile up output without limit, input into a program does not hang the window, an endless HTTP response is cut off, temporary build folders are removed.
- Files with old CR line endings do not stay "changed" after saving.
- Updating a language program does not remove the old one until the new one is in place.

## What was not checked

- The limit of the terminal queue is not covered by a separate test.
- These actions were not repeated by hand in aivrelon, not compared with IntelliJ IDEA.

## Coverage

It was 52.1% of lines, became 77.9% (branches 38.8%, methods 44.1%). 90% was not reached. The most uncovered: projects and running, AI assistant, plugins, inserting imports, language programs, the setup window, voice input, downloads.

The test "lines are duplicated…" failed once on undo in several full runs; alone it passes. The reason was not found.
