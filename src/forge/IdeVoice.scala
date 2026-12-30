package forge
import javafx.application.Platform
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Files, Path, Paths}
import scala.concurrent.duration.*
import scala.util.Try

/** Voice input. A part of the main window. */
private[forge] trait IdeVoice:
  app: ForgeIde =>

  private[forge] def toggleVoice(): Unit =
    if activeVoice.nonEmpty then
      activeVoice.foreach(execution =>
        Problems.ignore("Whisper that has ended needs no line")(execution.process.getOutputStream.write("\n".getBytes))
        Try(execution.process.getOutputStream.flush())
      )
      voiceButton.setText("Processing...")
      aiInput.setPromptText("Recognizing speech...")
      voiceButton.setDisable(true)
    else
      val helper = nativeHelper()
      if !Files.isExecutable(helper) then
        appendChat(
          "error",
          "VoiceCapture is not built or not found. Run ./build.sh and check macOS microphone and speech permissions."
        )
      else
        try
          val written = aiInput.getText
          var heard = ""
          def show(text: String): Unit =
            heard = text
            aiInput.setText((written.stripTrailing + " " + text).trim)
            aiInput.positionCaret(aiInput.getLength)
          val execution = CliRunner.start(
            Seq(helper.toString),
            Paths.get(System.getProperty("user.dir")),
            5.minutes,
            onLine = Some(line =>
              Dictation.parse(line).foreach(event =>
                Platform.runLater(() =>
                  event match
                    case DictationEvent.Ready =>
                      aiInput.setPromptText("Listening... Speak, then press Stop recording")
                      setStatus("Listening · speak English or Russian for up to 2 minutes")
                    case DictationEvent.Loading => setStatus("macOS is installing its speech model · this happens once")
                    case DictationEvent.Heard(text, _) => show(text)
                )
              )
            )
          )
          taskQueue.track("Voice · listening", "voice", execution)
          activeVoice = Some(execution)
          aiInput.setEditable(false)
          sendButton.setDisable(true)
          voiceButton.setText("Stop recording")
          aiInput.setPromptText("Starting the microphone...")
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              activeVoice = None
              voiceButton.setText("Voice")
              voiceButton.setDisable(false)
              sendButton.setDisable(activeAi.nonEmpty)
              aiInput.setEditable(true)
              aiInput.setPromptText(aiInputHint)
              if error != null then appendChat("error", error.getMessage)
              else if result.exitCode == 0 && heard.nonEmpty then
                setStatus("Speech recognized · review the text and press Send")
              else
                appendChat(
                  "error",
                  if result.exitCode == 3 then "No speech heard. Check the microphone, then try again."
                  else if result.stderr.trim.nonEmpty then result.stderr.trim
                  else
                    "macOS stopped voice input. Allow aivrelon under System Settings → Privacy & Security → Microphone."
                )
            )
          )
        catch case error: Exception => appendChat("error", "Voice helper: " + error.getMessage)

  private[forge] var recording = Option.empty[Voice.Recorder]
  private[forge] var fetchingVoice = false

  private[forge] def voiceError(text: String): Unit =
    appendChat("error", text)
    ()

  /** Voice on Windows and Linux: record, then let Whisper on this computer write it down. */
  private[forge] def toggleWhisper(): Unit = recording match
    case Some(recorder) => finishRecording(recorder)
    case None           =>
      val folder = Voice.folder()
      (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
        case (Some(_), Some(_)) =>
          try
            recording = Some(Voice.Recorder(() => Platform.runLater(() => recording.foreach(finishRecording))))
            voiceButton.setText("Stop recording")
            sendButton.setDisable(true)
            setStatus("Listening · speak Russian or English for up to 2 minutes, then press Stop recording")
          catch case error: Exception => voiceError("The microphone did not start: " + InBackground.message(error))
        case (program, model) => setUpVoice(folder, program.isEmpty, model.isEmpty)

  private[forge] def finishRecording(recorder: Voice.Recorder): Unit =
    recording = None
    val samples = recorder.stop()
    val folder = Voice.folder()
    def rest(): Unit =
      voiceButton.setText("Voice")
      voiceButton.setDisable(false)
      sendButton.setDisable(activeAi.nonEmpty)
    (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
      case (Some(program), Some(model)) if !Voice.silent(samples) =>
        voiceButton.setText("Recognizing...")
        voiceButton.setDisable(true)
        setStatus("Whisper writes down what you said · this takes a while without a fast video card")
        val written = aiInput.getText
        try
          val sound = Files.createTempFile("aivrelon-voice", ".wav")
          Voice.wave(samples, sound)
          val execution = CliRunner.start(
            Voice.command(program, model, sound, Runtime.getRuntime.availableProcessors() - 1),
            folder,
            5.minutes
          )
          taskQueue.track("Voice · writing down", "voice", execution)
          activeVoice = Some(execution)
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              activeVoice = None
              Problems.ignore("A recording in the temporary folder is emptied by the system")(
                Files.deleteIfExists(sound)
              )
              rest()
              val text = if error == null && result.exitCode == 0 then Voice.clean(result.stdout) else ""
              if text.nonEmpty then
                aiInput.setText((written.stripTrailing + " " + text).trim)
                aiInput.positionCaret(aiInput.getLength)
                setStatus("Speech recognized · review the text and press Send")
              else
                voiceError(if error != null then error.getMessage
                else if result.exitCode != 0 then "Whisper stopped: " + result.stderr.takeRight(600).trim
                else "No words were heard. Try again.")
            )
          )
        catch
          case error: Exception =>
            rest()
            voiceError("Voice input: " + InBackground.message(error))
      case _ =>
        rest()
        voiceError("No speech heard. Check the microphone, then try again.")

  /** Says what is missing, how large it is and where it comes from, and gets it after a yes. */
  private[forge] def setUpVoice(folder: Path, noProgram: Boolean, noModel: Boolean): Unit =
    val windows = AiSetup.here == AiSetup.System.Windows
    if fetchingVoice then setStatus("Voice input is still downloading")
    else if noProgram && !windows then
      if PlatformTools.program("pacman").isEmpty then
        voiceError(
          "Voice input needs the program whisper.cpp. Install it so that the command whisper-cli works, then press Voice again."
        )
      else if ui.confirm(
          "Install Whisper?",
          "Voice input needs the program whisper.cpp. A terminal opens and runs:\n\nsudo pacman -S --needed whisper-cpp\n\nWhen it is done, press Voice again.",
          "Install"
        )
      then
        AiSetup.openTerminal(
          "sudo pacman -S --needed whisper-cpp",
          "Done. Close this window and press Voice again."
        ).left.foreach(voiceError)
    else
      val wanted = Vector(Option.when(noProgram)(Voice.windowsProgram), Option.when(noModel)(Voice.model)).flatten
      val list = wanted.map(file =>
        s"• ${file.name}, ${file.megabytes} MB, from ${java.net.URI.create(file.url).getHost}"
      ).mkString("\n")
      if ui.confirm(
          "Download voice input?",
          s"Speech is recognized on this computer, nothing you say is sent anywhere. To do that aivrelon downloads once:\n\n$list\n\nto $folder",
          "Download"
        )
      then
        fetchingVoice = true
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        // What this download adds that was not there before: removed when it is stopped.
        val whisperWasThere = Files.exists(folder.resolve("whisper"))
        val bar = ProgressBar(0)
        bar.setPrefWidth(440)
        val name = Label(wanted.head.name)
        val percent = Label("0%")
        val cancel = Ui.button("Cancel")(stopped.set(true))
        val body =
          VBox(12, Ui.label("Downloading voice input", "window-title"), name, bar, percent, Ui.row(Ui.space(), cancel))
        // The window's cross stops the download too: nothing goes on in the background.
        val window = ui.window("Voice input", body, 480, 230)
        window.setOnCloseRequest(_ => stopped.set(true))
        window.show()
        def progress(file: String)(value: Int): Unit = Platform.runLater { () =>
          name.setText(file)
          bar.setProgress(value / 100.0)
          percent.setText(s"$value%")
          setStatus(s"Downloading $file · $value%")
        }
        InBackground(wanted.foreach { file =>
          val got = Voice.fetch(file, folder, progress(file.name), () => stopped.get)
          if file == Voice.windowsProgram then
            Voice.unpack(got, folder.resolve("whisper"))
            Files.delete(got)
        }) { outcome =>
          fetchingVoice = false
          window.close()
          outcome.fold(
            error =>
              if stopped.get then
                if !whisperWasThere then
                  Problems.ignore("A program that was downloaded only for this stays until the next try")(
                    TreeFiles.erase(folder.resolve("whisper"))
                  )
                setStatus("Voice download stopped. Nothing unfinished is kept.")
              else voiceError("The download did not finish: " + InBackground.message(error)),
            _ => setStatus("Voice input is ready · press Voice and speak")
          )
        }
