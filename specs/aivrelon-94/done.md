# aivrelon-94: what was done

For Plugin Studio: a long request to AI is visible as it goes and is limited not by total time but by silence.

- `CliRunner.prompt` can hand out a program's output as it appears (`watch`) and stop it after a long silence
  (`silence`). For Claude the streaming output is used for this.
- The chat in the IDE itself works as before.

Checked by a test: a talking program is not stopped, a silent one is. The streaming output was not checked with a real answer
of Claude: its sign-in had expired.
