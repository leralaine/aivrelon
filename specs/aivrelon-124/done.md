# aivrelon-124: what was done

One test failed in the run: `GitPanelTest`, "changes are put aside and taken back". Git on the Windows runner has `core.autocrlf=true`, so after the changes were put aside the file came back with `\r\n` instead of `\n`. The program behaved as Git is set up; the test was wrong to depend on that setting. Its trial repository now sets `core.autocrlf` to `false`.

The test and `GitPanel` had not changed on `main` since the failed run, so it still failed there.

Checked on a Mac with `core.autocrlf=true` given through a temporary global Git configuration: the test failed in the same way before the fix, and the whole `GitPanelTest` passes after it.

In the full run on the Mac one other test failed: `PluginPanelViewTest`, "the field that has the keyboard keeps it, with its cursor". It is about keyboard focus, this task does not touch it, and it passed in the failed Windows run. It was left as it is.

Done outside aivrelon, see [ide-gaps.md](../../docs/ide-gaps.md).
