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

1. Theme and main editor (done, aivrelon-127).
2. Welcome screen; focus mode and compact mode.
3. The other screens of existing functions, with their side inspectors: assistant and its permissions, settings, Git,
   tests, debugger, database and services, plugins.
4. Inventory of what a headless engine can reuse, then a read-only command line.
5. Changes as one transaction, a task queue, the task monitor, then MCP.
6. Spec Workbench and Feature Passport.
7. Architecture Firewall.
8. Flight Recorder.
9. Agent Center and Battle.
10. Live Backend Map.
11. Workflow Builder.

The brief puts the screens of stage 3 early and the roadmap puts the engine before the new features; this order keeps both.
