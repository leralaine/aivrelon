# aivrelon-117: what was done

- The smallest height of the outline is no more than 90, the largest 220; the list scrolls.
- The file tree has a smallest height, so in a low window it does not shrink to two lines.

Checked: all tests pass; the new `AppOutlineTest` fails without the fix (outline 2186 high), passes with it. In the window on a large file there is no overlap.

Not compared with IntelliJ IDEA: this is a fix of our panel.

Code and documents were written in aivrelon itself.
