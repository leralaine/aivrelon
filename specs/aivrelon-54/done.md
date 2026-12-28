# aivrelon-54: what was done

Remarks A-04r, A-05r, PY-03, PY-04 and Q-01 from the review report of `1300c17`.

- A line without an end no longer grows in memory: output of programs, of the Java, Node.js and Python debuggers and of run services
  is read with a length limit.
- Headers of language server messages are limited all together, not one by one.
- Messages of the Python debugger are limited on both sides.
- FastAPI: `app: FastAPI = FastAPI(` and `fastapi.FastAPI(` are understood; `__main__` in a comment does not count.
- Tests that need external programs are now explicitly marked skipped with a reason.

Checked by tests on a Mac. Not looked at in the window; on Windows and Linux only compilation.
