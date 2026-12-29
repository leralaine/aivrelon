package forge

import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.DirectoryChooser
import java.nio.file.Path

/** The window for a new project. The work is done by the programs of the libraries themselves. */
object NewProject:
  def open(
    ui: Ui,
    starters: Vector[Starter],
    chosen: Option[String],
    folder: Path,
    help: String => Option[(String, String)],
    browse: String => Unit
  )(create: (Starter, Path, Path) => Unit): Unit =
    val list = ListView[Starter](FXCollections.observableArrayList(starters*))
    list.setPrefWidth(270)
    list.getStyleClass.add("starter-list")
    list.setCellFactory(_ =>
      new ListCell[Starter]:
        override protected def updateItem(item: Starter, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(null)
          setGraphic(if empty || item == null then null
          else
            val first = starters.indexOf(item) == starters.indexWhere(_.group == item.group)
            val box = VBox(1, Ui.label(item.title, "row-title"), Ui.label(item.detail, "muted small wrap"))
            if first then box.getChildren.add(0, Ui.label(item.group, "field-label"))
            box.setMaxWidth(235)
            box)
    )
    val name = TextField()
    val place = TextField(folder.toString)
    val command = Ui.label("", "muted small wrap")
    val problem = Ui.label("", "danger-text wrap")
    val site = Ui.button("", "link-button")(())
    var stage: javafx.stage.Stage = null
    val browseFolder = Ui.button("Browse…") {
      val chooser = DirectoryChooser()
      Some(java.io.File(place.getText)).filter(_.isDirectory).foreach(chooser.setInitialDirectory)
      Option(chooser.showDialog(stage)).foreach(found => place.setText(found.getAbsolutePath))
    }
    HBox.setHgrow(place, Priority.ALWAYS)
    val go = Ui.button("Create", "primary-button") {
      Option(list.getSelectionModel.getSelectedItem).foreach { starter =>
        Starter.prepare(starter, Path.of(place.getText.trim), name.getText.trim) match
          case Left(reason) => problem.setText(reason)
          case Right(made)  =>
            stage.close()
            create(starter, Path.of(place.getText.trim), made)
      }
    }
    def refresh(): Unit = Option(list.getSelectionModel.getSelectedItem).foreach { starter =>
      val missing = help(starter.program).filter(_ => PlatformTools.program(starter.program).isEmpty)
      problem.setText(missing.fold("")(_._1 + " is not installed"))
      site.setText(missing.fold("")(_._2))
      site.setOnAction(_ => missing.foreach(found => browse(found._2)))
      site.setVisible(missing.nonEmpty)
      go.setDisable(missing.nonEmpty || !starter.fits(name.getText.trim))
      command.setText(if starter.fits(name.getText.trim) then starter.shown(name.getText.trim)
      else if starter.program == "dotnet" then "Letters, digits, dots and dashes"
      else "Small letters, digits and dashes")
    }
    list.getSelectionModel.selectedItemProperty().addListener((_, before, now) =>
      if now != null && (name.getText.isEmpty || before != null && name.getText == before.name) then
        name.setText(now.name)
      refresh()
    )
    name.textProperty().addListener((_, _, _) => refresh())
    val where = HBox(6, place, browseFolder)
    val gap = Region()
    VBox.setVgrow(gap, Priority.ALWAYS)
    val side = VBox(
      12,
      Ui.field("Name", name),
      Ui.field("In the folder", where),
      Ui.field("What will run", command),
      Ui.label("The programs and packages come from the internet, from their own makers.", "muted small wrap"),
      problem,
      site,
      gap
    )
    HBox.setHgrow(side, Priority.ALWAYS)
    val middle = HBox(16, list, side)
    VBox.setVgrow(middle, Priority.ALWAYS)
    val cancel = Ui.button("Cancel")(stage.close())
    val space = Region()
    HBox.setHgrow(space, Priority.ALWAYS)
    val body = VBox(14, Ui.label("New project", "window-title"), middle, HBox(8, space, cancel, go))
    stage = ui.window("New project", body, 760, 580)
    val first = chosen.map(title => starters.indexWhere(_.title == title)).filter(_ >= 0).getOrElse(0)
    list.getSelectionModel.select(first)
    list.scrollTo((first - 1).max(0))
    stage.show()
    name.requestFocus()
