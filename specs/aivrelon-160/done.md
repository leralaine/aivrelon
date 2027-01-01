# aivrelon-160: done

- `PluginStore.settled` takes an optional `copied` step (default: nothing) that runs after each successful copy, before
  the folder is looked at again.
- `PluginTest` "A folder that does not rest is not copied, and the program that says so is right about the file" changes
  `debug.log` in that step instead of racing a writer on a virtual thread, and checks that more than one copy was tried
  and that the refusal names `debug.log`. The store-level part ("still writing", nothing left behind) is unchanged.

Checks:
- `scripts/check.sh PluginTest` three times: this test passed every time. One run failed another test of the suite
  ("Switching a plugin off wins over an update that is already on its way"); it fails the same way on `main` while
  other sessions run tests with the shared preferences, and passed in the next two runs.
- `scripts/check.sh --all`: 158 suites; seven tests of GitPanelTest, AppWordsTest, PluginTest, ProjectTest, AppBuildTest
  and SessionMemoryTest failed while other sessions ran their tests (shared preferences, window timeouts); the six
  suites together passed right after (`scripts/check.sh GitPanelTest AppWordsTest PluginTest ProjectTest AppBuildTest
  SessionMemoryTest`: exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: nothing in the app changes; the Linux check of the PR is the real proof that the flake is gone.
