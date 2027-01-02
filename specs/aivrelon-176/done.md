# aivrelon-176: done

What changed (requirements in `requirements.md`):

- R-1 (roadmap R-0.2). `ProjectRules` finds `AGENTS.md` and `CLAUDE.md` with its `@path` includes (outside code, inside
  the project, five levels, each file once; the top of the Git repository when the project folder has none). They go
  with every request of the assistant (chat and debug agent) and of every pipeline stage, first after the instructions.
  Above 40,000 characters each file keeps a fair share, its beginning and end with a mark; a missing include, one that
  leads out of the project or into the home folder is named in the request and in the list.
- R-2 (R-6.1). `SentContext` is the list of what one request carried; `ContextPack` builds the request text and the
  list together. Each part has its kind, name, version (Git's blob id of the text), size and fit (whole, shortened,
  left out) with the reason. The assistant keeps it with every answer in `.aivrelon/chat.json`; readings of files keep
  the file and its version, so the list names the files read in the dialog and marks those whose reading fell out of
  the dialog. A pipeline stage keeps the list of its last question in the run (`Step.context`). `ContextView` is one
  reusable component: the **Context · …** button under an answer, and under the stage's text in the Issue to Pull
  Request window. The pipeline no longer drops a file that does not fit silently: it is left out with a mark in the
  question and in the list, never cut (the AI writes whole files back).
- R-3 (R-6.2). The assistant and the Explore and Propose stages are told to write `Fact: … (path:line)` and
  `Assumption: …`. `PlanMarks` reads them and proves a fact by its file and line in the project. Under an answer they
  are listed (a proved fact opens its place, an unproved one says why); a stage's words and journal say how many facts
  were proved, which were not, and how many assumptions.
- R-4 (R-6.3). `SecretFilter` (the patterns of aivrelon-105's `SecretLook` and the Flight Recorder) replaces keys,
  private key blocks, passwords in addresses, bearer tokens, quoted secrets, secret variables and settings by
  `[secret removed]` in every part, the dialog included. The list names each removal by kind and line. A pipeline
  answer that gives back a line with the mark unchanged gets the value back (`SecretFilter.restore`); one that changed
  such a line goes back to the AI, so a secret is never overwritten by the mark. Lines that look alike once cleaned
  but held different values come back in their order, only when the answer keeps as many of them; otherwise the
  answer goes back too. A line with the mark that the file did not have as it is counts as a lost secret, so a
  literal mark elsewhere cannot cover it. An edit of the assistant whose `before` has the mark finds its place by the
  text around it and keeps the value (`SecretFilter.locate`); a masked line of `after` takes the value of the line of
  `before` that reads the same, so reordered settings keep their own values; an edit whose place is not found once,
  or whose masked line reads like no line of `before`, is skipped.
- R-5 (R-6.4). Every pipeline question carries "Where the task stands", built from the run alone: stages the person
  approved (with the time), cleared stages, the person's remarks and how they were settled, and the first check that
  did not pass, with "go on from this check" first. The last failed check is kept in `Step.failed`, through Redo and a
  restart, and cleared when a check passes. The assistant keeps the actions the person approved ("Approved: …" turns)
  in every request, also past the dialog's limits (up to 50 beyond the last 200 messages are kept in the file).

Checks:

- `scripts/check.sh ProjectRulesTest SentContextTest AgentChatTest PipelineTest PipelineWorkTest PipelineWindowTest`
  — passed.
- `scripts/check.sh AppContextViewTest AppAgentChatTest AppAgentChatRestoreTest` — passed (one earlier run of the three
  together failed in `AppAgentChatRestoreTest.beforeAll`, "the project is opened", while other sessions ran their full
  suites; it passed alone and together on the next runs).
- `scripts/check.sh --all` under the shared lock: exit 0, 180 suites, on 6774aff (the last review fix but one). On
  45caa97 (one regex more) four suites failed in the start-up of the window or in saved settings
  (`AppContextViewTest`, `AppTabsTest`, `PluginTest`, `LaunchTest`) while other sessions ran tests at the same time;
  `scripts/check.sh AppContextViewTest AppTabsTest PluginTest LaunchTest` under the lock then passed.
- Linux CI of GitHub: green on every push.
- Codex review: six rounds, every remark fixed and answered. The last commit was not reviewed: Codex reported that
  its usage limit for code reviews was reached.

Not checked or left for later:

- The real window was not opened (AGENTS.md rule 5); the Context view was checked on `AppSuite` and by its text.
- Decisions of a local task (aivrelon-173, not merged yet) are not in "Where the task stands": when it lands, its
  `run.decisions` should be added to `PipelineWork.standing` and its dialog (`run.chat`) recorded as a `Dialog` part.
- The Battle, the arena and `--cli`/`--mcp` do not send project rules; F6 names the assistant and the pipeline.
- A new file whose own text says `[secret removed]` is refused by the pipeline (it cannot tell that mark from a lost
  secret); an existing file that says it can be edited.
- `SecretFilter` works from patterns: keys of known shapes, private key blocks, passwords in addresses, bearer
  tokens, values of names that say password, secret, token or key (quoted, with escapes and either quote, or as a
  variable or setting). A secret in no such shape, such as a bare random string under an unrelated name, still goes
  out; the Codex rounds of this PR kept widening the patterns (spaces, escapes, bare `PASSWORD=`).
- Criteria are those of the task's own `specs/<branch>/requirements.md`; the assistant has no task and sends none.
