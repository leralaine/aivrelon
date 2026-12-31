# Reference

The tables below are made from the same format description by which aivrelon checks plugins.

<!-- format:start -->
### plugin.json

| Field | Value | Required | Meaning |
|---|---|---|---|
| `$schema` | text |  | Lets editors check the file while you type: "./plugin.schema.json". |
| `id` | text | yes | Unique name. Lowercase Latin letters, digits and hyphens, up to 64. |
| `name` | text up to 60 | yes | What the user sees. |
| `version` | text | yes | Three numbers: "1.0.0". |
| `api` | number | yes | Always 1. |
| `description` | text up to 300 |  | One sentence about what the plugin does. |
| `author` | text up to 80 |  | Who made it. |
| `commands` | list, up to 200 |  | Buttons, menu items and shortcuts. |
| `snippets` | list, up to 200 |  | Pieces of code. |
| `themes` | list, up to 200 |  | Colour themes. |
| `main` | text |  | Script file in the plugin folder. |
| `runtime` | list of texts |  | Program that runs "main". Needed for files other than .py, .js, .mjs, .cjs, .rb and .sh. |
| `events` | list of `opened`, `changed`, `saved`, `selection` |  | What the script wants to hear about. |
| `permissions` | list of `files.read`, `files.write`, `run`, `ai`, `full` |  | What the script may do through aivrelon. Simple commands need none. |
| `icon` | text |  | Picture for the buttons, PNG or JPG in the plugin folder. |
| `jar` | text |  | Full access: the jar with the plugin. With Java files in "src" aivrelon builds it by itself. |
| `class` | text |  | Full access: the class that implements aivrelon.plugin.Plugin, for example "example.MyPlugin". |
| `thread` | one of `window`, `background` |  | Full access: "background" runs the code of the plugin on a thread of its own, so the window never waits for it; what it asks of the window runs on the window's thread. "window", as before, runs it on the thread of the window. |
| `source` | object |  | Where the plugin comes from, to install it from a repository. |

### Commands

A command. It has exactly one of ask, insert and run; with "main" or "jar" it may have none, then the script receives the event "command" and the class its onCommand.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text | yes | Unique in this plugin. Lowercase Latin letters, digits and hyphens. |
| `title` | text up to 60 | yes | What the user sees. |
| `show` | list of `editor-menu`, `toolbar`, `sidebar`, `ai-panel`, `search` |  | Where the command appears. Without it, only in search. |
| `shortcut` | text |  | Keys joined with +, including Shortcut, Ctrl or Alt: "Shortcut+Shift+E". Shortcut is Command on Mac and Ctrl on Windows. |
| `ask` | text up to 20000 |  | Text to send to the user's AI. Placeholders work. |
| `insert` | text up to 20000 |  | Text that replaces the selection. Placeholders work. |
| `run` | list of texts |  | A program and its arguments, one per item, without a shell. Placeholders work in arguments only. |

### Placeholders

| Write | Becomes |
|---|---|
| `${selection}` | the selected text |
| `${file}` | the open file; a full path in "run", a path inside the project elsewhere |
| `${fileName}` | the name of the open file |
| `${language}` | the language of the open file |
| `${project}` | the project folder; a full path in "run", its name elsewhere |
| `${input:Question}` | asks the user this question first |

### Snippets

A piece of code inserted by typing the start of its name and pressing Ctrl+Space.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `name` | text up to 60 | yes | The name to type. Use letters and digits only. |
| `languages` | list of `Swift`, `C++`, `Java`, `Kotlin`, `Scala`, `Go`, `Rust`, `Python`, `C#`, `JavaScript`, `TypeScript`, `HTML`, `CSS`, `JSON`, `Text` |  | Languages where it is offered. Without it, all. |
| `text` | text up to 20000 | yes | The code. Placeholders do not work here. With fields, $NAME$ marks the place of a field and $END$ the last place of the cursor. |
| `fields` | list, up to 30 |  | Places to fill in. Tab goes to the next one, the same name is filled in everywhere at once. |
| `description` | text up to 300 |  | Shown in the list beside the name. |

### Themes

A colour theme. Contrast of text to background must be at least 4.5, of accent to codeBackground at least 3.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text | yes | Unique in this plugin. |
| `name` | text | yes | What the user sees. |
| `base` | one of `dark`, `light` | yes | The kind of theme. |
| `background` | text | yes | Window background, #RRGGBB. |
| `panel` | text | yes | Panels. |
| `text` | text | yes | Main text. |
| `muted` | text | yes | Secondary text. |
| `accent` | text | yes | Buttons and highlights. |
| `codeBackground` | text | yes | Editor background. |
| `codeText` | text |  | Ordinary code. The colours of the code are chosen by aivrelon when they are missing. |
| `keyword` | text |  | Keywords. |
| `string` | text |  | Strings. |
| `number` | text |  | Numbers. |
| `comment` | text |  | Comments. |
| `type` | text |  | Names of types. |
| `call` | text |  | Calls of functions. |

### Permissions

| Permission | Allows |
|---|---|
| `files.read` | text, selection, line and project in events; actions `files`, `read`, `open` |
| `files.write` | actions `edit` |
| `run` | actions `run` |
| `ai` | actions `ask` |
| `full` | comes with `jar`, do not list it |

### Events

The script reads them from its input.

