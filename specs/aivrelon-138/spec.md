# aivrelon-138: Fix two tests that fail on Windows

Problem: the Windows installer check of main (v1.6.1-rolling) failed on two tests. `ChecksTest` "a path with spaces"
(aivrelon-137) wrote a kotlinc file address as `file://D:\work\my%20shop\...`, which kotlinc never writes.
`ArchitectureChangesTest` (aivrelon-136) removes a line ending in `\n` from a text block that a Windows checkout has
with CRLF, so nothing was removed.

What changes: only the two tests. The address is made by `Path.toUri`, as kotlinc writes it (`file:///D:/...`); the
text block has its CRLF turned into LF. The program's code stays as it is.

How we check: `scripts/check.sh Checks ArchitectureChanges` here; the Windows installer check of GitHub on the branch
(run by hand) or of main after the merge.
