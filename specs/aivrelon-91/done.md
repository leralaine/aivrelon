# aivrelon-91: what was done

Fixes from the list of problems before release 1.4.0.

- Enter repeats the indent and opens up a block. On Mac Cmd+arrows go to the start and end of a line and file, Option+arrows move by words.
- The suggestion list does not pop up while a name is being invented and does not return after Esc.
- No false errors on lines in triple quotes and on `'"'`.
- Find selects the former query and shows the match away from the very edge. New File names the folder.
- Build can do Scala CLI. Without `mvn`, Maven from IntelliJ IDEA is used.

Checked by tests and in the window on a Mac: Enter, Cmd+→, Cmd+↓, a click past the end of a line, Go to Line, the update message
(a build numbered 1.0.0 offered 1.3.0 from real GitHub).
