# aivrelon-6: what was done

## Imports on the fly (25.12.2026)

**By themselves, while you type.** A name is written and one class fits — the import line appears in a third of a second. The cursor stays in place. It works for Java and Kotlin, and for Go, Python and C++ with parts of their standard libraries.

**When several fit.** The program inserts nothing itself but shows a list beside the cursor. Mouse or Alt+Enter (on a Mac Option+Return), then Enter. Esc means do not ask about this name in this file again.

**Undo.** Undo removes the import separately from the typed text, and it does not come back by itself.

**Where classes come from.** From Java 25, from the files of the open project and from imports already present in the project. If the project uses `java.sql.Date` everywhere, the program does not ask about `java.util.Date`. Rare packages like `java.awt` do not get in the way: `List` is `java.util.List`.

**Star.** The threshold is in settings, the Editor tab: 100 for classes and 100 for static imports. A star written by hand stays. The Expand Star Imports command unfolds it if the package is known.

**Full list** (Complete Code) offers classes and adds their import at once.

## Folded imports

The imports at the top of a file are folded into an `import …` button. It opens on a press, and also by itself when the cursor, search, a jump to a line or an error gets inside. What is opened stays open while the file is open. Fold or open with ⌘. (Ctrl+.). The text of the file does not change.

## Fixed on the way

- Organize Imports put imports in wrong places and broke imports of several lines.
- Auto Import added an import in Java without a semicolon.
- Remove Unused Imports in Go could delete a needed library if its name does not match the path.

## What is not there yet

Classes from Maven and Gradle libraries until they have appeared at least once in the project's imports.

## How it was checked

- 13 `ImportsTest` tests, the other suites passed too.
- A walk in the window: typing, undo, choosing between two classes, search inside the folded block, switching between files, settings.
- `resources/classes/java.txt` is made by `java tools/JavaClasses.java`; repeat on a change of Java version.
