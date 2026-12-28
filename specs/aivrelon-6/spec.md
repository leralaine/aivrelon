# aivrelon-6: imports on the fly, a star threshold and folded imports

Status: plan
Branch: `aivrelon-6`. Done after `aivrelon-4`, before Linux.

## Why

Needed imports should appear by themselves while a person types. And `import java.util.*` should not appear after three classes: a star hides what is really used. In other IDEs this has to be changed in settings every time.

## Requirements

- **IR-01.** Settings have a number: from how many imports of one package to write a star. Default **100**.
- **IR-02.** While there are fewer imports, every class stands on its own line. Organize Imports does not fold them into a star.
- **IR-03.** For Java static imports there is a separate number, also 100 by default.
- **IR-04.** The program does not touch a star a person wrote. A separate command can unfold it into separate lines if it is clear which classes are used.
- **IR-05.** An import is added on the fly when the name is written and only one class fits. If several fit, the program offers a choice and inserts nothing itself.
- **IR-06.** Auto import can be turned off. The edit is undone with Undo.
- **IR-07.** The star rule works for Java and Kotlin.

## Folded imports

- **IR-08.** When a file is opened, the imports and includes at the top are folded into one line: `import …`. A press opens them.
- **IR-09.** It works for `import` in Java, Kotlin, Python, Swift and Go, for `use` in Rust, for `#include` in C++ and for `using` in C# when it appears.
- **IR-10.** Opened imports stay open while the file is open. If the cursor, search or an error gets inside, they open by themselves.
- **IR-11.** Folding does not change the file. It can be turned off in settings.

## Where the program learns classes

From the Java standard library, from the files of the open project and from imports already seen in the project. Classes of Maven and Gradle libraries are a separate step: they need reading the project's jar files.
