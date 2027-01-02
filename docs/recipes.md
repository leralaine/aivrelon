# Project recipes and what a run may do

A project names its own commands for the steps of a task in `.aivrelon/recipes.toml`, kept in Git (aivrelon-178). The
rest of `.aivrelon/` stays out of Git: its `.gitignore` is `*` and `!recipes.toml`.

```toml
[start]
command = ["scripts/new-task.sh", "{title}"]

[check]
command = ["scripts/check.sh", "{tests}"]
network = true
writable = ["~/.cache", ".scala-build"]
log = 'log=(\S+)$'
tests = '^\s*(?<result>==> X|==> s|\+) (?<name>.+?) +[0-9.]+s'
suite = '^(?<suite>forge\.[A-Za-z0-9_]+):$'

[check-all]
command = ["scripts/check.sh", "--all"]

[format]
command = ["scripts/format.sh"]

[build]
command = ["./build.sh"]
windows = ["build.cmd"]
full = true
```

The steps are `start`, `check`, `check-all`, `format` and `build`. Each takes:

| Key | What it means |
| --- | --- |
| `command` | The words of the command, never a line for a shell. A string is split into words as a person writes them. `{title}` becomes the title you type (start), `{tests}` the names of the test files the Feature Passport runs (nothing otherwise). |
| `windows` | The command on Windows, when it differs. |
| `minutes` | How long it may run before it is stopped; 30 by default. |
| `full` | A run of every test. Two full runs of one project, its worktrees and working copies included, never run at once, because tests share the Java preferences of the person. `check-all` is always full. |
| `network` | The run may reach the network beyond this computer. Closed by default. |
| `writable` | More folders the run may write in, besides its folder and the temporary folders; `~` is the home folder, a relative path is in the project. |
| `environment` | More variables the run gets, besides the usual ones (PATH, HOME, JAVA_HOME and the like); `LC_*` names a group. |
| `asks` | `install`, `outside` or `publish`: asked for every time, besides what the words of the command show (`npm install`, `curl`, `git push`…). |
| `log` | A pattern whose first group, in the end of the output, names the log the recipe writes itself. |
| `tests`, `suite`, `passed`, `failed`, `skipped` | A pattern that finds a test in a line (groups `name` and `result`, and `file` or `suite` when the line has them), one for the line that names the suite of the lines after it, and the result words. The Feature Passport then links criteria to these names. |

## Approval

A recipe is a command found in a file, so it never runs before you approved it. Approval goes recipe by recipe: a
recipe that changed in any key is asked about again, the others stay approved. **Tools → Project Recipes** shows a file
with a new or changed recipe whole, with **Approve these recipes**. Recipes you saved from the proposals there are
approved as you saved them. Allowing tests in **Issue to Pull Request** approves the check recipe it shows, and no other.
In the pipeline a check recipe that is not approved stops apply and asks the AI nothing. A check recipe that asks for
other rights than the scope a task accepted (network, writable folders, variables) stops that task's checks until tests
are allowed again and the new scope is shown.

## The scope of a run

Every run of a task has a scope: its folder (the working copy), its commands, the network and its variables. It is shown
before the first run of a task (**Allow tests** in Issue to Pull Request, the question before a recipe runs) and kept in
the task.

- On macOS the run goes through `sandbox-exec` with a profile that lets it write only in its folder, the folders of
  `writable` (made first when they are not there) and the temporary folders, and, without `network`, reach only this computer.
- On Linux it goes through bubblewrap (`bwrap`) when it is installed and may make namespaces: the system read-only, the
  same folders writable, `--unshare-net` without `network`.
- On Windows, or without a sandbox, aivrelon says so before the run, and you may go on without one.
- The variables are cut to the declared ones everywhere, with or without a sandbox: a token of yours does not reach the
  code of the task.

A run the sandbox held ends with words that say so and name `writable` and `network`. A build server started inside the
sandbox keeps its sandbox; stop it when a later run needs more.
