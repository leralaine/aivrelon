Everything from spec.md is done.

- UX-02: the reason is in JavaFX (up to and including 27.0.1.1): its element class has no `isAccessibilityEnabled`.
  `MacAccessibility` adds it at start; disabled buttons stay disabled (checked on a trial window).
  Not checked with VoiceOver. Not reported to OpenJFX.

Not changed:
- A-06: full-access plugins work on the window thread: they build parts of the window, otherwise they would have to be rewritten.
  A hung plugin is already noticed and named.
- A-05r: the limit of a language server message of 64 MiB is left: servers send large answers too.
- There is no debugger for .NET: that is a separate large piece of work.
- The other items of the register were fixed earlier.
