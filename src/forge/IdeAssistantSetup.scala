package forge
import javafx.application.Platform
import java.nio.file.Paths
import scala.concurrent.duration.*

/** Installing the programs of the AI and signing in. A part of the main window. */
private[forge] trait IdeAssistantSetup:
  app: ForgeIde =>

  private[forge] def checkCliVersions(): Unit =
    cliStatus.setText("Local AI providers")
    CliKind.values.toSeq.foreach(kind =>
      CliLocator.locate(kind, refresh = true) match
        case None =>
          appendLog("CLI", kind.displayName + " not found")
          cliStatus.setText(cliStatus.getText + s"\n${kind.displayName}: not found")
        case Some(executable) =>
          try
            val command =
              if kind == CliKind.ChatGPT then Seq(executable, "login", "status") else kind.versionCommand(executable)
            val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 10.seconds)
            execution.result.whenComplete((result, error) =>
              Platform.runLater(() =>
                val text = if error != null then error.getMessage else result.combinedOutput
                cliStatus.setText(cliStatus.getText.linesIterator.filterNot(_.startsWith(kind.displayName +
                  ":")).mkString("\n") + s"\n${kind.displayName}: $text")
                appendLog("CLI", kind.displayName + " · " + executable + " · " + text)
              )
            )
          catch case error: Exception => cliStatus.setText(kind.displayName + ": " + error.getMessage)
    )
