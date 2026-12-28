# aivrelon-46: what was done

- Breakpoints in `.java` and `.kt`, the debug button on a file with `main`: steps (over / into / out), call stack, variables and
  fields (lists unfold), stopping on errors in project lines, program output.
- Without a build system it compiles with `-g`; Maven and Gradle give the list of libraries themselves. The connection is only from this computer.
- The expression field reads names, fields and elements (`order.items[0].price`); calculating and calling methods is not possible.
- Checked on a real Java program (test: stop, steps, values, errors) and on Kotlin with the built application.
- **Not checked:** Maven and Gradle (not installed here), a Spring application, the panel itself in the window.
- Missing: conditional breakpoints, replacing code on the fly, debugging tests, program arguments, Python debugging.
