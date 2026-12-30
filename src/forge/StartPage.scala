package forge

import java.nio.file.Path
import javafx.scene.control.{Button, ScrollPane}
import javafx.scene.layout.{HBox, VBox}

/** What the editor shows when no project is open: the ways to start and the folders opened before. */
object StartPage:
  case class Actions(
    open: () => Unit,
    create: () => Unit,
    cloneRepository: () => Unit,
    recent: () => Vector[Path],
    openRecent: Path => Unit,
    close: () => Unit,
    assistantOn: () => Boolean = () => false
  )

  /** A title and, smaller and quieter under it, what it does. */
  private def card(title: String, words: String, action: () => Unit): Button =
    val button = Ui.button("", "start-card")(action())
    button.setGraphic(VBox(4, Ui.label(title, "start-card-title"), Ui.label(words, "muted small wrap")))
    button.setAccessibleText(title)
    button.setPrefSize(210, 84)
    button

  def content(actions: Actions): ScrollPane =
    val cards = HBox(
      12,
      card("Open Project", "Choose a folder", actions.open),
      card("New Project", "Java, Kotlin, Python and more", actions.create),
      card("Clone Repository", "Open from a Git address", actions.cloneRepository)
    )
    val folders = actions.recent()
    val recent = VBox(
      4,
      (Ui.label("Recent projects", "field-label") +:
        (if folders.isEmpty then Vector(Ui.label("Nothing yet.", "muted"))
         else
           folders.map(folder =>
             Ui.button(s"${folder.getFileName}   ${folder.getParent}", "link-button")(actions.openRecent(folder))
           ))).map(node => node: javafx.scene.Node)*
    )
    val page = VBox(
      18,
      Ui.label("Make room for your work.", "start-title"),
      Ui.label(
        "Open a project, or go on in the editor. " +
          (if actions.assistantOn() then "The assistant is on: it is in the panel on the right."
           else "The assistant stays off until you turn it on."),
        "muted wrap"
      ),
      cards,
      recent,
      Ui.button("Back to the Editor")(actions.close())
    )
    page.getStyleClass.add("start-page")
    val scroll = ScrollPane(page)
    scroll.setFitToWidth(true)
    scroll.setFitToHeight(true)
    scroll.getStyleClass.add("start-scroll")
    scroll
