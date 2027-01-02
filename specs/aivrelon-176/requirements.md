# aivrelon-176: requirements

Copied from F6 and R-0.2 of the AI-first roadmap (`specs/aivrelon-175/roadmap.md`), numbered for this task.

## R-1 The agent works by the rules of the project (roadmap R-0.2)

- AC-1.1 `AGENTS.md`, or `CLAUDE.md` with what it includes, goes with each request of the assistant and of every
  pipeline stage, and is named in the Context view.
- AC-1.2 A rule file larger than the limit is shortened visibly, never dropped without a word. An include that cannot
  be read, or that points outside the project, is named.

## R-2 Every answer keeps what was sent (roadmap R-6.1)

- AC-2.1 Each answer of the assistant and each request of a pipeline stage keeps a list of what was sent: files with
  their versions, project rules, criteria, results of runs, and the part of the dialog.
- AC-2.2 A "Context" view beside the answer shows it. What was shortened or left out is marked, with the reason.
- AC-2.3 The list survives a restart (the dialog file and the run file keep it).

## R-3 Facts and assumptions are apart (roadmap R-6.2)

- AC-3.1 The AI's plan marks what it found in the project, with file and line, and what it assumed. A fact whose file
  or line is not in the project is shown as unproved.

## R-4 Secrets never go out (roadmap R-6.3)

- AC-4.1 A secret in a part is taken out before the request is sent, and the Context view shows it as removed (its kind
  and line, never its value).

## R-5 Changing the model keeps the task (roadmap R-6.4)

- AC-5.1 After a restart and a change of model, the next pipeline request carries the approved decisions and the
  current material, and goes on from the first check that did not pass.
- AC-5.2 The assistant keeps the actions the person approved in every request, also after the dialog outgrew its limit
  or the model changed.
