# aivrelon-149: done

Everything in [spec.md](spec.md) is done.

- Checked: `scripts/check.sh --all`: exit 0, 155 suites; the tests of Plugin Studio after `sync.sh` pass.
- The tests for P1-06 and P2-01 were seen failing on the old code first.
- A person who already tries a plugin from Studio is asked once more: the folder was not remembered before.
- A program that a script starts and detaches may outlive the check when it does so between two looks at the family of the
  process. The looks are 40 ms apart, which is no upper bound on a busy computer: Java has no process groups.
- A request names the folder, not a copy of it, so two quick saves may arrive as one. Only an older aivrelon gets a copy.
- An older aivrelon still switches a plugin on without asking. Studio recognizes it, asks before it sends anything there and
  sends it no updates by itself. This version should be out before the new Studio.
- A plugin that an earlier aivrelon installed has no list of its files. The first start writes one down from what is there and
  takes that as installed: these programs ran the day before, and nobody can say what the first ones were. Its data and its own
  files cannot be told apart then, so the next version keeps every file of it that is not a program and puts the programs
  aside.
- A plugin may write programs into its own folder, so a new one there does not switch it off: the card names it, and the next
  version does not carry it over.
- Between the look at the programs and their start a moment remains in which another program of the same user could change
  them. The same program could change the settings of aivrelon too: this is a protection against surprises, not against a
  program that already runs as the user.
- Not tested: a process that the system cannot end (point 42), because a test cannot make one.
- On a Mac Java keeps the settings of aivrelon and of Studio in one file. When both write in the same few milliseconds one of
  the two changes can be lost: a lost approval is asked for again, a lost switch is seen on the card. It was so before this
  task.
- A question that is already open can still install its copy after Studio took the request back: the answer decides.
- Not checked: Try between the two installed programs, Windows and Linux.

After the independent review of the pull request:

- Fixed: a released Plugin Studio (up to 1.2.1) was asked about every save; a request and an answer can now grow; the card
  reads the files away from the window; a missing list of files is not blamed on anybody; old files can be deleted and a
  file in their way does not stop an update; a refused approval keeps the list of files.
- Partly: the look before a script or module starts still reads the programs on the thread of the window, now once instead
  of twice. Moving it away would let events pass a script that has not started yet.

After the seventh round of the review:

- Fixed: points 48–54 of the specification. New tests: `PluginPageTest`, and more in `PluginTest`.
- Not changed: the programs of a plugin that an earlier aivrelon installed are not a question at the first start. aivrelon
  does not know the first bytes, so the question could only say "these are the files that ran yesterday" to everybody who
  updates, about every script. What the user changed there is not lost any more (point 51).
- Not changed: a new program beside the script (for example `json.py` beside `main.py`) does not stop the plugin. A plugin may
  write programs itself, and such a stop would switch it off every time. The card names them.
- Not changed: a released Plugin Studio (up to 1.2.1) sends every save as if Try had been pressed, so after a no the next save
  asks again. aivrelon cannot tell the two apart, and it was so before this task. Updating Studio ends it.
