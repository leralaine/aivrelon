# aivrelon-160: Make the changing-folder plugin test deterministic

Problem: `PluginTest` "A folder that does not rest is not copied, and the program that says so is right about the file"
races a writer on a virtual thread against the copy. On GitHub's Linux runner the writer sometimes gets no turn while a
whole copy runs, the copy succeeds, and the test fails. It failed the Linux check of `main` after PR 20 and again after
PR 27 (run 53190935066), so those merges published no rolling release. The fix of aivrelon-146 (no pause in the writer)
made it rarer, not impossible.

What changes: `PluginStore.settled` takes an optional `copied` step that runs after each copy and before the folder is
looked at again (default: nothing). The test changes `debug.log` in that step, so every copy meets a change without a
second thread; the store-level part ("still writing", no leftovers) stays.

How we check: `scripts/check.sh PluginTest` several times in a row, `scripts/check.sh --all`, the Linux check of the PR.
