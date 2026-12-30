# aivrelon-136: the rest of the Prism plan in one branch

Stages 6–10 of [aivrelon-128](../aivrelon-128/spec.md), asked on 29.12.2026 to be one large branch so that checking and
review happen once. It takes in aivrelon-133, 134 and 135.

## Flight recorder and separate copies (stage 6)

- AC-136.1 A journal of the project (`.aivrelon/flight`) keeps proposals made, applied and taken back, test runs, commits,
  workflow runs and battles. No texts of files, questions or answers, and nothing that looks like a secret.
- AC-136.2 The journal is limited in size and age.
- AC-136.3 A separate copy of the project is made beside it, which is not touched: as it is now, or with a chosen change
  and those applied after it taken back. What was edited by hand since then stays in such a copy.
- AC-136.4 A report for a bug is shown before it is saved anywhere.

## Agents and battle (stage 7)

- AC-136.5 One task is given to several assistants; each answer is tried in its own copy and the results stand side by side.
- AC-136.6 Tests of what an assistant wrote run only when the person allows it.
- AC-136.7 The chosen answer becomes a proposal for the project; nothing is changed without accepting it.

## Live backend map (stage 8)

- AC-136.8 Traces of a running program are received on this computer only (OpenTelemetry over HTTP, protobuf or JSON).
- AC-136.9 Services, operations, times and errors are shown from what was received, with a way to the source when the
  trace names it. Nothing is invented; what is unknown is said to be unknown.

## Workflows (stage 9)

- AC-136.10 Steps with their order are kept in a readable file and run the same in the window and by the command line.
- AC-136.11 A failed step stops those after it; an approval waits for the person.

## Screens (stage 10)

- AC-136.12 A start page offers to open, create or clone a project and lists the recent ones.
- AC-136.13 The way to the file in front stands above the code; the new tools are on the side rail.
- AC-136.14 The new windows use the colours and controls of the themes.

Editor focus (hiding the panels) was there already and is unchanged.
