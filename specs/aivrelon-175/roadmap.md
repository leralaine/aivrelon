# AI-first roadmap: specifications of the next features

Written on 2027-01-02 from two reviews of the AI mode made with ChatGPT (Codex), the arena of the same day and the code
of `main` at `bff926c`. Each feature below is a specification to start a task from: the problem, the requirements, how it
is checked, and what it needs first. A task copies its part into its own `specs/<branch>/requirements.md` and may
change it there; this page is not updated afterwards.

The identifiers here carry the feature's number (`R-1.2`, `AC-1.2.1` for F1), so that they stay unique across the
page. `Specs` reads only headings `## R-N` with items `- AC-N.M`, so a task that copies a feature renumbers it while
copying: each `R-F.N` becomes a heading `## R-N`, and each `AC-F.N.M` an item `- AC-N.M`. Otherwise the Passport finds
no requirement in the file.

The goal behind all of them (F0): **aivrelon is developed inside aivrelon**. Today the features of aivrelon are made in
the Code tab of the Claude app and in the Codex app. When the roadmap is done, the person can take a task from an idea
to a merged pull request and a new build of aivrelon without leaving it.

## What is there already

| Part | What it gives | Where |
| --- | --- | --- |
| Agent chat | A dialog kept in `.aivrelon/chat.json`; permission requests in Partial mode; free reading of the project in Plan mode | `AgentChat.scala`, `IdeAssistant` (aivrelon-166) |
| Issue to Pull Request | Stages Explore, Propose, Apply, Archive in a working copy; checks apart from publishing; Run checks; bot remarks come back | `Pipeline*.scala` (143, 148, 167, 171, 172) |
| Specs and Feature Passport | `requirements.md` with `R-N`/`AC-N.M`; a verdict per test; `verify` passes only when every criterion is proved | `Specs`, `Passport` (131, 168, 170) |
| Change sets | Changes of several files made as one or not at all, with a journal to take them back | `ChangeSets` (129) |
| Agents and Battle | One task for several assistants, each tried in a copy | `Battle` (136) |
| Flight Recorder, Workflows, Task queue, MCP server | A journal without file texts; steps of checks; what runs now; the project for an outside agent | 129, 130, 136 |

Being built now, in its own session (not specified again here):

- **Local task from a message.** It needs no GitHub issue, keeps one requirements document, the decisions and the
  dialog, and comes back after a restart.
- **IDE / AI switch.** An AI screen with tasks on the left, the dialog in the centre, and Requirements, Changes, Checks
  and Preview on the right.

## Order

| # | Feature | Priority | Needs first |
| --- | --- | --- | --- |
| F1 | Locked criteria: the AI may not weaken its own checks | P0 | — |
| F2 | What a run may do: commands, folders, network | P0 | — |
| F3 | Project recipes: the project's own task, check and build commands | P0 | — |
| F0 | aivrelon inside aivrelon, first pass | P0 | local task, AI screen, F1–F3 |
| F4 | Process and level of control, chosen apart | P1 | local task |
| F5 | One source of requirements with adapters: OpenSpec first | P1 | F4 |
| F6 | What the AI saw: the context of every answer | P1 | local task |
| F7 | Changes by meaning: accept a group, reject another | P1 | AI screen |
| F8 | Limits of automatic fixing and a second opinion | P1 | F1 |
| F9 | Arena: proposals, a judge and the person's decision | P1 | F6, F8 |
| F10 | Swarm: one feature split between many agents | P2 | F3, F7, F8 |
| F11 | Return of the agents: what each one cost and brought | P2 | F6, F10 |

P0 are the three gaps of the review that no task has closed yet (F1, F2) and what F0 needs at once (F3).

---

## F0. aivrelon inside aivrelon

**Problem.** Each step of the person's work today and what aivrelon lacks for it:

| Step today (Claude Code app) | aivrelon now | Missing |
| --- | --- | --- |
| `scripts/new-task.sh`: a worktree, a number, `spec.md` | the pipeline makes its own working copy and branch | the project's own way to start a task (F3) |
| The agent reads `AGENTS.md`/`CLAUDE.md` and follows them | the agent gets the open files and the dialog | project rules sent with every request (R-0.2) |
| Code written by the agent with permissions | Partial mode asks for each write | one task's dialog tied to its working copy (local task) |
| `scripts/check.sh`, its totals and the log | Run checks runs the tests it finds | the project's check command and its summary (F3) |
| Commit, push, PR, CI, review remarks, replies | pipeline, GitHub without the browser | — |
| Merge with the person's permission | the Merge… button asks | — |
| `./build.sh`, a new app | self-update from releases | build this checkout and restart into it (R-0.4) |
| Several tasks at once in sessions | one pipeline run at a time per window | several local tasks side by side (F10 starts from it) |

