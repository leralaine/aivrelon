# aivrelon-52: what was done

Fixes from an external review report (review of aivrelon-50): only what was confirmed by the code.

## What was fixed

- The **status bar** does not go beyond the window edge: the bottom panel is no taller than there is room.
- **Running programs** (command-line models and other one-off commands): from each stream no more than 4 MB is kept;
  on stop and on timeout child processes are ended too.
- **Language servers:** if a server fell by itself, its last messages are visible in the Logs tab; too large and broken
  messages are not accepted (no more than 64 MB).
- **Demo SQL:** a huge number after `LIMIT` no longer causes an error.
- **Language settings:** each language says what there really is for it.
- **README and the comparison with IntelliJ** no longer call done things missing.

## What from the report was not done

- Splitting `ForgeIde.scala`, editor work on the window thread, walking service folders and the 5000-file limit, plugins on the window
  thread, one session for all windows, the 1 MiB file limit.
- The remark that buttons appear disabled to accessibility programs **was not checked**.
- Real Docker and databases.

## How it was checked

- New tests: `LIMIT`, output trimming, ending child processes, broken server messages, its last words,
  language labels.
- In the window on a Mac: the status bar with an open console, including stretched to the limit, and the labels in settings.
- Messages of a fallen server in the Logs tab were not looked at in the window. Not run on Windows and Linux.
