# aivrelon-136: what was done

Stages 6–10 of the Prism plan, one commit each, on top of aivrelon-133, 134 and 135.

Limits, so that nothing is taken for more than it is:

- Battle asks an assistant once; it cannot read more files or fix its answer. At most the files the person names are shown.
- The map shows only what a program sends; it was checked with messages built in a test, not with a real OpenTelemetry agent.
- Workflows have six kinds of steps. Drawing steps with the mouse and steps for agents are not there.
- Of the redesign: the start page, the way to the file, the tools on the rail, the new windows, and on 30.12 Settings (a
  list of sections with Find setting, as in the brief), the numbers of a test run and the quiet tabs of the lower panel.
  The editor, Git, the database, the debugger and the services keep their layout in the Prism colours: their panels were
  already where the brief puts them. The app icon stays as it is (asked on 30.12). Not looked at by a person.

## Found by checking it for a long-term release (29.12.2026)

- With a second window open, Undo, Copy and Close from the menu of the editor went to that window. Now only a window in
  front takes them.
- A panel of a plugin lost its cursor when it was drawn again while another program was in front.
- The test of line editing failed only in a full run: the welcome window of a first start stood in front.
- A test compared the output of Java with `JAVA_TOOL_OPTIONS` set.
- Four remarks of the review: the task of a battle was written into the journal; a chosen answer could undo edits made
  after it; a past change was shown against the files of today; old events stayed in a small journal.
- Review by Claude Fable before the release: Stop during the copy still asked the assistants; what a failed assistant
  printed went into the journal; folders named `build`, `out`, `target`, `dist` were missing from copies at any depth; the
  copy "as it was before" kept later hand edits, so it is named for what it does; a pull request without checks could be
  merged; a workflow could not be stopped, and its report step wrote nothing. Also: the map of traces no longer blocks the
  editor and is closed with the program, the start page opens when there is no project, copies can be deleted, the journal
  is locked between programs and hides more kinds of keys, long logs are read from their end.
- Words of other people from GitHub could steer an agent: `--mcp` reads them only with `--allow pulls`; what a page hides
  and what cannot be seen is removed (also for the AI buttons of the Pull Requests tab); the rest is marked as theirs.

## Second review: safety and speed (29.12.2026)

Safety and correctness:

- Looking at a folder runs none of its programs; hooks of a repository and of its submodules are told of.
- Proposals and the journal that came with a folder are not listed.
- Skipped and neutral checks do not count as tested before a merge. Stop ends a copy that is being made; a copy that is
  open in a window is not deleted; the memory of traces is bounded. Changes from forks are built on a Mac too.

Speed:

- Reading the whole project, the colours, the brackets and the analyzer run beside the window; an older answer is dropped.
- The text of the editor is put together once for a change; only the part with other colours is recoloured.
- The compiler reads files in batches on all processors; Git is asked with fewer programs.
- A search index and the symbols are kept in `~/.aivrelon/index`; the open folder is watched (FSEvents on a Mac).
- Files over 8 MiB open read only, line by line.
- The history of saves is written beside the window and kept within 500 MB.
- A watchdog reports freezes; a test keeps slow work out of the window; speed is measured weekly on a Mac.
- The start is prepared during the build (about 1.7 s to 1.1 s to the window on the computer where it was written).

Left out of the speed plan, first (see below what changed on 30.12.2026):

- Proposals and journal entries made by 1.5.0 or earlier are not listed any more: their origin cannot be told.
- Nothing of this was tried by eye in a window, and the watcher and the prepared start were measured on a Mac only.

## Everything that was left (29–30.12.2026)

Asked on 29.12.2026: all that remained of the plans goes into this release. What was done, each with its tests
(`scripts/check.sh --all`: 135 suites, none failed, 11 skipped for programs that are not on this Mac):

- Agents: `scripts/check.sh`, `scripts/new-task.sh`, `scripts/format.sh`, a new `AGENTS.md` and `CLAUDE.md`, `.claude/`
  settings and commands; out-of-date documents fixed; `check.sh` fails when the compilation failed.
- Code plan: 0.1 a fast Linux test job and a format job; 0.2 `-Wunused` for all but parameters; 0.3 scalafmt (same
  bytecode, compared class by class); 0.4 aivrelon-102 brought in, `UiText` removed; 1.1 `Threads`; 1.2 `Processes`;
  1.3 every dropped error has a reason (`Problems.ignore`); 1.4 `Settings`; 2.4 `AiProvider`; 3.1 plugins on a thread of
  their own (API 1.6); 3.2 the plugin API has a version and a list of changes; 3.3 checked, both remarks were fixed.
- Speed: Kotlin files are read side by side (100 large files: 960 → 250 ms); plugins are read beside the window.
- Features: the Tasks panel; Battle reads more files and repairs an answer; the passport marks drift inside one file and
  lists decisions; architecture rules for the public API, new libraries and waiting in reactive code, with marks in
  diffs; workflow steps drawn with the mouse and agent steps; the Live Backend Map checked with a real Java program and
  the OpenTelemetry agent; the vulnerability plugin reads pyproject.toml, yarn and pnpm locks and .NET; MySQL and
  MariaDB beside PostgreSQL, checked on 30.12 against real `postgres:17` and `mysql:8.4` containers in Docker 28.3.2
  (`scripts/check.sh Database`: 6 tests, none skipped); Code → Check Scala Project.
- Screens: pictures of every tool window were made invisibly and looked at; the rail missed the tools of an open
  project, the start page was dark on dark in light themes, the workflow graph was hard to read, Flight Recorder had a
  button outside its window: all fixed. Every window goes through `Ui`, a test keeps it so.
- Found on the way: CSS warnings of the list of words, a flaky panel test, a while loop that the first scalafmt broke,
  fields written and never read, a test that only failed in the Arch container (a zombie child).

Not done, and why:

- tree-sitter: measured first. A key in a Java file of 5,000 lines takes 5 ms (median) and in a huge text 17 ms
  (`AIVRELON_BENCH=1 scripts/check.sh Speed`), so the reason of the speed plan is not there; native libraries for three
  systems in a long-term release would be a risk without a gain. The owner decides.
- A text model of its own (rope) and a GraalVM native image: each rebuilds the base of the program, and the numbers above
  show no need. The owner decides.
- 2.1 components instead of mixins and 2.2 packages with one direction: they move most of the code at once; not begun.
  2.3 is begun (`LanguageSupport`), about 300 places still name languages.
- Merged branches on GitHub were not deleted: the deletion was refused by the safety check of the assistant.
- Not tried by eye beyond the pictures; Windows and Linux only through CI.
