<p align="center"><img src="resources/aivrelon.png" width="120" alt="aivrelon icon"></p>

<h1 align="center">aivrelon</h1>

<p align="center"><b>A desktop IDE where AI works under your rules.</b><br>
Native, modular, for macOS, Windows and Linux. Open source, Apache 2.0.</p>

<p align="center">
<a href="https://github.com/leralaine/aivrelon/releases/latest/download/aivrelon-mac.dmg"><b>Download for Mac</b></a> ·
<a href="https://github.com/leralaine/aivrelon/releases/latest/download/aivrelon-setup.exe"><b>Windows</b></a> ·
<a href="https://github.com/leralaine/aivrelon/releases/latest"><b>Linux</b></a> ·
<a href="docs/guide.md">Guide</a> ·
<a href="README.ru.md">На русском</a>
</p>

## See it

**Full IDE: mistakes are found before you run.** Here two methods would fail with Hibernate's `LazyInitializationException`.

<img src="docs/screenshots/full-analyzer.png" alt="Full IDE: a Java service and two warnings about lazy loading in the Problems panel">

| Completion while you type | The database next to your code |
| --- | --- |
| <img src="docs/screenshots/full-completion.png" alt="Suggestions for Li: List from java.util and other classes"> | <img src="docs/screenshots/full-database.png" alt="A query to a SQLite database and its result beside a Java file"> |

| Who changed each line, and Git | AI that starts with a plan |
| --- | --- |
| <img src="docs/screenshots/full-git.png" alt="Date and author beside every line, and the Source control panel"> | <img src="docs/screenshots/full-ai.png" alt="The AI panel in Plan only mode beside a Java file"> |

**Notepad: the light version.** Your files and the text, nothing else. Switch between the two at any time in the top bar.

<img src="docs/screenshots/notepad-python.png" alt="Notepad profile in a light theme with a Python file">

## The problems it solves

| You are tired of | In aivrelon |
| --- | --- |
| An editor that shows everything at once | The first start shows your files and the editor. You turn on only the languages and panels you need, or pick one of 31 presets. |
| One AI vendor built into the tool | Use Codex, Claude, Kimi or a model on your own computer. Or no AI at all. |
| Wondering what the AI is allowed to do | "Plan only" is the default. Proposed edits open for review, and you choose how much may run without asking. |
| Review comments in one window, code in another | Pull requests of GitHub, GitLab and Bitbucket Cloud: open the line, reply, and ask AI to analyze or fix it. |
| A heavy app built on a web browser | A native desktop program: no Electron, Chromium or Node.js inside. |

## Why try it

- **Familiar from day one.** Run, debug, test, Git, search, refactoring, several cursors and local history, with a choice of keyboard shortcuts.
- **Many languages, one window.** Java, Kotlin, Scala, Python, JavaScript and TypeScript, C#, Go, Rust, C++ and Swift. What each can do is written in the settings, without promises.
- **Debugging and tests.** Debuggers for Java, Kotlin, Scala, Python and Node.js, a test tree and coverage.
- **Your way.** Themes, plugins without code, live templates, voice input in English and Russian.

aivrelon is young. Some things work on one system and not yet on another: see the [guide](docs/guide.md#what-differs-between-the-systems).

## Where it is going

The next big step is **Spec Mode**: requirements, design, plan, code and tests linked together, so that a changed requirement shows what has to be updated. The first piece, checks of requirement numbers, is in development. After it: AI-assisted debugging, a live map of the architecture and a team of AI agents with you as the approver.

## Install

**Mac** (Apple silicon): open `aivrelon-mac.dmg` and drag aivrelon to Applications. The app has no paid Apple signature, so on the first start allow it in System Settings → Privacy & Security → Open Anyway.

**Windows** 10 or 11, 64-bit: run `aivrelon-setup.exe`. If Windows warns about an unknown publisher, choose More info → Run anyway.

**Linux** x86_64: on Arch run `sudo pacman -U aivrelon-*.pkg.tar.zst`, elsewhere unpack the `.tar.gz` and start `aivrelon/bin/aivrelon`.

Java is already inside.

## Build from source

```bash
./setup.sh
```

On Windows run `setup.cmd`. It fetches JDK 25 and Scala CLI when they are missing, tests and builds. Details are in the [guide](docs/guide.md#build).

## AI and your accounts

aivrelon does not come with a model or a subscription. It starts the program of the vendor that you installed and signed in to yourself, and what you send goes to that provider under its terms. Claude can be billed by use through the Console instead of a subscription.

aivrelon is an independent project. It is not affiliated with or endorsed by Anthropic, OpenAI, Moonshot AI or any other company named here; their names and trademarks belong to them.

## Plugins and contributing

[Make a plugin](docs/plugins/README.md) · [Examples](examples/plugins/README.md) · [How to contribute](CONTRIBUTING.md) · [Apache License 2.0](LICENSE). The libraries and the Java that come inside keep their own licenses.
