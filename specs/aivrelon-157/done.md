# aivrelon-157: done

What changed:
- `src/forge/Downloads.scala` (new): the download center as a class with its dependencies in the constructor (status,
  Output console, how to bring that console forward, the task list, how to find Scala CLI). It owns its state (the
  running step, whether it runs, whether it was cancelled); its surface is `install`, `resolveLibrary`, `cancel`,
  `running`, `close()`. The companion has `userPath` (was `resolveUserPath`) and `scalaCli` (was `scalaCliPath`). The
  steps are those of `IdeDownloads`, with the window's fields replaced by the constructor's.
- `IdeDownloads.scala` is gone, so `ForgeIde` mixes in one trait less. `IdeProjects` lost four `var`s
  (`activeDownload`, `downloadRunning`, `downloadCancelled`, `themeGeneration`). `IdeSettings` holds `downloads` and its
  page's buttons call it; `ForgeIde.stop` calls `downloads.close()`; `IdeRunning` uses `Downloads.userPath`.
- The AI theme generator (`generateTheme`, `themeGeneration`) moved unchanged to `IdeAppearance`, where the look of
  the window is; it leaves the window with that part in the next branch.
- `WindowRuleTest`: `Downloads.scala` is a component read by the rule, with the three places `IdeDownloads.scala` had.
- `AppDownloadsTest` (new, on `AppSuite`): the Resolve button of the download page calls the window's component; a
  shell script standing in for Scala CLI resolves a library into the chosen folder and the task list shows the step as
  done; a second download is refused while one runs, and Cancel stops the program; `~` means the home folder.

Checks:
- `scripts/check.sh AppDownloadsTest WindowRuleTest`: exit 0.
- `scripts/check.sh --all`: 158 suites, 12 skipped; all passed except `AppProblemsTest`, whose `beforeAll` did not see
  the project open while other sessions ran their checks (window suites share Java preferences); run alone it passes
  (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: a real SDK install or a real Maven download (they need the internet and minutes); the Windows path of the
test is skipped (the stand-in is a shell script).
