# aivrelon-166: done

What changed:
- `src/forge/AgentChat.scala` (new): `ChatHistory`, the dialog of one project (newest messages kept within 80 000
  characters, a long message keeps its beginning and end, another project starts over); `AgentChat.instructions`, what
  the agent is told per mode; `AgentChat.prompt` (instructions, dialog, context); `locate` (a path is inside the project
  by its real path, so a link that leads out counts as outside), `read`, `list`, `search` (hidden and build folders
  skipped, at most 200 lines); `unfenced` (JSON in a Markdown fence).
- `IdeAssistant.sendPrompt`: every message goes with the dialog. An answer that asks to read, list or search is answered
  in the background and the agent is asked again, at most 12 times per message. Inside the project with code access on
  no question; otherwise `access.permit(..., always = true)`, which asks in Plan only too. Commands, edits, denials and
  readings go into the dialog. A command that is not available (`Proposal.Other`) is located (a program on the PATH, a
  whole path or one inside the project such as `./gradlew`) and always asked about, with the secret warning. "New chat"
  (+) in the panel's header. Stop drops an answer or a reading that is still coming; "Request cancelled." is said once
  (before it could be said twice and the buttons of a newer request were touched).
- `Proposals.parse`: `read`, `list`, `search`, `Other` (when `others`), fenced JSON. `Proposals.instructions` is
  unchanged for plugins, which make one request without a dialog.
- `AiAccess.decideAsking` and `AccessUI.permit(always)`: asked in every mode, a remembered answer only in Partial
  automation. `AiContext.sections`: the context without the message. `aiBusy` also guards the debug agent and review
  comments while a reading runs.
- R5: `ChatStore` keeps the dialog in `.aivrelon/chat.json` (with `.aivrelon/.gitignore`), at most twice what is ever
  sent; saves run on `Threads.io` with a ticket, so a late older save writes nothing. `restoreChat` (called by
  `switchProject` and before a message) loads it and shows it again: the person's words, the answers, and what aivrelon
  did by its first line; a request to read is not shown as JSON.
- After the review of PR 36: `ChatStore.save` shortens each message to 40 000 characters before it counts the total.
  Before, one reading of a file over 160 000 characters (the reader allows 256 KiB) counted whole and left out the
  question and everything before it. `AgentChatTest` R5 saves such a reading and keeps all three turns; the old code
  fails it.
- `WindowRuleTest`: the lookup of a proposed program (`AgentChat.program`) stays out of `IdeAssistant`.
- `docs/guide.md`: AI control describes the dialog, New chat, reading and other commands.

Checks:
- `scripts/check.sh AgentChat AiAccess AppAgentChat AppAgentChatRestore WindowRule`: passed.
- `scripts/check.sh --all`: exit 0, 174 suites, 15 skipped, 277 s, on a machine with no other test run.
  - Earlier runs beside the test runs of aivrelon-167 and aivrelon-168 failed `AiAccessTest` and the start-up of the
    first window suite. The cause is the shared Java preferences: a plain Java program of 200 put, flush and get cycles
    lost 92 writes while two other test JVMs ran, and 0 alone. Rerun alone, `scripts/check.sh AiAccess` passed.
- `scripts/format.sh --test`: all files formatted.

Not checked:
- With the real Claude, Codex and Kimi: only a stand-in CLI answered. Whether each model keeps to the JSON requests is
  up to its instructions; a model that wraps the JSON in text is answered as text.
- The permission dialog for a path outside the project and for other commands was not clicked: `AppSuite` cannot
  answer a modal dialog; `AiAccessTest` checks the decisions behind it.
- Windows: the window test uses a shell script and is skipped there.
- Reading `.aivrelon/chat.json` happens on the window's thread when a project opens; the file is capped at about
  160 000 characters of text, so it stays small.
