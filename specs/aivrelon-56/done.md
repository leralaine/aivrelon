# aivrelon-56: what was done

Remark A-03 from the review report of `1300c17`.

- The code structure (Outline) is read in the background and after a pause in typing; the list is not recreated if unchanged.
- The analyzer reads the other project files from disk in the background, not on the window thread.

Typing delay was not measured. Suggestions while typing and prediction still work on the window thread.
