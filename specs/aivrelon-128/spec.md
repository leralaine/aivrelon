# aivrelon-128: the Prism redesign with its new features, by stages

The brief "Aivrelon Prism" (28.12.2026) is a redesign together with new features, not a theme. It shows eighteen
screens with made-up data. A screen is shown in the program only when what it shows is real; unknown is called unknown.
Every stage has its own specification before its code.

## Screens of what the program already does

Welcome, editor with the assistant, focus and Notepad, debugger, tests and terminal, Git and pull requests, database and
services, plugins, settings and themes, permissions of the assistant.

## Screens of what it does not do yet

| Screen | Needs first |
| --- | --- |
| Headless task monitor | an engine that works without the window |
| Spec Workbench | requirements linked to code and tests (today: reading and number checks only) |
| Feature Passport | Spec Workbench |
| Architecture Firewall | rules over the project model |
| Flight Recorder | a journal of tasks and their changes |
| Agent Center and Battle | isolated working copies and the task queue |
| Live Backend Map | real traces (OpenTelemetry) |
| Workflow Builder | the engine, the journal and the approvals |

## Order

Asked on 28.12.2026: first everything that was proposed, then the full redesign. The features follow the order of the
roadmap proposal; each has its own specification.

0. Theme and main editor (done before the request, aivrelon-127).
1. Inventory, then a read-only command line without the window (aivrelon-128, this task).
2. Changes of several files as one transaction, tests and a task queue.
3. MCP server with permissions.
4. Spec Workbench and Feature Passport.
5. Architecture Firewall.
6. Flight Recorder and isolated working copies.
7. Agent Center and Battle.
8. Live Backend Map.
9. Workflow Builder.
10. The redesign of every screen, with the new features in it, and the welcome and focus modes.

## Inventory (stage 1)

| Part | Today | Without the window |
| --- | --- | --- |
| Project files, search, outline | `Projects`, `FindInFiles`, `Outline` | yes, no JavaFX in them |
| Symbols of Java and Kotlin | `SymbolIndex`, `JavaCode` | yes |
| Problems | `Analyzer`, `Specs` | yes; unsaved text of the editor is not known there |
| Git and Mercurial | `VersionControl` | yes; a repository that names programs of its own must be refused |
| Tests, build, run | parts in `Ide*` traits and `ProjectTests` | partly; needs work in stage 2 |
| Editor buffers, approval of changes | inside the window | no; stage 2 |
| Assistant and its permissions | `IdeAssistant`, `AiAccess` | partly; stage 3 |

## Command line (stage 1)

`aivrelon --cli <folder> <command> [--json]`, commands `files`, `search <text>`, `symbols [name]`, `problems`, `status`,
`diff <file>`. It only reads. Hidden files and files that `.gitignore` leaves out are not listed, searched or compared.
