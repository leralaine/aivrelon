# aivrelon-8: JavaScript, React, Angular and Node.js

Status: done, see [done.md](done.md)
Branch: `aivrelon-8`

## Why

So that a web project or a Node.js server can be fully started in aivrelon: open, write code, run, check and build.

## Requirements

**Languages**
- **WR-01.** JavaScript (`.js`, `.mjs`, `.cjs`) and TypeScript (`.ts`, `.mts`, `.cts`): colouring, completion, file outline, comments, folded imports. TypeScript is a must: Angular and many React projects are written in it.
- **WR-02.** JSX and TSX: tags inside code are coloured, the closing tag is put by itself.
- **WR-03.** HTML, CSS, SCSS and JSON: colouring and folding; without them a web project is awkward.
- **WR-04.** Auto import from project files and installed packages, by the rules of [aivrelon-6](../aivrelon-6/spec.md).

**Project**
- **WR-05.** The program recognizes a project by `package.json` and sees what is inside: React, Angular, Next.js, Vite, Express, NestJS. The `node_modules`, `dist` and `.angular` folders are hidden.
- **WR-06.** Commands from `scripts` are shown as a list and run on a press. It works with npm, pnpm, yarn and bun: the right one is determined by the lock file.
- **WR-07.** Packages: install all, add, remove, see outdated ones. Before installing it is visible which command will run.
- **WR-08.** New project: React, Angular, Node.js with Express, NestJS, plain TypeScript. The official programs of these libraries create them.

**React and Angular**
- **WR-09.** React: component and hook templates, jumping from a tag to the component.
- **WR-10.** Angular: creating a component, service and other parts through `ng generate`, moving between class, template and styles.

**Node.js**
- **WR-11.** Starting and stopping a server, output in Services, a `localhost` link opens on a press.
- **WR-12.** Debugging Node.js: breakpoints, steps, variables.
- **WR-13.** Vitest, Jest and the tests built into Node.js: run all or one, a failed one opens at the right line.
- **WR-14.** TypeScript and ESLint errors are visible in Problems. The programs of the project itself are used.
- **WR-15.** If Node.js is not installed, the program says so and leads to its site. It installs nothing itself.

## Order of work

1. Languages: JavaScript, TypeScript, JSX, HTML, CSS, JSON.
2. Project, commands and packages.
3. React and Angular.
4. Tests and errors in Problems.
5. Debugging Node.js.

## Decide at the start

Exact completion, renaming and auto import for TypeScript come from its language server. Connecting it means making common LSP support. It would serve [.NET](../aivrelon-7/spec.md) too, so I propose doing it here once for both.

## What there will not be yet

- Vue, Svelte and other libraries: their files open as HTML.
- Debugging in a browser.
