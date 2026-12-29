# aivrelon-136: what was done

Stages 6–10 of the Prism plan, one commit each, on top of aivrelon-133, 134 and 135.

Limits, so that nothing is taken for more than it is:

- Battle asks an assistant once; it cannot read more files or fix its answer. At most the files the person names are shown.
- The map shows only what a program sends; it was checked with messages built in a test, not with a real OpenTelemetry agent.
- Workflows have six kinds of steps. Drawing steps with the mouse and steps for agents are not there.
- Of the redesign: the start page, the way to the file, the tools on the rail and the new windows. The other screens of
  the brief keep their layout with the Prism colours.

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

Left out of the speed plan:

- tree-sitter: it needs new native libraries for three systems; the owner decides.
- A text model of its own (rope) instead of that of the editor, and a GraalVM native image: each rebuilds the base of
  the program and does not belong in a long-term release.
- Kotlin files are still parsed one after another; plugins are still read on the window's thread at start.
- Proposals and journal entries made by 1.5.0 or earlier are not listed any more: their origin cannot be told.
- Nothing of this was tried by eye in a window, and the watcher and the prepared start were measured on a Mac only.
