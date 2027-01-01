# aivrelon-156: Voice as a component of the window (R1 2.1)

Problem: `IdeVoice` is one of the twenty mixins of `ForgeIde`: it reads and changes the assistant's fields, its state
(`activeVoice`, `recording`, `fetchingVoice`) lives on the window object, and any part of the window can touch it.
It is the first leaf that `docs/architecture-plan.md` 2.1 moves.

What changes: a class `VoiceInput` with its dependencies in the constructor (the assistant's text and Send button,
the hint, whether the assistant answers, the chat, the status, the task list, `Ui`, the listening program, dictation or
Whisper). It owns its button and its state; the public surface is `button`, `toggle()`, `busy` and `close()`.
`IdeVoice` is gone; `IdeAssistant` holds `voice`; `ForgeIde.stop` calls `voice.close()`. `WindowRuleTest` checks the
components of the window like the `Ide*.scala` parts.

How we check: `AppVoiceTest` on `AppSuite` (the button stands in the assistant; a script that stands in for the
listening program writes its words into the assistant's text; silence and a missing program are reported),
`WindowRuleTest`, `scripts/check.sh`, `scripts/check.sh --all`, `scripts/format.sh --test`.