**Requirements.**

- R-0.1 A task of the aivrelon repository can be done from start to merge in aivrelon alone.
  - AC-0.1.1 A pilot task, of the size of aivrelon-170, goes through every step of the table without the Claude app, the
    Codex app or a terminal outside aivrelon.
  - AC-0.1.2 Every step that fails or needs another program is written as a row of `docs/ide-gaps.md`.
- R-0.2 The agent works by the rules of the project.
  - AC-0.2.1 `AGENTS.md`, or `CLAUDE.md` with what it includes, goes with each request of a task, and is named in the
    context view (F6).
  - AC-0.2.2 A rule file larger than the limit is shortened visibly, never dropped without a word.
- R-0.3 Merging stays the person's decision.
  - AC-0.3.1 No automatic step merges or publishes a release. The Merge… button says when merging publishes a release,
    as `docs/releases.md` describes.
- R-0.4 aivrelon can build its own checkout and start the new build.
  - AC-0.4.1 "Build and restart" runs the project's build recipe (F3). It keeps the running app until the new one
    starts, and goes back to the running app when the build fails.
  - AC-0.4.2 It is offered only for a checkout of aivrelon itself, and asks first, because it replaces the installed
    app.

**Check.**

- A test on `AppSuite` walks the pilot path with a stand-in AI, a stand-in GitHub and a real Git repository.
- Then one real pilot task, with the gaps written down.

---

## F1. Locked criteria

**Problem.** In Apply the AI writes the code and the tests. When a check fails, it gets another round and may make the
check pass by changing what the check expects, removing it or skipping it. The result looks the same as a real fix
(review, P0 "the AI may change how its work is judged").

**Requirements.**

- R-1.1 The criteria and their checks are fixed before the code.
  - AC-1.1.1 When requirements are approved, the task records, for each criterion, its test identifiers and their
    result on the base version. A new test that fails on the base version is expected.
- R-1.2 A weaker check stops the automatic acceptance.
  - AC-1.2.1 A round that removes a test linked to a criterion, marks it skipped or ignored, or changes an assertion's
    expected value puts the task in "Needs your decision". It shows the diff of the test next to the criterion.
  - AC-1.2.2 After the person approves such a change, the criterion's record says so, with the commit.
- R-1.3 Changes to checks are shown apart.
  - AC-1.3.1 The Changes tab lists changes to test files separately from changes to the code.

**Check.** PipelineWorkTest: a stand-in AI that deletes the assertion for one criterion gets "Needs your decision" while
the remaining tests pass. One that fixes the code gets through.

---

## F2. What a run may do

**Problem.** The working copy protects the files of the project, but not what the code run by the checks can do. It
may write outside the copy, reach the network or read the environment. The person cannot see what the model may do and
what aivrelon does on its behalf (review, P0).

**Requirements.**

- R-2.1 Every run of a task has a declared scope: folder, command, network, environment variables.
  - AC-2.1.1 The scope is shown before the first run of a task and kept in the task.
  - AC-2.1.2 Installing dependencies, touching outside services and publishing are asked for apart.
- R-2.2 The scope is enforced where the system can, and said where it cannot.
  - AC-2.2.1 On macOS the run goes through the system sandbox profile. On Linux it goes through a namespace sandbox
    when one is installed. A test writing outside the copy fails with a clear message.
  - AC-2.2.2 Where no sandbox is available (Windows, or none installed), aivrelon says so before the run. The person
    may go on without it.
- R-2.3 Text of the repository, logs and answers is data.
  - AC-2.3.1 A command found in a file, a log or an answer never runs without the person's approval.

**Check.** A test project whose check writes to a file beside the copy: with the sandbox, the file is not written and
the run names the reason. Without one, the warning comes before the run. Through `Processes` only.

---

## F3. Project recipes

**Problem.** aivrelon finds tests by itself. A project like aivrelon has its own commands for these steps:

- `scripts/new-task.sh` starts a task;
- `scripts/check.sh` checks, and its last line names the log;
- `scripts/format.sh` formats;
- `build.sh` builds.

Without them, a task made in aivrelon does not follow the project's rules.

**Requirements.**

