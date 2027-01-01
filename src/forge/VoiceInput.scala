package forge
import javafx.application.Platform
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Files, Path, Paths}
import scala.concurrent.duration.*
import scala.util.Try

/** Voice input of the assistant: Apple's dictation on macOS, Whisper on this computer on Windows and Linux. A component
  * of the main window: it knows only what it is given, and the window holds its button.
  *
  * @param input
  *   the assistant's text, where what is heard is written
  * @param send
  *   the assistant's Send button, off while somebody speaks
  * @param hint
  *   what `input` says when it is empty
  * @param asking
  *   whether the assistant is answering, so Send stays off afterwards
  * @param chat
  *   writes a message of a role ("error") into the assistant's conversation
  * @param helper
  *   the program that listens on macOS
  * @param dictation
  *   whether that program listens (macOS) or Whisper writes down a recording
  */
private[forge] final class VoiceInput(
  input: TextArea,
  send: Button,
  hint: String,
  asking: () => Boolean,
  chat: (String, String) => Unit,
  status: String => Unit,
  tasks: TaskQueue,
  ui: Ui,
  helper: () => Path,
  dictation: Boolean = PlatformTools.mac
):
  val button: Button = Button("Voice")
  button.setOnAction(_ => toggle())
  private var active: Option[CliExecution] = None

  /** Starts listening, or stops and writes down what was heard. */
  def toggle(): Unit = if dictation then dictate() else whisper()

  /** Whether it listens or writes down now. */
  def busy: Boolean = active.nonEmpty || recording.nonEmpty

  /** Stops everything when the window closes. */
  def close(): Unit =
    active.foreach(_.cancel())
    active = None
    recording.foreach(_.stop())
    recording = None

  private def dictate(): Unit =
    if active.nonEmpty then
      active.foreach(execution =>
        Problems.ignore("Whisper that has ended needs no line")(execution.process.getOutputStream.write("\n".getBytes))
        Try(execution.process.getOutputStream.flush())
      )
      button.setText("Processing...")
      input.setPromptText("Recognizing speech...")
      button.setDisable(true)
    else
      val program = helper()
      if !Files.isExecutable(program) then
        chat(
          "error",
          "VoiceCapture is not built or not found. Run ./build.sh and check macOS microphone and speech permissions."
        )
      else
        try
          val written = input.getText
          var heard = ""
          def show(text: String): Unit =
            heard = text
            input.setText((written.stripTrailing + " " + text).trim)
            input.positionCaret(input.getLength)
          val execution = CliRunner.start(
            Seq(program.toString),
            Paths.get(System.getProperty("user.dir")),
            5.minutes,
            onLine = Some(line =>
              Dictation.parse(line).foreach(event =>
                Platform.runLater(() =>
                  event match
                    case DictationEvent.Ready =>
                      input.setPromptText("Listening... Speak, then press Stop recording")
                      status("Listening · speak English or Russian for up to 2 minutes")
                    case DictationEvent.Loading => status("macOS is installing its speech model · this happens once")
                    case DictationEvent.Heard(text, _) => show(text)
                )
              )
            )
          )
          tasks.track("Voice · listening", "voice", execution)
          active = Some(execution)
          input.setEditable(false)
          send.setDisable(true)
          button.setText("Stop recording")
          input.setPromptText("Starting the microphone...")
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              active = None
              button.setText("Voice")
              button.setDisable(false)
              send.setDisable(asking())
              input.setEditable(true)
              input.setPromptText(hint)
              if error != null then chat("error", error.getMessage)
              else if result.exitCode == 0 && heard.nonEmpty then
                status("Speech recognized · review the text and press Send")
              else
                chat(
                  "error",
                  if result.exitCode == 3 then "No speech heard. Check the microphone, then try again."
                  else if result.stderr.trim.nonEmpty then result.stderr.trim
                  else
                    "macOS stopped voice input. Allow aivrelon under System Settings → Privacy & Security → Microphone."
                )
            )
          )
        catch case error: Exception => chat("error", "Voice helper: " + error.getMessage)

  private var recording = Option.empty[Voice.Recorder]
  private var fetching = false

  private def failed(text: String): Unit = chat("error", text)

  /** Voice on Windows and Linux: record, then let Whisper on this computer write it down. */
  private def whisper(): Unit = recording match
    case Some(recorder) => finishRecording(recorder)
    case None           =>
      val folder = Voice.folder()
      (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
        case (Some(_), Some(_)) =>
          try
            recording = Some(Voice.Recorder(() => Platform.runLater(() => recording.foreach(finishRecording))))
            button.setText("Stop recording")
            send.setDisable(true)
            status("Listening · speak Russian or English for up to 2 minutes, then press Stop recording")
          catch case error: Exception => failed("The microphone did not start: " + InBackground.message(error))
        case (program, model) => setUp(folder, program.isEmpty, model.isEmpty)

  private def finishRecording(recorder: Voice.Recorder): Unit =
    recording = None
    val samples = recorder.stop()
    val folder = Voice.folder()
    def rest(): Unit =
      button.setText("Voice")
      button.setDisable(false)
      send.setDisable(asking())
    (Voice.program(folder, AiSetup.here, PlatformTools.program), Voice.modelFile(folder)) match
      case (Some(program), Some(model)) if !Voice.silent(samples) =>
        button.setText("Recognizing...")
        button.setDisable(true)
        status("Whisper writes down what you said · this takes a while without a fast video card")
        val written = input.getText
        try
          val sound = Files.createTempFile("aivrelon-voice", ".wav")
          Voice.wave(samples, sound)
          val execution = CliRunner.start(
            Voice.command(program, model, sound, Runtime.getRuntime.availableProcessors() - 1),
            folder,
            5.minutes
          )
          tasks.track("Voice · writing down", "voice", execution)
          active = Some(execution)
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              active = None
              Problems.ignore("A recording in the temporary folder is emptied by the system")(
                Files.deleteIfExists(sound)
              )
              rest()
              val text = if error == null && result.exitCode == 0 then Voice.clean(result.stdout) else ""
              if text.nonEmpty then
                input.setText((written.stripTrailing + " " + text).trim)
                input.positionCaret(input.getLength)
                status("Speech recognized · review the text and press Send")
              else
                failed(if error != null then error.getMessage
                else if result.exitCode != 0 then "Whisper stopped: " + result.stderr.takeRight(600).trim
                else "No words were heard. Try again.")
            )
          )
        catch
          case error: Exception =>
            rest()
            failed("Voice input: " + InBackground.message(error))
      case _ =>
        rest()
        failed("No speech heard. Check the microphone, then try again.")

  /** Says what is missing, how large it is and where it comes from, and gets it after a yes. */
  private def setUp(folder: Path, noProgram: Boolean, noModel: Boolean): Unit =
    val windows = AiSetup.here == AiSetup.System.Windows
    if fetching then status("Voice input is still downloading")
    else if noProgram && !windows then
      if PlatformTools.program("pacman").isEmpty then
        failed(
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
        ).left.foreach(failed)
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
        fetching = true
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
          status(s"Downloading $file · $value%")
        }
        InBackground(wanted.foreach { file =>
          val got = Voice.fetch(file, folder, progress(file.name), () => stopped.get)
          if file == Voice.windowsProgram then
            Voice.unpack(got, folder.resolve("whisper"))
            Files.delete(got)
        }) { outcome =>
          fetching = false
          window.close()
          outcome.fold(
            error =>
              if stopped.get then
                if !whisperWasThere then
                  Problems.ignore("A program that was downloaded only for this stays until the next try")(
                    TreeFiles.erase(folder.resolve("whisper"))
                  )
                status("Voice download stopped. Nothing unfinished is kept.")
              else failed("The download did not finish: " + InBackground.message(error)),
            _ => status("Voice input is ready · press Voice and speak")
          )
        }
