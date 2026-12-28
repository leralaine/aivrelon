# aivrelon-13: what was done

- The list opens by itself from two letters in any programming language, even without an installed language server. Inside strings and comments it is silent.
- A name is found by its beginning (ignoring case), by the first letters of its parts (`CV` — `ContentView`) and by a piece from the middle.
- Java, Kotlin and C# classes: first your own from the project; the import is added by itself.
- Names already present in the open file.
- Shortcuts: `sout`, `soutv`, `souf`, `serr`, `psvm`, `main`, `psfs`, `fori`, `iter`, `ifn`, `inn`, `trycatch` in Java; similar ones in Kotlin, Scala, Python and Go.
- Fixed: a starter without fields was inserted together with the service mark `$END$`.

Completion after a dot (object methods) still needs a language server; for Java and Kotlin there is none without it.
