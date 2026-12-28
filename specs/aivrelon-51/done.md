# aivrelon-51: what was done

**Python debugger** (from the queue in the [plan](../../docs/roadmap.md)).

## What there is

- Breakpoints in `.py`, the debug button and **Run → Debug**: steps over, into, out, Continue, Pause, Stop.
- Call stack, local and global variables (dictionaries, lists, objects unfold), evaluating expressions in the
  chosen call.
- **Stop at errors**: stops where a project line raises an error, even if it is caught later.
- It stops in other threads too, so breakpoints in FastAPI handlers work.
- A file inside a package runs as a module (`app.main`), imports are found. A FastAPI application without its own start
  is brought up through uvicorn on `127.0.0.1:8000`.
- No new programs or packages: the debugger is our own file `resources/pydebug.py`, only the project's Python is needed (`.venv`, if any).

## What is missing

- Debugging child processes (`multiprocessing`, `uvicorn --reload`) and pytest tests.
- Conditional breakpoints.
- Pause stops only at the next project line: while a server waits for requests, there will be no pause until the first request.
- While one thread stands, the others keep working.
- "Stop at errors" also stops at errors raised deliberately, for example `HTTPException` in FastAPI;
  turned off with a checkbox.

## How it was checked

- Tests with real Python: steps, values, expressions, an error in another thread, a step over `await`, choosing how to start.
- In the window on a Mac with a FastAPI project: a stop in a handler on a request, an expression, Continue, a stop on
  `HTTPException`, Step out, Stop.
- **Not checked** in the window: Step over and Step into, Pause; on Windows and Linux the debugger was not run.
- Not compared with the IntelliJ IDEA debugger.
