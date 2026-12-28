# aivrelon-50: what was done

**Test coverage** for Java, Kotlin and Python (item 20 of the [list of differences](../../docs/intellij-comparison.md)).

## What there is

- The **Run with coverage** button in the Tests tab and **Run → Run Tests with Coverage**.
- A stripe by line numbers: green — the line ran, yellow — not all branches, red — did not run.
- In the Tests tab percentages for the project and files, the least covered first; a click shows the numbers of uncovered lines,
  a double click opens the file.
- Java and Kotlin: JaCoCo 0.8.14 through Maven or Gradle, nothing needs changing in the project; Maven and Gradle download
  JaCoCo themselves at the first run.
- Python: coverage.py. If the package is absent, aivrelon asks and installs it into the project's `.venv`.
- After a file is edited its marks hide (the line numbers are already different) and return if the edit is undone.

## What is missing

- JavaScript, .NET, Scala.
- The report is not kept after the program is closed and is not exported to a file.
- For Maven with several modules there is no common `report-aggregate` report: each module counts only its own tests.

## How it was checked

- Tests of parsing JaCoCo and coverage.py reports and composing commands.
- In the window on a Mac: a small Java project (Maven) and a FastAPI project: percentages, stripes, numbers of uncovered lines, installing
  coverage after a question, edit and undo.
- **Not checked:** Kotlin, Gradle, several modules, the Run menu item, Windows and Linux at work.
- Not compared with IntelliJ IDEA coverage.
