package forge

import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import scala.concurrent.duration.*

object DockerPanel:
  trait Ide:
    def root: Option[Path]
    def ui: Ui
    def log(text: String): Unit

/** The Docker side panel: the containers that are really there. */
final class DockerPanel(ide: DockerPanel.Ide):
  private val list = VBox(8)
  private val status = Ui.label("", "muted small wrap")
  private var asked = 0

  def view(): VBox =
    val scroll = ScrollPane(list)
    scroll.setFitToWidth(true)
    scroll.getStyleClass.add("plain-scroll")
    val compose = ide.root.flatMap(root => Docker.compose(root).map(root -> _)).map { (root, file) =>
      Ui.row(
        Ui.label(file, "row-title"),
        Ui.button("Up", "primary-button") {
          if ide.ui.confirm(
              "Start the services of " + file + "?",
              "Docker may download images and build them.",
              "Start"
            )
          then
            act(Vector("compose", "-f", file, "up", "--detach"), root, 15.minutes, "Starting…")
        },
        Ui.button("Stop")(act(Vector("compose", "-f", file, "stop"), root, 2.minutes, "Stopping…"))
      )
    }
    val body = VBox(8, Ui.row(Ui.button("Refresh")(refresh())))
    compose.foreach(body.getChildren.add(_))
    body.getChildren.addAll(status, scroll)
    body.getStyleClass.add("side-view")
    VBox.setVgrow(scroll, Priority.ALWAYS)
    VBox.setVgrow(body, Priority.ALWAYS)
    val box = VBox(Ui.paneHeader("Docker"), body)
    VBox.setVgrow(box, Priority.ALWAYS)
    refresh()
    box

  private def refresh(): Unit =
    asked += 1
    val number = asked
    status.setText("Asking Docker...")
    InBackground(Docker.containers()) { done =>
      if number == asked then
        list.getChildren.clear()
        done.toEither.left.map(InBackground.message).flatten match
          case Left(problem) => status.setText(problem)
          case Right(found)  =>
            status.setText(if found.isEmpty then "No containers yet."
            else s"${found.count(_.running)} of ${found.size} running")
            found.foreach(item => list.getChildren.add(card(item)))
    }

  private def card(item: DockerContainer): VBox =
    val pill = Label(if item.running then "Running" else "Stopped")
    pill.getStyleClass.addAll("status-pill", if item.running then "success" else "neutral")
    val home = Path.of(sys.props("user.home"))
    val actions = HBox(
      6,
      Ui.button(if item.running then "Stop" else "Start")(act(
        Vector(if item.running then "stop" else "start", item.name),
        home,
        1.minute,
        "Waiting for Docker…"
      )),
      Ui.button("Restart", "link-button")(act(Vector("restart", item.name), home, 1.minute, "Restarting…")),
      Ui.button("Logs", "link-button")(logs(item))
    )
    actions.setAlignment(Pos.CENTER_RIGHT)
    val name = Ui.label(item.name, "row-title")
    name.setMnemonicParsing(false)
    val card = VBox(6, HBox(8, name, pill), Ui.label(item.image + "  ·  " + item.status, "muted tiny wrap"))
    if item.ports.nonEmpty then card.getChildren.add(Ui.label(item.ports, "muted tiny wrap"))
    card.getChildren.add(actions)
    card.getStyleClass.add("card")
    card

  private def act(arguments: Vector[String], folder: Path, patience: FiniteDuration, waiting: String): Unit =
    status.setText(waiting)
    InBackground(Docker.run(arguments, folder, patience)) { done =>
      done.toEither.left.map(InBackground.message).flatten match
        case Left(problem) => status.setText(problem.takeRight(600))
        case Right(_)      =>
          ide.log("docker " + arguments.mkString(" "))
          refresh()
    }

  private def logs(item: DockerContainer): Unit =
    InBackground(Docker.run(Vector("logs", "--tail", "500", item.name))) { done =>
      val text = TextArea(done.toEither.left.map(InBackground.message).flatten.fold(identity, identity))
      text.setEditable(false)
      text.getStyleClass.add("code-output")
      ide.ui.window("Logs · " + item.name, VBox(text), 760, 520).show()
      VBox.setVgrow(text, Priority.ALWAYS)
    }
