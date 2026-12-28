# aivrelon-79: what was done

Remark 12.6: source maps and TypeScript in the browser debugger.

If a built script has a source map (as a separate file or inside), breakpoints are set in the source files
(TypeScript and others), and the stack shows their lines. It works in a browser and under Node.js for built files.

Checked by tests: Node.js and real headless Chrome, with a hand-written map. Not tried with real Vite, webpack or
Angular. Variable values are shown under the names from the built script.
