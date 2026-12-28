# aivrelon-63: what was done

The vulnerability plugin: for Go, instead of "→ latest" the real number of the new version is shown (taken from proxy.golang.org).

A real update was checked in the window on a trial project (libraries were downloaded with permission): flask and requests, lodash,
golang.org/x/text were updated, all three builds passed, a repeated check found no vulnerabilities. This was before the fix of
the version display; the fix itself was checked by a test. Go meanwhile raised the required language version in `go.mod` from 1.21 to 1.26.
"The build passed" for Python means: libraries install together and the code parses; the program is not run.
