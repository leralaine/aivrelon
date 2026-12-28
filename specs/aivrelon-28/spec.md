# aivrelon-28: development inside aivrelon and `open-in-view`

Branch `aivrelon-28`, from `main`. Asked 26.12.2026.

## What is needed

- Do all development of the IDE inside aivrelon. Leave it only when it does not let you do the work, and write that down to fix it.
- While `spring.jpa.open-in-view` is not off, do not warn about an exception where there will be none in a web request.
- Check and format Kotlin not "the old way".

## How we will know it is done

- The rule is written in `AGENTS.md`, the shortcomings in `docs/ide-gaps.md`.
- With `open-in-view` on, controllers are not underlined, and warnings of the others say the web request hides them.
- With `spring.jpa.open-in-view=false` everything is as before.
