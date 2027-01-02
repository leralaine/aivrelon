# aivrelon-176: What the AI saw and project rules (F6, R-0.2)

Problem: the assistant and the Issue to Pull Request pipeline send the AI the open file, the dialog and the files it
asks for, but nobody can see what went into an answer. A file that did not fit is dropped silently (the pipeline's
`prompt` skips it without a word), the project's rules (`AGENTS.md`, `CLAUDE.md`) are never sent, a secret in a file
goes out as it is, and after a restart or a change of model the AI has to find again what was already decided and
which check failed. F6 and R-0.2 of the AI-first roadmap (`specs/aivrelon-175/roadmap.md` on `aivrelon-175`).

What changes (requirements in `requirements.md`):

- `ProjectRules` finds the project's rules: `AGENTS.md`, and `CLAUDE.md` with its `@path` includes (inside the project,
  at most five levels, each file once). They go with every request of the assistant and of every pipeline stage. Above
  the limit they are shortened visibly (beginning and end kept, a mark in the text), never dropped; an include that
  cannot be read is named.
- `SentContext` is the list of what one request carried: each part with its kind (rules, file, criteria, run result,
  dialog, decisions, request, other), its name, its version (Git's blob id of the text sent, or "unsaved"), its size,
  and whether it went whole, shortened or was left out, with the reason. `ContextPack` builds a request from parts and
  makes the list at the same time, so the two cannot differ.
- `SecretFilter` takes out what looks like a password, a key or a token before anything is sent, and the list names
  each removal (what kind, which line), never the value.
- The assistant keeps the list with every answer (in `.aivrelon/chat.json`, so it survives a restart); a "Context"
  button under the answer opens `ContextView`, a reusable component that lists the parts with their marks. The
  pipeline keeps the list of the last request of each stage in the run, and its window shows it with the same view.
- Plans mark facts apart from assumptions: the assistant in Plan mode and the Explore and Propose stages are told to
  write `Fact: … (path:line)` and `Assumption: …`; `PlanMarks` reads them and checks each place against the project. A
  fact whose file or line is not there is shown as unproved. The answer and the stage show the marks.
- Going on after a restart and another model: every pipeline request carries a "Where the task stands" part built
  from the run alone (the stages the person approved, the remarks answered, the decisions taken) and the first check
  that did not pass, and tells the AI to go on from there. The assistant pins the actions the person approved, so they
  stay in every request after the dialog grew or the model changed.

How we check: `ProjectRulesTest`, `SentContextTest` (pack, secret filter, JSON round trip, plan marks),
`AgentChatTest` (the prompt carries the rules and the list names them), `PipelineWorkTest` (a stand-in AI reads the
request: rules, criteria, a left-out file, the marks; the stage keeps the same list; after a new `Store` and another
provider the request carries the decisions and the failed check), `AppContextViewTest` on `AppSuite` (the Context
button under an answer lists the rules, the file and a removed secret). `scripts/check.sh` with these suites, then
`scripts/check.sh --all`.
