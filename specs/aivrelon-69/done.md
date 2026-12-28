# aivrelon-69: what was done

Remark PY-01: what else the Python debugger can do.

- Processes the program starts (`multiprocessing`, `subprocess`, fork) stop at points too.
  One stopped one is shown at a time, the others wait their turn.
- A file `test_*.py` or `*_test.py` is debugged through pytest (it must be installed in the project).
- A value can be changed: write `count = 10` in the Evaluate line.
- The "except" field next to "Stop at errors": errors of the named kinds do not stop the program.

Checked by tests on a Mac (Python 3.15): changing a value, exceptions, a multiprocessing process and subprocess. Running
real pytest, `uvicorn --reload`, Python older than 3.13 and the window were not checked. No change for Java and Node.js.