| Event | When | List it in events |
|---|---|---|
| `start` | The script has started. |  |
| `command` | A command of the plugin was chosen: "command" is its id. |  |
| `panel` | A control was used: "control" is its id, "value" its value, "values" the values of all controls. |  |
| `answer` | The result of an action with an id: "id", "ok", then "value" or "error". |  |
| `opened` | Another file was opened. | yes |
| `changed` | The text changed and typing paused. | yes |
| `saved` | The file was saved. | yes |
| `selection` | Another part is selected. | yes |

Every event also has the state of the editor:

| Field | Meaning | Needs files.read |
|---|---|---|
| `event` | What happened. |  |
| `api` | 1. |  |
| `file` | The open file, path inside the project. Missing when nothing is open. |  |
| `language` | Its language. |  |
| `version` | Grows with every change of the text. |  |
| `text` | The whole text. | yes |
| `selection` | The selected text or "". | yes |
| `line` | Line of the cursor, from 1. | yes |
| `column` | Place of the cursor in its line, from 1. With "line" it says which word the cursor is on. | yes |
| `project` | Full path of the project folder. Missing without a project. | yes |

### Actions

The script prints them. Each has the field `do`.

**`done`** — Ends every event. The next event comes only after it.

**`message`** — Shows a line at the bottom of the window.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `text` | text up to 300 | yes | The text. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`panel`** — Shows or replaces the plugin's panel. An empty "items" removes it.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `title` | text up to 60 |  | Needed when there are items. |
| `items` | list | yes | What the panel is made of, see below. |
| `show` | `true` / `false` |  | Brings the panel forward; works only as an answer to the user. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`files`** — Answers with the files of the project. Needs `files.read`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`read`** — Answers with the text of a project file. Needs `files.read`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `file` | text | yes | Path inside the project. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`open`** — Opens a file in the editor. Needs `files.read`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `file` | text | yes | Path inside the project. |
| `line` | number |  | Line to go to, from 1. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`edit`** — Changes the open file. Give either text with version, or selection. The user can undo it. Needs `files.write`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `text` | text up to 1048576 |  | New text of the whole file. |
| `version` | number |  | The version from the event that the text was made from. |
| `selection` | text up to 1048576 |  | Text instead of the selected part. |
| `file` | text |  | Refuses the edit when another file is open. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`run`** — Starts a program in the project folder and shows its output to the person in Services. The answer only says that it started: the output never comes back to the script. A script that needs the output starts the program itself. Needs `run`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `command` | list of texts | yes | The program and its arguments. |
| `id` | text or number |  | Any id. The result comes back in the event "answer" with the same id. |

**`ask`** — Asks the user's AI. One question at a time, up to five after each action of the user. Needs `ai`.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `text` | text up to 200000 | yes | The question. |
| `id` | text or number | yes | The answer comes back with it. |

### Panel items

Each has the field `type`.

**`text`** — Text.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `text` | text up to 10000 | yes | The text. |
| `style` | one of `normal`, `title`, `muted`, `code`, `warning` |  | How it looks. |

**`button`** — A button. Its event has no value.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text up to 100 | yes | Unique in the panel. |
| `text` | text up to 100 | yes | Its title. |
| `primary` | `true` / `false` |  | The main button of the panel. |

**`field`** — A line of text. Its value comes after Enter, and in "values" with every other event.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text up to 100 | yes | Unique in the panel. |
| `label` | text up to 100 | yes | Text beside it. |
| `value` | text up to 10000 |  | Starting text. |

**`list`** — Rows to choose from. The value is the id of the row.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text up to 100 | yes | Unique in the panel. |
| `rows` | list, up to 500 | yes | Rows: {"id", "text"}. |

**`table`** — A table to read.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `columns` | list of texts | yes | Column titles. |
| `rows` | list | yes | Rows, each a list of texts. Up to 500. |

**`switch`** — An on/off switch. The value is true or false.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text up to 100 | yes | Unique in the panel. |
| `label` | text up to 100 | yes | Text beside it. |
| `on` | `true` / `false` |  | Starting state. |

**`slider`** — A number. The value comes when the user lets it go.

| Field | Value | Required | Meaning |
|---|---|---|---|
| `id` | text up to 100 | yes | Unique in the panel. |
| `label` | text up to 100 | yes | Text beside it. |
| `min` | number |  | 0 by default. |
| `max` | number |  | 100 by default. |
| `value` | number |  | Starting number. |
<!-- format:end -->

## How Plugin Studio and aivrelon talk

Both programs use files in `~/.aivrelon`. Old versions of both stay on computers, so these rules hold:

- `try2/<id>@<aivrelon>@<route>` holds three lines: the number of the request, the version of aivrelon it is for and the
  plugin folder. A later version may add lines after them; a reader ignores what it does not know.
- `try/<id>` holds only a folder. It may be the folder of the author (Plugin Studio up to 1.2.1) or a copy in `tries`.
  Later versions come quietly from the folder of the author, never from a copy.
- `tried/<id>@<route>@<number>` holds the answer: `installed`, `declined`, `superseded` (a newer one went first),
  `withdrawn` (Plugin Studio took it back), `expired` (found after more than ten minutes, nobody was asked), or `failed`
  followed by the reason. A reader shows an unknown word as an answer that needs a newer Plugin Studio.
