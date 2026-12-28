# aivrelon-70: what was done

Remarks about Scala from the review report of `1300c17` (section 12.5).

- **Scala debugger**: breakpoints, steps, values — the same debugger as for Java and Kotlin. A project without sbt is built by
  Scala CLI; with `build.sbt` sbt is used.
- **Run → Run Scala Worksheet**: a window with what every line of the open file gives.

Checked by tests on a Mac: stop at a line and a variable's value, worksheet. Not checked with an sbt project (there is no sbt on the
computer); the menu item was not pressed in the window. Compiler type hints for Scala are not made.
