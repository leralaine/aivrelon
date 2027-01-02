# aivrelon-166: Agent chat: dialog history, permission requests, reading in plan mode

Problem: every message of the assistant starts the CLI once, in an empty temporary folder, with no tools and none of
the earlier messages, so the agent does not know what was said a minute ago. It may only answer with one action the
person named word for word, from a short list of commands, so in Partial automation it never asks for anything. In
Plan only it is told not to act at all, so it cannot even look at the project: it sees the open file and nothing else.

What changes:

- R1. History. The assistant keeps the dialog of the open project (the person's words, the answers and what aivrelon
  did) and sends it with every message, newest kept first within a size limit. "New chat" in the panel's header starts
  over; another project starts over too.
- R2. Reading. In every mode, Plan only included, the agent may ask aivrelon with one JSON reply to `read` a file,
  `list` a folder or `search` the project for a literal text. aivrelon answers and asks the agent again, at most 12
  times for one message. Inside the project it needs no permission (when code access is on); a path outside the project
  is read only after the person allows it in the permission dialog, in Plan only too. Symbolic links that lead outside
  count as outside.
- R3. Asking. Outside Plan only the agent is told that aivrelon shows every action to the person and asks for
  permission, so it proposes a command or an edit when the task needs one instead of saying it has no tools. A command
  that is not among the available ones may be proposed too: it is always shown for a decision, in Full automation too,
  with a warning when an argument looks like a secret; Partial automation remembers it by its exact arguments.
- R4. What happened (read, command started, edit applied or denied) goes into the history, so the next answer knows it.
  A JSON action wrapped in a Markdown code fence is still understood.
- R5. The dialog survives a restart and a change of the model: it is kept in the project's `.aivrelon/chat.json`
  (ignored by Git, written in the background) and comes back into the panel when the project opens.

The CLI still runs without tools of its own: aivrelon reads and acts for it, so what it may touch stays decided here.

How we check: `AgentChatTest` (new: history limits, path inside/outside with links, read/list/search, instructions per
mode, fenced JSON), `AiAccessTest` (asking for commands that are not listed), `AppAgentChatTest` (new, on `AppSuite`:
a stand-in CLI reads a file, then answers with what it read and with the earlier message), `AppAgentChatRestoreTest`
(new: a kept dialog comes back into the panel); `scripts/check.sh --all`.