- R-3.1 A project can name its commands for these steps: start a task, check, check everything, format, build.
  - AC-3.1.1 They are read from `.aivrelon/recipes.toml` of the project, in Git. Without the file, aivrelon proposes
    recipes found in `AGENTS.md` or `README`, and the person confirms them.
  - AC-3.1.2 A recipe runs through `Processes` in the task's working copy, with the scope of F2.
- R-3.2 The result of a check recipe is read as a result.
  - AC-3.2.1 The exit code decides pass or fail. The output shown is its end, with a link to the full log.
  - AC-3.2.2 A recipe may give a pattern for test names and results. Then the Passport links criteria to those names.
- R-3.3 A long recipe runs beside the window.
  - AC-3.3.1 It shows in the task queue and can be stopped. Two full checks of one project never run at once, because
    tests share Java preferences.

**Check.** RecipesTest on a temporary project with a shell-script recipe that passes, fails and hangs (stopped). A
pipeline test where apply uses the check recipe instead of the found tests.

---

## F4. Process and level of control, chosen apart

**Problem.** The first concept mixed two decisions: how much control the person wants, and in what format the project
keeps its requirements (review, section 5).

**Requirements.**

- R-4.1 The level of control is a setting of the project, and a task may override it.
  - AC-4.1.1 There are three levels:
    - **Fast**: a short clarification, then the code. Assumptions are shown and not asked.
    - **Approved**: requirements and plan are approved before the code.
    - **Step by step**: every significant action is approved.
  - AC-4.1.2 Each level shows its stages before the task starts.
- R-4.2 Questions are asked only where the answer changes the result.
  - AC-4.2.1 The AI studies the project first. It asks only about behaviour, compatibility, data access or cost. Each
    question shows what each answer would change, with a default.
  - AC-4.2.2 At most one open question at a time. The others wait in a list the person can see.
- R-4.3 The format of requirements is the project's (F5), the same at every level.

**Check.** PipelineTest: Fast skips the approval of requirements and records its assumptions. Approved waits. Step by
step waits before each write.

---

## F5. One source of requirements, with adapters

**Problem.** Projects keep specifications in different tools:

- OpenSpec keeps the truth in `openspec/specs/` and proposed changes in `openspec/changes/<change>/`, with deltas of
  added, modified and removed requirements. It archives a change by merging its deltas.
- GitHub Spec Kit goes constitution → specify → clarify → plan → tasks → analyze → implement. The constitution is in
  `.specify/memory/constitution.md`.
- Kiro keeps `requirements.md` (user stories and criteria in EARS), `design.md` and `tasks.md` in
  `.kiro/specs/<feature>/`, and rules in `.kiro/steering/`.
- BMad hands planning documents (PRD, architecture) to story files for a developer agent.

aivrelon itself has two ways to describe one task: `Specs` and the pipeline's `spec.md`/`tasks.md` (review, section 5).

**Requirements.**

- R-5.1 A task has exactly one document where its requirements are edited. Every other view refers to it.
  - AC-5.1.1 The pipeline's propose stage writes its requirements into the format of the project, not into a second
    file.
- R-5.2 An adapter maps a format to criteria with stable identities.
  - AC-5.2.1 The built-in adapter is `Specs`. The first outside adapter is OpenSpec: it reads `openspec/specs` and the
    deltas of a change, writes a change, and archives it the way OpenSpec does.
  - AC-5.2.2 An outside edit of the document is found. The diff is shown, criteria keep their identity, and only the
    linked checks become out of date.
  - AC-5.2.3 What an adapter cannot carry over is named, never dropped.
- R-5.3 A project that already uses a format is offered it. With several formats, the person chooses.
- R-5.4 Spec Kit and Kiro adapters follow, passing the same tests as OpenSpec. BMad only if someone asks for it.

**Check.** OpenSpecTest on a copy of a small OpenSpec project: change one scenario through aivrelon, then edit it
outside. The criterion keeps its identity, only its checks are out of date, and there are never two diverging versions.
The adapter does not need the `openspec` program; if it runs it, it goes through `Processes`.

---

## F6. What the AI saw

**Problem.** For a feature, the active file and the dialog are not enough, and the person cannot see what went into an
answer. A part that did not fit is left out silently (review, P1).

**Requirements.**

- R-6.1 Every answer of a task keeps a list of what was sent: files with their versions, project rules, criteria,
  results of runs, and the part of the dialog.
  - AC-6.1.1 A "Context" view beside the answer shows it. What was shortened or left out is marked.
