# aivrelon-118: plan of large features

Seven directions from the request of 28.12.2026. We do everything by spec-driven development: first requirements, then design, then a task list, and only then code. So far there are only documents here.

## What aivrelon already has

- an AI panel and permissions for what AI may see;
- debuggers for Java, Kotlin, Scala, Python and Node.js, an AI debugging agent, JVM memory;
- a test tree and coverage, search for Hibernate lazy loading for Java and Kotlin;
- a Git panel, local file history;
- voice input through Whisper.

Not found in the code: a specification mode, an architecture map, accounting of request cost, managing git worktrees from the window.

## Order

| Stage | What | Why here |
| --- | --- | --- |
| 1 | Spec Mode | the main feature; agents and checks rest on it |
| 2 | Investigating errors (Spring Boot first) | debuggers and diagnostics already exist |
| 3 | Live architecture map | needed for stages 1 and 2: "what a change will affect" |
| 4 | AI Time Machine | a log of agent steps and separate working copies |
| 5 | Agent team | rests on specifications and the log |
| 6 | Cost and quality | counts what the log writes |
| 7 | Voice control | controls what appears at stages 1–6 |

The order is a proposal, it can be changed.

## What each stage includes and when it is done

### 1. Spec Mode
In detail: [requirements.md](spec-mode/requirements.md), [design.md](spec-mode/design.md), [tasks.md](spec-mode/tasks.md).

### 2. Investigating errors
A test or program failed: the IDE collects the stack, logs, Git changes and variable values itself and shows the cause, evidence, other hypotheses, a fix and a regression test. First: transactions, N+1, blocking calls in reactive chains, bean errors.
Done when on a trial Spring Boot project with planted errors each one is found with the line named, and no fix is applied without consent.

### 3. Architecture map
Dependencies of modules and classes, calls, external connections, cycles, boundary violations; data flows as a second step.
Done when the map updates after a file is saved, a cycle is visible, and a click on a node opens code.

### 4. AI Time Machine
A snapshot before every agent step: specification, changes, tests. Go back, compare, repeat in a separate working copy.
Done when any step can be rolled back without losing your own unsaved edits.

### 5. Agent team
Architect, Developer, Reviewer, QA: each with its own model, rights and working folder. Changes get into the project only after the developer's consent.
Done when the Reviewer does not see the Developer's conversation, and an agent cannot write outside its folder.

### 6. Cost and quality
Time, tests, accepted changes, number of fixes per model. Cost only where the CLI or API reports it; otherwise "no data".
Done when there are no invented numbers in the panel.

### 7. Voice
Commands: open, find, run tests, show changes, add a requirement. A command that changes something is shown first and confirmed.
Done when the phrases from the request work in Russian and English.

## How we proceed

Every stage has its own branch `aivrelon-<number>` and its own folder in `specs/`. Detailed requirements of a stage are written before it begins. Merging into `main` and a release only with permission.
