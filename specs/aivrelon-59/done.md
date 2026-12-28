# aivrelon-59: what was done

From the list "what is missing in Git" of the review report of `1300c17`.

The Git menu got: **Pull with Rebase**, **Cherry-Pick…** (a commit id or a branch — its last commit is taken),
**Stash Changes** (together with new files) and **Unstash Latest Changes**.

If a conflict arises in a rebase or cherry-pick, the operation is cancelled whole: nothing changes. Such
conflicts cannot be resolved in aivrelon yet. Not done: a list of several stashes, shelf, ordinary branch rebase.

Checked by a test; the menu items were not pressed in the window.
