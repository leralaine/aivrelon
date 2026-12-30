Rules shared by all AI assistants:

@AGENTS.md

## Claude Code

- `/check` runs `scripts/check.sh`, `/new-task <title>` runs `scripts/new-task.sh`.
- One session per task. After a merge or a hand-over, start a new session or `/clear`: context that piles up is paid for on
  every call.
- A picture costs far more than text. To learn what a window shows, read its accessibility tree or write a test; take a
  screenshot only to judge how something looks.
- A search over many files goes to a subagent (`Explore`); the main conversation gets the answer, not the files.
