# aivrelon and IntelliJ IDEA: differences

How to keep it: add new entries to the table; when a difference is removed, do not delete the row, write the branch into "Status".

## Check of 26.12.2026

aivrelon from branch `aivrelon-25` (commit c65e55e), IntelliJ IDEA 2025.1.3, macOS.
Trial project: two Java files without a build system, with deliberate errors in `Main.java` (wrong type, call of a missing method, `null`, unclosed file, `==` on strings, extra variable, the name `Count_items`, a lazy Hibernate collection).

**A caveat about this check.** IntelliJ did not recognize the JDK classes ("Cannot resolve symbol 'String'") although a JDK is attached to the project. The reason was not investigated (it looks like a cache), so its errors about `java.*` are not counted here, and running and checks that depend on the JDK were not compared.

| What | IntelliJ IDEA | aivrelon | Status |
| --- | --- | --- | --- |
| Wrong type (`int wrong = "text"`) | Underlined at once in the editor and listed in Problems | Nothing in the editor; visible only after a run, in the Services output | open |
| Call of a missing method (`lenght()`) | Red in the editor | The same: only after a run | open |
| Unused variables | Grey in the editor | Not marked | open |
| Error counter in the editor and marks by the scroll bar | Present | Absent: the counter is only in the Problems list and the status bar | open |
| "no usages" hint above a class | Present | Absent | open |
| Method name `Count_items` | No separate remark seen in the error list (warnings not looked through) | A naming remark with rename on Alt+Enter | aivrelon is better or the same |
| Lazy Hibernate collection without `@Transactional` | Not checked | Code → Analyze Code finds it | not checked in IntelliJ |
| Unclosed `BufferedReader`, `==` on strings | Not checked | Code → Analyze Code finds them | not checked in IntelliJ |
| Possible `null` (`name.length()`) | Not checked (the JDK got in the way) | Not found | open in aivrelon |
| Run icons beside `main` | Not checked (the JDK got in the way) | No icons at lines, run with the button on top | not checked in IntelliJ |

## Branch `aivrelon-27` (26.12.2026)

Checked only in aivrelon, on a copy of `examples/spring-hibernate`: lazy Hibernate links show in Problems without a run,
Ctrl+Command+L formats the file and renames `Count_all` to `countAll`. **The same was not repeated in IntelliJ**:
it needs trust for a new folder and loading of a Maven project.

### Not compared yet

Completion while typing, navigation and search, renaming and moving code, debugger, tests, Git, Maven and Gradle, Kotlin, Scala, Python, JavaScript, speed and memory.

## Full list of differences and proposals (aivrelon-33, 26.12.2026)

**Where this comes from.** About aivrelon — from the code of `main` after `aivrelon-32` and earlier checks. About IntelliJ IDEA 2025.1.3 — from
how it usually works: **it was not opened on this computer this time**. Some IntelliJ features exist only in the
paid edition or with a plugin (Spring, databases, Python); which one is installed here was not checked.

**State as of aivrelon-52.** In the tables below the first columns are as at aivrelon-33, the "Now" column is what the code has now. "Done" does not mean "as in IntelliJ": these features were not compared side by side.

**Update (aivrelon-51).** A Python debugger was added; details in [done.md](../specs/aivrelon-51/done.md). IntelliJ's own debugger was **not run**, behaviour was not compared.

**Update (aivrelon-50).** Item 20 is done for Java, Kotlin and Python; details in [done.md](../specs/aivrelon-50/done.md). Coverage in IntelliJ itself was **not run**, numbers and marks were not compared.

**Update (aivrelon-49).** Item 7 is done for Mac and Linux; details in [done.md](../specs/aivrelon-49/done.md). IntelliJ's own terminal was **not checked**, the two terminals were not compared.

**Update (aivrelon-48).** Items 1–3, 8, 12 and 13 are done partly or fully; how they differ from IntelliJ and what was not
checked is in [done.md](../specs/aivrelon-48/done.md).

### Main: what is missed every day

| # | Was in aivrelon | In IntelliJ | What to do | Size | Now |
| --- | --- | --- | --- | --- | --- |
| 1 | Java and Kotlin: compile errors visible only after a run | Underlines at once | Connect a Java and Kotlin language server, as done for TypeScript, C# and Python | large | done, with a language server (aivrelon-48) |
| 2 | Java and Kotlin: no go to definition or find usages, rename by matching words | Present, by the meaning of code | The server of item 1 gives it | with item 1 | done, with a language server (aivrelon-48) |
| 3 | Java and Kotlin: completion from words, snippets and class names; no object methods | Knows methods and types | The server of item 1 gives it | with item 1 | done, with a language server (aivrelon-48) |
| 4 | No debugger for Java, Kotlin and Python (only Node.js) | Breakpoints, variables, steps | Java and Kotlin debugger, then Python | large | done (aivrelon-46, 51) |
| 5 | No text search over the whole project (⌘K searches files and commands) | Find in Files, replace, Search Everywhere | Add search and replace over the project | medium | done |
| 6 | Test tree only for Node.js and .NET; Java, Kotlin and Python are text in the output | Test tree, running one test, jump to the failed line | Read JUnit and pytest reports | medium | done |
| 7 | Terminal is not real: `git status` does not work | A real terminal | Embed a real terminal | medium | done on Mac and Linux, not on Windows |

