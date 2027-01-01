package forge

import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions

/** Voice input as a component of the window: its button stands in the assistant, and what the listening program hears
  * goes into the assistant's text. A script stands in for the program, so no microphone is used.
  */
class AppVoiceTest extends AppSuite:
  private def listener(lines: Vector[String], exit: Int): Path =
    val script = Files.createTempFile("aivrelon-voice", ".sh")
    Files.writeString(script, "#!/bin/sh\n" + lines.map(line => s"echo '$line'\n").mkString + s"exit $exit\n")
    Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"))
    script

  private def voice(helper: Path, said: StringBuilder) = on(VoiceInput(
    ide.aiInput,
    ide.sendButton,
    ide.aiInputHint,
    () => false,
    (role, text) => said.append(role + ": " + text + "\n"),
    ide.setStatus,
    ide.taskQueue,
    ide.ui,
    () => helper,
    dictation = true
  ))

  test("the Voice button of the assistant belongs to the voice component") {
    assert(on(nodes(ide.root).contains(ide.voice.button)), "no Voice button in the window")
    assertEquals(on(ide.voice.button.getText), "Voice")
    assert(!on(ide.voice.busy))
  }

  test("what the program hears is written into the assistant's text") {
    assume(!PlatformTools.windows, "the stand-in program is a shell script")
    on(ide.aiInput.setText("Explain"))
    val said = StringBuilder()
    val input = voice(
      listener(
        Vector(
          """{"type":"ready"}""",
          """{"type":"final","lang":"en","words":[{"t":"this","p":0},{"t":"file","p":0}]}"""
        ),
        0
      ),
      said
    )
    on(input.toggle())
    waitFor("the text is heard")(!input.busy && ide.aiInput.getText == "Explain this file.")
    assertEquals(on(ide.state.status.get), "Speech recognized · review the text and press Send")
    assertEquals(on(input.button.getText), "Voice")
    assert(on(ide.aiInput.isEditable && !ide.sendButton.isDisabled))
    assertEquals(said.toString, "")
  }

  test("a program that hears nothing says so, and a missing one is named") {
    assume(!PlatformTools.windows, "the stand-in program is a shell script")
    val said = StringBuilder()
    val quiet = voice(listener(Vector("""{"type":"ready"}"""), 3), said)
    on(quiet.toggle())
    waitFor("the program ends")(!quiet.busy && said.nonEmpty)
    assert(said.toString.contains("No speech heard"), said.toString)
    said.clear()
    val missing = voice(Path.of("no-such-program"), said)
    on(missing.toggle())
    assert(said.toString.contains("VoiceCapture is not built"), said.toString)
    assert(!on(missing.busy))
  }