- R-6.2 Facts and assumptions are apart.
  - AC-6.2.1 The AI's plan marks what it found in the project (with file and line) and what it assumed.
- R-6.3 Secrets never go out.
  - AC-6.3.1 What the secret filter of aivrelon-105 removes is shown as removed in the context view.
- R-6.4 Changing the model keeps the task.
  - AC-6.4.1 After a restart and a change of model, the next request carries the approved decisions and the current
    material, and goes on from the first check that did not pass.

**Check.** A test with a stand-in AI that reads the request: the rules, the criteria and the marks of shortening are in
it, and the context view lists the same. The restart and model-change scenario of the review's pilot list.

---

## F7. Changes by meaning

**Problem.** `ChangeSets` applies a change of several files as one. A feature has parts, such as "search by synonyms",
"showing the result" and "the checks", that the person wants to accept apart (review, P1).

**Requirements.**

- R-7.1 A proposal is split into groups by meaning, each with its files and hunks.
  - AC-7.1.1 A group can be accepted, rejected, or remarked on a line. Dependencies between groups are shown before a
    partial accept.
- R-7.2 A hand edit is never lost.
  - AC-7.2.1 A file edited by hand while the AI prepared a proposal is a conflict. The hand edit stays, and the part
    that touches it is prepared again.
- R-7.3 Checks run on what was accepted.
  - AC-7.3.1 After a partial accept, the checks and the commit take exactly the accepted set.

**Check.** ChangeSetsTest: two groups, one accepted; the file of the other is unchanged; the checks see only the first.
A hand edit during a proposal keeps its text.

---

## F8. Limits of automatic fixing, and a second opinion

**Problem.** A round of fixes may repeat one error without end. It may also keep rewriting working code because a
dependency is missing (review, P1).

**Requirements.**

- R-8.1 A task has limits: rounds, time and tokens.
  - AC-8.1.1 The limits come from the level of control (F4) and can be changed per task. Reaching one stops the task
    with what was tried.
- R-8.2 Kinds of failure are told apart: an error of the code, a missing dependency, a broken build, a flaky test.
  - AC-8.2.1 The same failure twice in a row stops the rounds and names its kind. A missing dependency never leads to a
    rewrite of the code.
  - AC-8.2.2 A test that passes and fails on the same version is marked flaky, and is not counted as proof.
- R-8.3 A second model can review a risky change.
  - AC-8.3.1 It gets the criteria, the changes and the results. It must name a criterion, a file and a way to
    reproduce. An answer without them is not shown as a finding.
  - AC-8.3.2 Agreement of two models is never shown as proof.

**Check.** PipelineWorkTest: two identical failures for a missing module stop apply with "missing dependency" and no
change to the code. A stand-in reviewer without a reproduction gives no finding.

---

## F9. Arena: proposals, a judge and the person's decision

**Problem.** On 2027-01-02 the open questions of the pipeline were decided by an arena run by hand in the Claude app:

- three assistants, each with its own stance (strict, flow, minimal), answered the same brief;
- a judge checked their claims against the code, found two false premises, and took the best of each;
- the person got one verdict with its reasons, and approved it, rejected it (everything redone) or edited points.

Agents and Battle compares code answers. It has no judge, and it has nothing for design decisions.

**Requirements.**

- R-9.1 An arena takes a brief: questions, the code it concerns, and stances.
  - AC-9.1.1 Each contestant answers apart, in a read-only copy. It does not see the others.
- R-9.2 A judge decides, and corrects on its own.
  - AC-9.2.1 The judge checks every factual claim against the code and marks false premises with file and line.
  - AC-9.2.2 The verdict says, for each question, what is proposed, why, and which contestant each part comes from.
    Choices left open get the judge's pick, marked as a pick.
- R-9.3 The person decides: approve, reject (the arena runs again, with the reason), or edit points.
  - AC-9.3.1 An approved verdict becomes tasks with requirements (local tasks), one per independent part. Nothing is
    built before the approval.
- R-9.4 The arena keeps a record: the brief, the answers and the verdict, in the task, under the Flight Recorder's rule
  that no secrets go out.

**Check.** ArenaTest with stand-in contestants, one of which states a wrong fact about a file: the judge marks it, and
the verdict does not use it. Reject runs again with the reason in the brief. Approve makes one task per part.

---

## F10. Swarm: one feature split between many agents

**Problem.** A feature with independent parts waits for one agent to do them one after another. Claude Code has
experimental agent teams, a lead with teammates in worktrees, and community tools run one worktree per subtask. Both
are outside aivrelon, and they do not know its criteria or its checks. For most tasks one agent is enough; a swarm pays
only when the parts are independent.

