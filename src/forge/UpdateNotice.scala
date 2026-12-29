package forge

import javafx.animation.{KeyFrame, PauseTransition, Timeline}
import javafx.application.Platform
import javafx.beans.property.{SimpleBooleanProperty, SimpleObjectProperty, SimpleStringProperty}
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.util.Duration
import java.nio.file.{Path, Paths}
import java.util.prefs.Preferences
import scala.util.{Failure, Success}

/** Looks for a newer release of the chosen channel and says so quietly in the status bar. Nothing is closed or blocked.
  * A program that can replace itself (`app`, on a Mac) installs the downloaded file after it is closed, and on the
  * rolling channel downloads it by itself. Elsewhere a person downloads and installs.
  */
final class UpdateNotice(preferences: Preferences, current: Option[String], app: Option[Path], quit: () => Unit):
  private val found = SimpleObjectProperty[Option[Update]](None)
  private val file = SimpleObjectProperty[Option[Path]](None)
  private val words = SimpleStringProperty("")
  private val busy = SimpleBooleanProperty(false)
  private val hidden = SimpleStringProperty(preferences.get("update.dismissed", ""))

  def channel: UpdateChannel = UpdateChannel.of(preferences.get("update.channel", ""))
  private def automatic = preferences.getBoolean("update.check", true)

  /** Soon after the start, so it does not slow it down, and then a few times a day. */
  def start(): Unit = if current.nonEmpty then
    val first = PauseTransition(Duration.seconds(20))
    first.setOnFinished(_ => if automatic then check(asked = false))
    first.play()
    val again = Timeline(KeyFrame(Duration.hours(6), _ => if automatic then check(asked = false)))
    again.setCycleCount(javafx.animation.Animation.INDEFINITE)
    again.play()

  /** The script that waits for the program to close. */
  private var installer = Option.empty[Process]
  private def updates = SelfUpdate.folder(Paths.get(System.getProperty("user.home")))
  private def again = updates.resolve("restart")

  /** GitHub refuses for a while after many questions from one address: better ask again than wait for hours. */
  private val retry = PauseTransition(Duration.minutes(20))
  retry.setOnFinished(_ => if automatic then check(asked = false))

  private def again20(): Unit = retry.playFromStart()

  private def forget(): Unit =
    installer.foreach(_.destroy())
    installer = None
    found.set(None)
    file.set(None)

  /** When the person did not ask, a problem is not worth their attention. */
  def check(asked: Boolean): Unit = current.foreach { version =>
    if !busy.get then
      busy.set(true)
      if asked then words.set("Looking…")
      val wanted = channel
      InBackground {
        val token = VersionControl.savedLogin("github.com").map(_._2).getOrElse("")
        val pacman = !PlatformTools.mac && !PlatformTools.windows && PlatformTools.program("pacman").nonEmpty
        UpdateSource.find(
          UpdateSource(token).releases(),
          wanted,
          version,
          UpdateSource.fits(_, PlatformTools.mac, PlatformTools.windows, pacman)
        )
      } { result =>
        busy.set(false)
        // The channel was changed while looking.
        if wanted != channel then check(asked)
        else
          result match
            case Success(update) =>
              if update.map(_.release) != found.get.map(_.release) then
                forget()
                found.set(update)
              if file.get.isEmpty then
                words.set(update.fold("You have the newest version of this channel.")(one =>
                  s"aivrelon ${number(one)} is available."
                ))
                if app.nonEmpty && wanted == UpdateChannel.Rolling && automatic then download()
            case Failure(problem) => if asked then words.set(InBackground.message(problem)) else retry.playFromStart()
      }
  }

  private def number(update: Update) = update.release.tag.drop(1)

  private def download(): Unit = found.get.foreach { update =>
    if !busy.get then
      busy.set(true)
      words.set("Downloading…")
      val folder = app.fold(Paths.get(System.getProperty("user.home"), "Downloads"))(_ => updates)
      InBackground {
        val token = VersionControl.savedLogin("github.com").map(_._2).getOrElse("")
        var shown = 0
        // Another window may have brought it, or a part of it may be here from the last time.
        val here = app.flatMap(_ => UpdateSource.ready(update.file, folder))
        if app.nonEmpty then
          SelfUpdate.clear(folder, Set(UpdateSource.partName(update.file)) ++ here.map(_.getFileName.toString))
        here.getOrElse(UpdateSource(token).download(
          update.file,
          folder,
          part =>
            val percent = (part * 100).toInt
            if percent != shown then
              shown = percent
              Platform.runLater(() => words.set(s"Downloading… $percent%"))
        ))
      } { result =>
        busy.set(false)
        result match
          // The channel was changed while downloading.
          case Success(_) if !found.get.contains(update) => check(asked = false)
          case Success(path)                             =>
            file.set(Some(path))
            app match
              case Some(program) =>
                installer = Some(SelfUpdate.waitAndInstall(program, path, again))
                words.set(s"aivrelon ${number(update)} is ready. It is installed when you quit.")
              case None => words.set(s"Downloaded ${path.getFileName} to Downloads. Install it when you like.")
          case Failure(problem) =>
            words.set("Not downloaded. " + InBackground.message(problem))
            // The next look would find the same release and leave it at that.
            if app.nonEmpty && automatic then again20()
      }
  }

  private def restart(): Unit =
    java.nio.file.Files.writeString(again, "")
    quit()

  /** Download, or once that is done, restart into the new version or show where the file is. */
  private def action(): Button =
    val button = Ui.button("Download")(file.get.fold(download())(path =>
      if app.nonEmpty then restart() else TreeFiles.reveal(path)
    ))
    val done = if app.nonEmpty then "Restart now" else "Show file"
    button.textProperty.bind(javafx.beans.binding.Bindings.createStringBinding(
      () => if file.get.isEmpty then "Download" else done,
      file
    ))
    button.disableProperty.bind(busy)
    button

  private def shownWhen(node: javafx.scene.Node, condition: => Boolean, watched: javafx.beans.Observable*): Unit =
    node.visibleProperty.bind(javafx.beans.binding.Bindings.createBooleanBinding(() => condition, watched*))
    node.managedProperty.bind(node.visibleProperty)

  /** The small notice in the status bar; it takes no room until there is something to say. */
  def chip(): HBox =
    val text = Label()
    text.textProperty.bind(words)
    val later = Ui.button("Not now", "link-button")(found.get.foreach { update =>
      preferences.put("update.dismissed", update.release.tag)
      hidden.set(update.release.tag)
    })
    val box = HBox(8, text, action(), later)
    box.setAlignment(Pos.CENTER_LEFT)
    shownWhen(box, found.get.exists(_.release.tag != hidden.get), found, hidden)
    box

  /** The part of the Updates tab of Configure. */
  def pane(): VBox =
    val auto = CheckBox("Look for new versions by itself")
    auto.setSelected(automatic)
    auto.setOnAction(_ => preferences.putBoolean("update.check", auto.isSelected))
    val look = Ui.button("Check now")(check(asked = true))
    look.disableProperty.bind(busy)
    val download = action()
    shownWhen(download, found.get.nonEmpty, found)
    val text = Label()
    text.setWrapText(true)
    text.getStyleClass.addAll("muted", "small")
    if current.isEmpty then
      text.setText("A development build does not look for updates.")
      look.disableProperty.unbind()
      look.setDisable(true)
    else text.textProperty.bind(words)
    VBox(10, auto, HBox(8, look, download), text)

  /** Another channel may offer another release. */
  def channelChanged(): Unit =
    forget()
    words.set("")
    check(asked = true)
