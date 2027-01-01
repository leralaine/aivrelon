# aivrelon-156: done

What changed:
- `src/forge/VoiceInput.scala` (new): voice input as a class with its dependencies in the constructor: the assistant's
  text and Send button, the hint, whether the assistant answers, the chat, the status, the task list, `Ui`, the
  listening program and whether it dictates (macOS) or lets Whisper write down a recording. It owns its button and its
  state (the running program, the recording, the download); its surface is `button`, `toggle()`, `busy`, `close()`.
  The code is that of `IdeVoice`, with the window's fields replaced by the constructor's.
- `IdeVoice.scala` is gone, so `ForgeIde` mixes in one trait less; `IdeProjects` lost `activeVoice` and `voiceButton`;
  `IdeAssistant` holds `voice` and puts `voice.button` into its row; `ForgeIde.stop` calls `voice.close()`.
- `WindowRuleTest`: the rule "no new slow work on the window's thread" also reads the components that left the window
  (`VoiceInput.scala` keeps the five places `IdeVoice.scala` had).
- `AppVoiceTest` (new, on `AppSuite`): the Voice button of the assistant is the component's; a shell script that
  stands in for the listening program writes its words into the assistant's text and leaves Send on; silence and a
  missing program are reported in the chat. No microphone is used.

Checks:
- `scripts/check.sh` (27 related suites, `AppVoiceTest` and `WindowRuleTest` among them): exit 0.
- `scripts/check.sh --all`: 157 suites; all passed except `ModelCommandTest`, `ProjectTest` and `LaunchTest`, which
  share Java preferences; run alone afterwards they pass (exit 0).
- `scripts/format.sh --test`: exit 0.

Not checked: the real window and a real microphone (rules: no real aivrelon window; the test must not listen). The
Whisper path (Windows, Linux) is moved unchanged but not driven by a test: it needs a recording.

## Map for the next branches of R1 2.1

Leaves left, in order: `IdeDownloads` (174 lines), `IdeAppearance` (282), `IdeSettings` (401); then running and
debugging, the editor, `IdeProjects` last, with a `Workbench` model without JavaFX for `project`, the open files and
the generation counters. Pattern of this branch: a class `<Name>` with the window's fields it needs in its constructor,
the window holds it in the trait that shows it (not in `IdeProjects` or `ForgeIde`: no new members there), an
`AppSuite` test first, and the file added to `components` in `WindowRuleTest`.
