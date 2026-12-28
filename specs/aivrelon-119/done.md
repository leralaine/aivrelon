# aivrelon-119: what was done

- `src/forge/Specs.scala`: reads features, requirements and criteria; finds numbers used twice or skipped, and criteria not under their requirement. Examples in code blocks are not read.
- An open `requirements.md` of a feature shows these errors in Problems as warnings: they do not prevent running.
- `Specs.read` is so far called only from tests: the panel with the list of features is task 2.

Checked: the new tests (6) pass; in the window on a trial project both errors are visible with line numbers. In a full run `PluginPanelViewTest` failed once (who holds the keyboard; the computer was being used during the run), alone it passes.

Not compared with IntelliJ IDEA: such a mode was not looked for in it.

Code and documents were written in aivrelon itself.
