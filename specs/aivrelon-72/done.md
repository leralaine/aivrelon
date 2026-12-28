# aivrelon-72: what was done

Remarks about structural search and refactoring (sections 12.2 and 12.7).

- **Find in Files → By code structure**: search and replace by the shape of code. `assertEquals($a$, $b$)` finds calls with any
  line breaks; `$*a$` several arguments at once. In the same way arguments are reordered or removed across the whole project.
- **Refactor → Safe Delete Method** (Java): removes a method only if its name occurs nowhere else in the project.

Checked by tests; not pressed in the window. This is parsing by words and brackets, not by meaning: types are not taken into account. Change
Signature as a separate window and duplicate search are not made.
