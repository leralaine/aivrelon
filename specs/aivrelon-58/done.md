# aivrelon-58: what was done

Remarks PY-01 (conditional breakpoints) and PY-02 (other threads) from the review report of `1300c17`.

- A breakpoint condition: right click on the line number, the Run → Breakpoint Condition… menu (⌘⇧F8) or the editor menu.
  Python and Node.js understand any expression; Java and Kotlin a name or field, by itself or compared with a simple
  value (`count > 3`, `order.name == "tea"`). If the condition cannot be read, the program stops and says why.
- Removing a condition means removing the breakpoint itself.
- Python: while one thread stands, other project threads wait at their next line.

Not done: debugging pytest and child processes, exception filters, keeping points between runs.

Checked by tests (Java, Python, Node.js) and in the window on a Mac with Python. The IntelliJ debugger was not run.
