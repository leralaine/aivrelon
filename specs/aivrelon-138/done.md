# aivrelon-138: done

- `ChecksTest` "a path with spaces is read to its place": the kotlinc file address is made by `Path.toUri`, the way
  kotlinc writes it (`file:///D:/work/my%20shop/...` on Windows). The old test wrote `file://D:\work\...`, which the
  program rightly did not read as an address.
- `ArchitectureChangesTest` "the members of a public Java interface are public without saying so": the text block has
  its CRLF turned into LF, since a Windows checkout (`* text=auto`) gives it CRLF and the test removes a line ending in
  `\n`.
- The program's code is not changed.

Checked: `scripts/check.sh Checks ArchitectureChanges` on a Mac: 2 suites, no failure. `scripts/format.sh --test` clean.

Not checked: Windows itself on this machine; the "Tests on Windows" check of GitHub runs on the branch.