### Convenience of editing code

| # | What aivrelon lacked | What to do | Size | Now |
| --- | --- | --- | --- | --- |
| 8 | Extract Method / Variable, Inline, Change Signature | They come with a language server, the Refactor menu needs items | medium | partly: no Change Signature and Extract for Kotlin |
| 9 | Several cursors | Add | medium | done |
| 10 | Two files side by side (split editor) | Add | medium | done |
| 11 | Recent files (⌘E), bookmarks | Add | small | done |
| 12 | Inline hints of parameter names and types | The language server gives them | small after item 1 | done, with a language server (aivrelon-48) |
| 13 | Class and call hierarchy | The language server gives them | medium after item 1 | done, with a language server (aivrelon-48) |
| 14 | `.editorconfig` | Read the project's indents and line ends | small | done |

### Git, Spring, tools

| # | What aivrelon lacked | What to do | Size | Now |
| --- | --- | --- | --- | --- |
| 15 | Who changed a line and when (blame) | Add it in the editor margin | small | done |
| 16 | A three-column conflict resolution window | Add | medium | done |
| 17 | Local file history without Git | Keep past versions on save | medium | done |
| 18 | Hints in `application.properties` / `yml` | A list of Spring settings from the project's libraries | medium | done |
| 19 | An HTTP client to check your own server | `.http` files with a send button | medium | done |
| 20 | Test coverage | JaCoCo and coverage.py | medium | done (aivrelon-50) |
| 21 | Conditional breakpoints | Together with the debugger | small after item 4 | no |
| 22 | Replacing code in a running program | Together with the Java debugger | medium after item 4 | no |

### Faults already seen

From earlier checks; not checked again at aivrelon-52.

The detailed list is in [ide-gaps.md](ide-gaps.md): Push of a branch started from `origin/main` fails; Go to
Line did not open by keys; text runs over line numbers; false errors in Scala `"""` strings; the completion list pops up in
the wrong place; New File creates a file where you do not expect; aivrelon can hardly be driven in the background; Scala CLI tests cannot be run.

### What aivrelon has that is worth keeping

- Warnings about lazy Hibernate links and useless Spring annotations before a run (Java and Kotlin), including right
  before the run itself. What IntelliJ catches of this was not checked here.
- AI inside with adjustable permissions and local models, fixes from pull request remarks.
- A simple first start and setting presets for a kind of work.
- Your own plugins, also with the help of AI.

### Proposed order

1. Small and noticeable: Push and Go to Line faults, recent files, blame (items 11, 15).
2. Project search and a real terminal (items 5, 7).
3. A Java and Kotlin language server (items 1–3, then 8, 12, 13) — the largest difference.
4. Debugger and test tree (items 4, 6).

Item 3 needs a decision first: the server has to be downloaded (hundreds of megabytes), like the Python checks.

## Vulnerability plugin (aivrelon-62)

Not compared with IntelliJ IDEA: its dependency check was not opened here.

## The "one Java project" report (27.12.2026) and what aivrelon-65 did

The comparison was made against IntelliJ IDEA Ultimate 2025.1.3. From it were added: warnings about a call on `null` and about
an unused import, variable and method (our own reading of Java; it does not follow other libraries and branches),
search of classes and methods from the top field, methods in Outline, a common counter of errors and warnings, details in the Rename window,
actions on save, `.editorconfig` rules of the open file, separate code colours, a profile of project checks.
Not compared with IntelliJ again after the changes.

## `aivrelon-66` – `aivrelon-81` (27.12.2026): not compared with IntelliJ

Real Database and Docker panels, debugging of child processes and pytest in Python, Scala debugging and worksheet, debugging of a
page in a browser, structural code search, Safe Delete, Change Signature, duplicate search, source maps and plugin watching were checked by tests and partly in the
aivrelon window. These actions were not repeated in IntelliJ IDEA, the differences are unknown.

## `aivrelon-116` (27.12.2026): completion, settings, code style, plugins, build, Git

IntelliJ IDEA 2025.1.3, a trial project of one Java file. In IntelliJ the settings were only read and the window closed with Cancel. Completion was not called in IntelliJ: it cannot be typed into from here.

Completion in aivrelon on a Maven project with Guava, typed `Li`:

- before the change: only JDK and project classes; `java.awt.List` hidden, no library classes;
- after: `java.util.List`, `java.awt.List`, `com.google.common.collect.Lists` and others.
- Remains: `Line` stands above `List`; in a Java file the `listOf` snippet is offered first.

