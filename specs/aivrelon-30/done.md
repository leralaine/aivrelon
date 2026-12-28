# aivrelon-30: what was checked

- **Hibernate:** all methods marked `// lazy` in the Kotlin example fail, the others work (both `LazyTest` tests passed).
  The analyzer warns exactly there. For the example to build, imports, an application class and a test were added to it.
- **Linux:** the GitHub check on a fresh Arch for `aivrelon-29` passed (tests, package, 15 starts).
- **Windows:** the Installer check on `main` passed: tests, installer, 15 starts, clean installation by one command. The first
  time the clean installation failed: the `todo-list` plugin example did not fit into 10 seconds in `PluginDocsTest`; the retry passed.
  The test depends on the speed of the machine, this is worth fixing.
- **aivrelon window:** the underlines are visible (checked in aivrelon-29). Ctrl+Cmd+L and the Problems tab did not respond in the background,
  so they were not checked; the screen was not taken over.
- **IntelliJ:** not compared.