The picture: one coordinator, the "overmind", and many small agents with one job each, the "drones". They share one
map of what is known, the "creep". The swarm grows only as far as its supply (the budget) allows.

**Requirements.**

- R-10.1 The coordinator splits a feature by its tasks and criteria into a graph of subtasks.
  - AC-10.1.1 A subtask names its criteria, the files it may change, and what it needs from others. Two subtasks that
    may change the same file are not run at once.
  - AC-10.1.2 With fewer than two independent subtasks, the swarm is not offered, and one agent does the task.
- R-10.2 Each worker has a role and a working copy of its own.
  - AC-10.2.1 There are five roles: explorer (reads, writes facts), implementer, test writer, reviewer (F8) and fixer.
    A role limits the tools: an explorer never writes code, and a reviewer never changes files.
  - AC-10.2.2 Workers run through `Threads` and `Processes`, each in its own copy (as Battle does), under the scope of
    F2.
- R-10.3 Workers share one board, the task store, not each other's dialogs.
  - AC-10.3.1 Facts with their source, decisions of the person, and the state of each subtask are on the board. A
    worker reads the board, not the others' dialogs.
- R-10.4 The swarm has a supply: at most N workers at once, a token budget and a time budget.
  - AC-10.4.1 Reaching the supply stops new workers, lets running ones finish, and shows the remaining subtasks.
  - AC-10.4.2 The AI screen shows the swarm: each subtask's state, role, cost so far, and the criterion it serves.
- R-10.5 The parts come together, then are checked as one.
  - AC-10.5.1 Finished subtasks are merged into one integration branch of the task. A conflict stops that merge and
    goes to a fixer or to the person. The checks and the Passport run on the integration branch.
  - AC-10.5.2 The person approves once, on the whole, with every part listed. Publishing stays a separate step.

**Check.**

- SwarmTest with stand-in workers on a real Git repository. A feature with three independent subtasks runs them at once,
  two at most with a supply of two, then merges and checks them. A subtask that touches a file of another waits.
- A conflict goes to the fixer.
- A feature with one subtask is done without a swarm.

---

## F11. Return of the agents

**Problem.** Nobody can see what an agent costs and what it brings. For a swarm, a battle or a second opinion, the
person cannot decide whether the extra agents pay off.

**Requirements.**

- R-11.1 Each task keeps, per agent and role: tokens or cost as the provider reports them, time, rounds, and the outcome.
  The outcome is one of: accepted, rejected, reverted later, or "the checks caught it".
  - AC-11.1.1 A provider that reports nothing is shown as unknown, not as zero.
- R-11.2 A report per project and period compares processes, models and roles on the same measures:
  - time of the person until an accepted result;
  - share of tasks that passed independent checks;
  - number of clarifications;
  - cost.
- R-11.3 Three counts are kept apart and must stay at zero: false green statuses, lost hand edits, and publishing
  without permission. Any non-zero count is shown first.

**Check.** A test that drives two tasks with stand-in providers, one reporting tokens and one not. The report shows the
sum and "unknown". A forced false green shows first.

---

## Pilot

The review's seven scenarios are the pilot for F0–F8. They are run on aivrelon itself and on one outside project, and
compared with the current assistant on the same base versions:

1. an ambiguous feature across several files;
2. a bug that needs a reproducing test first;
3. a change of a shared function that touches criteria already proved;
4. a hand edit against an answer of the model;
5. a break after applying, then going on with another model;
6. a project without GitHub, with a skipped test and a manual criterion;
7. an OpenSpec change in the middle of a task.

The results go into F11's report. The three zero counts of R-11.3 are the pass condition.

## Sources

- `aivrelon-ideas.md` and `aivrelon-ai-review.md`: the two reviews of 2027-01-02, kept outside the repository. Their
  conclusions are restated above.
- [GitHub Spec Kit](https://github.github.com/spec-kit/) and its
  [quick start](https://github.github.io/spec-kit/quickstart.html)
- [OpenSpec](https://github.com/Fission-AI/OpenSpec) and its
  [concepts](https://github.com/Fission-AI/OpenSpec/blob/main/docs/concepts.md)
- [Kiro specs](https://kiro.dev/docs/specs/)
- [BMad Method](https://docs.bmad-method.org/start/how-bmad-works/)
- [Claude Code agent teams, a write-up](https://addyosmani.com/blog/claude-code-agent-teams/)
