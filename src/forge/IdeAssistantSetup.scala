package forge
import scala.annotation.nowarn
import javafx.animation.{KeyFrame, Timeline}
import javafx.application.{Application, Platform}
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.collections.{FXCollections, ObservableList}
import javafx.concurrent.Task
import javafx.event.ActionEvent
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.{Scene, control => jfxc, shape => jfxshape}
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCodeCombination, KeyCombination, KeyEvent}
import javafx.scene.layout.*
import javafx.scene.shape.SVGPath
import javafx.scene.paint.Color
import javafx.stage.{DirectoryChooser, Modality, Popup, Stage, StageStyle}
import javafx.util.Duration
import org.fxmisc.richtext.CodeArea
import org.fxmisc.richtext.LineNumberFactory
import java.nio.file.{Files, Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.{CompletableFuture, Executors, TimeUnit}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.concurrent.duration.*
import scala.util.Try
import scala.util.chaining.*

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
            val command = if kind == CliKind.ChatGPT then Seq(executable, "login", "status") else kind.versionCommand(executable)
            val execution = CliRunner.start(command, Paths.get(System.getProperty("user.dir")), 10.seconds)
            execution.result.whenComplete((result, error) => Platform.runLater(() =>
              val text = if error != null then error.getMessage else result.combinedOutput
              cliStatus.setText(cliStatus.getText.linesIterator.filterNot(_.startsWith(kind.displayName + ":")).mkString("\n") + s"\n${kind.displayName}: $text")
              appendLog("CLI", kind.displayName + " · " + executable + " · " + text)
            ))
          catch case error: Exception => cliStatus.setText(kind.displayName + ": " + error.getMessage)
    )
