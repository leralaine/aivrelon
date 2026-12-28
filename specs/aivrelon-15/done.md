# aivrelon-15: what was done

- If the open file is a program itself, Run starts it. Otherwise it looks for a program in the whole project; tests do not count.
- If there are several programs, it asks once and remembers. Choose another: Run → Run Another Program….
- Java, Kotlin, Scala and C++ of several files without a build system are compiled together. Java with `pom.xml` runs through Maven.
- A web project without one main runs with the `dev` or `start` script from `package.json`.

Checked on Java (two files, the wrong one open). Kotlin, Scala, C++ and Maven were not run live.
