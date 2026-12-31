# 3. A plugin with a script

A script is needed when the plugin has to calculate something itself, watch a file, change text or show a panel. Any language will do. Here it is Python.

## How it works

aivrelon starts the script and sends it events, one per line. The script prints actions, also one per line. Both are JSON.

```text
aivrelon → {"event":"command","command":"count","file":"src/a.py","text":"...", ...}
script   → {"do":"message","text":"12 words"}
script   → {"do":"done"}
```

**The main rule: after every event print `{"do":"done"}`.** Only then does the next one come. If you wait longer than 10 seconds, the script is stopped.

## Word counter

`plugin.json`:

```json
{
  "$schema": "./plugin.schema.json",
  "id": "word-count",
  "name": "Word count",
  "version": "1.0.0",
  "api": 1,
  "description": "Counts words while you type.",
  "main": "main.py",
  "events": ["opened", "changed"],
  "permissions": ["files.read"],
  "commands": [
    { "id": "count", "title": "Count words", "show": ["toolbar", "search"] }
  ]
}
```

`main.py`:

```python
import json
import sys


def send(**action):
    print(json.dumps(action), flush=True)


for line in sys.stdin:
    event = json.loads(line)
    words = len(event["text"].split())
    send(do="panel", title="Word count", show=event["event"] == "command", items=[
        {"type": "text", "style": "title", "text": f"{words} words"},
        {"type": "text", "style": "muted", "text": event.get("file", "No file")},
    ])
    send(do="done")
```

Install the folder. A panel button appears on the left, and the number changes while you type.

## What is important to know

- **Permissions.** The text of a file arrives only if `permissions` has `files.read`. To change text you need `files.write`, to ask AI `ai`, to run programs `run`.
- **Events.** The script always learns about commands and the panel. About opening, changing and saving a file and about the selection only if you list them in `events`.
- **Panel.** Send it whole every time. What a person types into a field is not lost.
- **Editing a file.** Return the `version` from the event together with the new text: `send(do="edit", text=new, version=event["version"])`. If something else was typed meanwhile, the edit is skipped.
- **Answers.** Add an `id` to an action, and the result comes as an `answer` event with the same `id`. This is how the AI's answer arrives.
- **Questions to AI.** Only after an action of a person, one at a time and no more than five in a row.
- **Files of the script.** It runs in the folder of the installed plugin and may keep its data there. An update leaves alone the data that the script has made or changed. If the author has changed the same file too, the plugin gets the new one, and the old one lies in `.old-data`. Keep data in files that are not programs (`.json`, `.txt`, `.db`): a `.js` or `.py` file that did not come with the plugin, or was changed, goes to `.old-data` with every update. Removing the plugin deletes its data as well. A program that something else than aivrelon has changed there runs only after a new question.
- **Errors.** Everything the script prints that is not JSON goes to the **Logs** tab. After the second failure within 10 minutes the plugin is turned off; the reason is shown in **Settings → Plugins**.

## Checking

The check runs the script on a trial file and presses each of its buttons once. It does not run programs or AI. Of the variables of your environment it passes on only the ordinary ones, such as `PATH` and `HOME`: what the script prints may be sent to an AI later.

```bash
/Applications/aivrelon.app/Contents/MacOS/aivrelon --check-plugin ~/my-plugin
```

On Windows give the folder you chose when installing aivrelon. The result appears in `check.txt`:

```powershell
Start-Process -Wait "C:\path\to\aivrelon\aivrelon.exe" -ArgumentList "--check-plugin", ".", "check.txt"; Get-Content check.txt
```

If all is well, the last line is `OK`.

Next, look at the examples [todo-list](../../examples/plugins/todo-list/main.py) in Python and [tidy-text](../../examples/plugins/tidy-text/main.js) in JavaScript. All events and actions are in the [reference](reference.md).
