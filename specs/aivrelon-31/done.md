# aivrelon-31: the result

**In short: before running, aivrelon finds almost nothing in Python and fixes nothing.**

Mistakes were put into a copy of the application, and the analyzer and the live editor check of the built aivrelon were tried:

| Mistake | Analyzer | Editor while typing |
|---|---|---|
| no colon after `def` | no | no |
| typo in a variable name | no | no |
| no `import json` | no | no |
| extra arguments in a call | no | no |
| the model has no such field | no | no |
| string + number | no | no |
| mutable default value | no | no |
| forgotten `await` | no | no |
| `time.sleep` inside `async def` | no | no |
| name in the path does not match the argument | no | no |
| file not closed (`return handle.read()`) | no, although there is a rule for it | no |

- A syntax error is shown only by building (**Build** calls `compileall`) or by running itself.
- Before a run (**Analyze before run**) one rule is checked for Python — an unclosed file, and it misses the case
  when the file is read right in `return`.
- Reason: for JavaScript and C# aivrelon connects a program that understands the language (a language server), for Python it does not.

## What is proposed

Connect [Ruff](https://docs.astral.sh/ruff/) for Python (finds and fixes by itself) and basedpyright (types, names, hints).
This is a download, so it waits for permission.

## Not checked

- The application was not run and its tests were not run: FastAPI was not installed on this computer.
- Debugging, completion and running Python in the aivrelon window; the **Fix error** AI button; comparison with IntelliJ.
