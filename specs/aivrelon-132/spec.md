# aivrelon-132: Architecture Firewall

Stage 5 of [the plan](../aivrelon-128/spec.md), first part: dependencies of Java and Kotlin.

- `architecture.rules` in the project: layers by package, "must not use" (a layer or a package), "no cycles", and
  exceptions that need a reason.
- Violations name the rule, the file and the line; comments and strings do not count. Only what is written is judged.
- The same in the window (Analyze Code), the command line (`architecture`, exit code 3) and MCP.

Later: public API changes, blocking calls in reactive chains, review of new dependencies, marking in the diff.
