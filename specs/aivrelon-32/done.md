# aivrelon-32: what was done

## Done

- `PythonHelp`: basedpyright (hints, jumps, errors while typing, adding an import) and Ruff (errors and fixes).
- Own copies in `~/.aivrelon/python`: **Code → Install Python Checks**, and **Analyze Code** itself offers to install.
- Before a run and on **Analyze Code** the whole project is checked, the window does not freeze.
- Programs from the project are not run for checking; Python from `.venv` only for a trusted project.
- Own rule for FastAPI: a name in the path without the same function argument.
- Fixed: an unclosed file was not found if it is read right in `return`.

## Checked

- The FastAPI application: 4 tests passed, it was started, a product added, an order placed, the page opened.
- Of 11 planted mistakes all are found; on the healthy application there are no remarks.
- Fixes: adding `import json` (basedpyright), replacing a mutable default value (Ruff, warns that
  behaviour may change). For the others there is no ready fix: there is the error text and the AI button.
- In the aivrelon window errors are highlighted when a file is opened.
- All tests passed.

## Not checked

- Pressing Quick Fix, installing by button and the "Analyze before run" window in aivrelon itself (they do not press in the background).
- Windows and Linux (after merging), comparison with IntelliJ.