What IntelliJ settings have that aivrelon lacks or has less of (from the pages opened):

- Code Completion: case sensitivity, alphabetical sorting, documentation popup, brackets, excluding classes from completion.
- Auto Import: optimizing imports on the fly (aivrelon does it on save), own exclusion list.
- Code Style / Java: tabs for indents, spaces, wrapping and braces, blank lines, JavaDoc, order of declarations; style schemes.
- Compiler: resource patterns, build on changes, parallel modules, memory and parameters of the build process.
- Plugins: IntelliJ has the common JetBrains marketplace, aivrelon has its own plugin list; the contents of the catalogues were not compared.
- Version Control / Commit: checks before commit (reformat, imports, TODO, analysis), commit message checks, changelists, shelf.
- Git: staging area as a mode, warnings about CRLF, large and awkward file names, protected branches, GPG signing.

Done now: library classes and all packages of a name in completion, Git → Amend Last Commit, a question before committing without a branch. The rest of the list was not done — the person decides what to take next.

Library classes are taken from `pom.xml`, `build.gradle(.kts)`, `libs.versions.toml` and the `lib`, `libs` folders — only from jars already in the Maven, Gradle and Coursier caches. Versions from a BOM are not read (the newest in the cache is taken). The list is refreshed when a folder is opened.

## Windows: two Kotlin applications (formerly docs/ide-differences.md)

A list of what turned up while developing two Kotlin applications (a to-do list in aivrelon, a temperature converter in IntelliJ).
The "Status" column says whether it was checked.

| # | What | aivrelon | IntelliJ IDEA | Status |
|---|-----|----------|---------------|--------|
| 1 | Where the Kotlin compiler comes from | Only `kotlinc` from PATH. A `kotlinc` file was not found in the IDE. | Built in: `plugins\Kotlin\kotlinc` inside the installation. | Checked. Fixed: aivrelon looks for the compiler in `.tools\kotlinc`, in PATH and in IntelliJ installations (`KotlinHome`). |
| 2 | Running `kotlinc.bat` from IntelliJ | — | `kotlinc.bat` does not work when the install path has spaces: `Could not find or load main class org.jetbrains.kotlin.preloading.Preloader`. | Checked. Fixed: the compiler is started directly with `java -cp lib\* org.jetbrains.kotlin.cli.jvm.K2JVMCompiler`. |
| 3 | Encoding of program output | Output was read in the system encoding. Cyrillic showed as `????` or as `Ð”ÐµÐ»Ð°`. | Not checked (UTF-8 expected). | Checked in aivrelon. Fixed: Java and Kotlin run with `-Dstdout.encoding=UTF-8`, the IDE reads output as UTF-8. |
| 4 | Opening a project folder | A folder opens from the menu, from Recent and by a command-line argument. | `idea64.exe <folder>` with an instance already running gave `Start Failed`: the process is running, the socket did not come up (`Invalid argument: bind`). The project did not open. | Checked. |
| 5 | How Kotlin is run | The Run button compiles the file (`kotlinc`, then `java -jar`) and shows the output in a panel. | Through a run configuration or the green arrow at `fun main`. In IntelliJ the green button and Run give "The file in the editor is not runnable", although a module and JDK 25 are set. The reason was not found. | Checked in aivrelon. Does not run in IntelliJ (see the description). |
| 6 | Restoring after a restart | Opens the last project and its tabs, not the demo. | By default reopens previous projects. | Checked in aivrelon (a restart brought back `aivrelon-windows` with `Program.cs`). Not checked in IntelliJ. |
| 7 | A second project | Asks: "This window" or "New window". | Opens the project in a new window or replaces the current one, depending on a setting. | In aivrelon the project choice was checked; the "New window" button was checked only by a test of the start command. Not checked in IntelliJ. |
| 8 | Folder chooser | The Windows system dialog. | IntelliJ's own dialog. | Checked in aivrelon. Not checked in IntelliJ. |
| 9 | Building without a build file | The compiler is called directly, Gradle is not needed. | Kotlin usually needs an SDK and a module setup. | Not checked. |

### Results

- The to-do application (`%USERPROFILE%\kotlin-web-aivrelon`): built and run in aivrelon. Adding an item over HTTP works, Cyrillic is kept. Port 8081.
- The temperature converter (`%USERPROFILE%\kotlin-web-intellij`): built with the compiler bundled with IntelliJ and checked over HTTP (`36.6 °C = 97.9 °F = 309.75 K`). It was not run from IntelliJ itself. Port 8082.

### What is left

- Open `%USERPROFILE%\kotlin-web-intellij` in IntelliJ (File → Open) and run it with the green arrow at `fun main`, then update rows 5, 7, 8 and 9.
- Check how IntelliJ prints Cyrillic in the run console (row 3).
