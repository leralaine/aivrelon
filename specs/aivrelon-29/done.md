# aivrelon-29: what was done

## Done

- `KotlinParser` — parsing Kotlin with the parser of its compiler (2.3.20).
- `KotlinLazy` — the same as `JavaLazy`, for Kotlin: repository methods, `JOIN FETCH`, graphs, specifications, `let`/`run`/`apply`,
  properties instead of getters, `open-in-view`. If there are no entities among the Kotlin files (they are in Java), the text check remains.
- **Reformat Code** for Kotlin — ktfmt 0.64 in the kotlinlang.org style.
- The example `examples/spring-hibernate-kotlin` and tests.

## Checked

- All tests passed.
- The analyzer and formatting were run from the jar of the built application with the same Java modules it has.
- In the built aivrelon on the example the underlines on lazy links are visible.

## Not checked

- Running the example on real Hibernate — done later, see [aivrelon-30](../aivrelon-30/done.md).
- The Reformat Code shortcut and the Problems list in the window on Kotlin were not checked.
- Not compared with IntelliJ.
- Not carried over to Windows and Linux (after merging).

## Price

The application grew from 252 to 332 MB.
