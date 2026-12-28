# aivrelon-65: what was done

Everything from the report "aivrelon and IntelliJ IDEA on one Java project" is done.

- **Java warnings**: a call on a definite `null`, unused import, variable, method. They do not delay a run.
- The **counter** on the panel counts the same as Problems: "2 errors, 3 warnings".
- **Search**: the top field finds classes and methods ("Main.Count_items(Order) · src/Main.java"); Outline shows methods.
- **Rename** shows the declaration and in which files the name occurs (by name, not by meaning).
- **On save** (Configure → Editor): formatting (Java, Kotlin) and removing unused imports (Java, Kotlin, Go),
  each turned on separately. Only when you save yourself.
- In the same place: the `.editorconfig` rules of the open file and where they came from.
- **Code colours** separate from the window theme (Configure → Appearance), with a sample.
- **Inspections…** (Code menu, Configure → Editor, right button in Problems): every rule is Warning, Hint or Off, for
  its own project.

Checked by tests (ReportTest). Not checked by hand in the window: another copy of aivrelon, not started by me, was on the screen, and mine
could not be captured. Not compared with IntelliJ after the changes.
