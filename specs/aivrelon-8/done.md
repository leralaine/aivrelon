# aivrelon-8: what was done

## Languages (25.12.2026)

JavaScript, TypeScript, JSX, TSX, HTML, CSS, SCSS and JSON: colouring, file outline, comments, the closing tag is put by itself. Any block can be folded: the ⌄ sign by the line number or ⇧⌘. (Ctrl+Shift+.).

## Exact hints

Completion, errors, auto import, go to definition (F12), all usages (⇧F12), description (F1) and renaming across the project come from TypeScript itself. It works for JavaScript too.

- If the project has TypeScript, that one is used. The program asks permission once: this is the project's code, not aivrelon's.
- If the project has none, the one installed on the computer will do.
- The common part (`LanguageServer`) will also serve .NET.

## Node.js panel

It appears on the left when the folder has `package.json`.

- It shows what is inside: React, Angular, Next.js, Vite, Express, NestJS, and what installs packages: npm, pnpm, yarn or bun.
- Commands from `scripts` run on a press. A `localhost` address appears as a button in Services.
- Packages: install, add, update, remove. The command is visible before the run.
- No Node.js: the program says so and leads to its site. It installs nothing itself.

## New project

File → New Project: React, React in JavaScript, Next.js, Angular, NestJS, Node.js with Express, TypeScript. The official programs of these libraries create them, and Express and TypeScript a small ready set of files.

## React and Angular

- Templates for React, Angular, NestJS, Express and tests are visible only if the library is in the project.
- React: New component in the panel; jumping from a tag to the component is F12.
- Angular and NestJS: Add to Angular and Add to NestJS create parts through their programs. ⇧⌘R moves between class, page, styles and tests. F12 on a tag in HTML opens its class.

## Checking and tests

- Check project runs the project's TypeScript and ESLint, everything goes to Problems. For the open file ESLint works by itself.
- The Tests tab: Vitest, Jest, Angular tests and those built into Node.js. All, one file or again. A double click opens the failed test at the right line. Key ⌥⌘T.

## Debugging Node.js

A press on a line number sets a breakpoint. Then the bug button or the bug beside a `node …` command in the panel. There are steps (F8, F7, ⇧F8), calls, variables, the value of any expression and stopping on an error.

## Fixed on the way

- Opening folders in the tree opened an extra file by itself.
- A new project opened on a settings file; now the source code comes first.

## What is not there yet

- Debugging pages in a browser and servers started by Vite, Next.js or Angular: only what Node.js runs itself.
- Running one test from the list: a whole file can be run.
- Vue and Svelte.

## How it was checked

- The `WebCodeTest`, `CodeServerTest`, `NodeToolsTest`, `NodeDebugTest` suites and all earlier ones.
- Completion with TypeScript 5.9 and 7.1. Panel, check, Vite server, tests and debugging in the window, on a copy of a real React project.
- Creating projects with real packages is checked by GitHub on Windows. On the Mac no packages were installed from the internet for the check.
