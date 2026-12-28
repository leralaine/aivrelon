# aivrelon-78: what was done

Remark PY-01 for Java and Node.js: exception filter and changing values.

- The "except:" field in the Debug panel now works for Java (and Kotlin, Scala) and Node.js too: errors of the named kinds do not
  stop the program. For Java ancestor kinds are taken into account too.
- In Java a value is changed by a line like `counts[1] = 9` or `user.age = 30`: local variables, fields, array elements;
  on the right a number, true/false, null, a quoted string or another value of the program. Elements of lists (ArrayList) cannot be changed so.
- In Node.js assignment works as an ordinary expression.

Checked by tests with real programs; not tried in the window.
