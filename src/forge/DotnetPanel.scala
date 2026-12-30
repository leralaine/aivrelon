package forge

import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import PanelParts.*

/** The side panel of a folder with .NET projects. */
final class DotnetPanel(ui: Ui, ide: DotnetPanel.Ide):
  val pane: VBox = VBox()
  VBox.setVgrow(pane, Priority.ALWAYS)
  private var all = Option.empty[Dotnet]
  private var chosen = Option.empty[Path]
  private var updates = Map.empty[String, String]
  def show(found: Option[Dotnet]): Unit =
    if found.map(_.projects.map(_.file)) != all.map(_.projects.map(_.file)) then updates = Map.empty
    all = found
    draw()

  /** The project that is chosen here, first one that runs by itself. */
  def current: Option[DotnetProject] = all.flatMap(found =>
    found.projects.find(item => chosen.contains(item.file)).orElse(found.projects.find(_.runs)).orElse(
      found.projects.headOption
    )
  )

  private def run(name: String, command: Vector[String], done: Boolean => Unit = _ => ()): Unit =
    all.foreach(found => ide.run(name, found.root, command)(done))
  private def install(headline: String, command: Vector[String]): Unit =
    if ui.confirm(headline, command.mkString(" ") + "\n\nThe package comes from nuget.org.", "Install") then
      run(command.mkString(" "), command, ok => if ok then ide.changed())

  private def draw(): Unit =
    val body = VBox(12)
    body.getStyleClass.add("side-view")
    all match
      case None => body.getChildren.addAll(
          Ui.label("There is no .NET project in this folder.", "muted wrap"),
          Ui.button("New project…", "primary-button")(ide.newProject())
        )
      case Some(found) =>
        val ready = PlatformTools.program("dotnet").nonEmpty
        if !ready then
          body.getChildren.add(card(
            Ui.label("The .NET SDK is not installed", "row-title"),
            Ui.label(
              "Building, running and tests need it. Install it from Microsoft and start aivrelon again.",
              "muted small wrap"
            ),
            Ui.button("Open the download page", "primary-button")(ide.browse(Dotnet.site))
          ))
        body.getChildren.add(whole(found))
        current.foreach { project =>
          val choice = ComboBox[String](FXCollections.observableArrayList(found.projects.map(_.name)*))
          choice.setMaxWidth(Double.MaxValue)
          choice.getSelectionModel.select(found.projects.indexOf(project))
          choice.setOnAction(_ => {
            chosen = found.projects.lift(choice.getSelectionModel.getSelectedIndex).map(_.file); updates = Map.empty;
            draw()
          })
          val chips =
            FlowPane(6, 6, (project.kinds ++ project.frameworks).map(name => Ui.label(name, "status-pill accent"))*)
          body.getChildren.addAll(VBox(8, choice, chips), commands(project), packages(found, project))
        }
        body.getChildren.add(hints(ready))
    pane.getChildren.setAll(
      Ui.paneHeader(".NET", Ui.iconButton("Read the projects again", "refresh")(ide.reload())),
      scrolled(body)
    )

  private def whole(found: Dotnet): VBox =
    card(
      heading(found.solution.fold("All projects")(_.getFileName.toString)),
      FlowPane(
        6,
        6,
        Ui.button("Build", "primary-button")(ide.build(None)),
        Ui.button("Run tests")(ide.test(None)),
        Ui.button("Restore")(run("dotnet restore", Vector("dotnet", "restore") ++ found.whole.map(_.toString))),
        Ui.button("Clean")(run("dotnet clean", Vector("dotnet", "clean") ++ found.whole.map(_.toString)))
      )
    )

  private def commands(project: DotnetProject): VBox =
    def command(title: String, detail: String, icon: String = "run")(work: => Unit) =
      val words = VBox(1, Ui.label(title, "row-title"), wide(Ui.label(detail, "muted small")))
      HBox.setHgrow(words, Priority.ALWAYS)
      words.setMinWidth(0)
      line(words, Ui.iconButton(title + " " + project.name, icon)(work))
    val file = project.file.toString
    val box = card(heading("Commands"))
    if project.runs then
      box.getChildren.add(command("Run", "dotnet run")(ide.start(project)))
      box.getChildren.add(command(
        "Watch",
        "Starts again after every change"
      )(run("dotnet watch  ·  " + project.name, Vector("dotnet", "watch", "--project", file, "--non-interactive"))))
    if project.tests then box.getChildren.add(command("Test", "dotnet test")(ide.test(Some(project))))
    box.getChildren.add(command("Build", "Errors go to Problems", "build")(ide.build(Some(project))))
    if project.runs then
      box.getChildren.add(command(
        "Publish",
        "A release build ready to copy",
        "build"
      )(run("dotnet publish  ·  " + project.name, Vector("dotnet", "publish", file, "-c", "Release"))))
    box

  private def packages(found: Dotnet, project: DotnetProject): VBox =
    val box = card(
      heading("Packages"),
      HBox(6, Ui.button("Add…")(addPackage(project)), Ui.button("Updates")(lookForUpdates(found, project)))
    )
    project.packages.foreach { item =>
      val more = MenuButton("⋯")
      more.getStyleClass.add("row-menu")
      more.setAccessibleText("Actions for " + item.name)
      updates.get(item.name).foreach(latest =>
        more.getItems.add(Ui.item(s"Update to $latest…")(install(
          s"Update ${item.name}?",
          Dotnet.add(project, item.name + "@" + latest)
        )))
      )
      more.getItems.addAll(
        Ui.item("About the package")(ide.browse("https://www.nuget.org/packages/" + item.name)),
        Ui.item("Remove…") {
          val command = Dotnet.remove(project, item.name)
          if ui.confirm(s"Remove ${item.name}?", command.mkString(" "), "Remove") then
            run(command.take(2).mkString(" ") + " " + item.name, command, ok => if ok then ide.changed())
        }
      )
      box.getChildren.add(line(
        wide(Ui.label(item.name)),
        Ui.label(
          updates.get(item.name).fold(item.version)(latest => item.version + " → " + latest),
          if updates.contains(item.name) then "small accent-text" else "muted small"
        ),
        more
      ))
    }
    if project.packages.isEmpty then box.getChildren.add(Ui.label("No packages yet.", "muted small"))
    val others = found.projects.filter(other => other != project && !project.references.contains(other.file))
    if project.references.nonEmpty then
      box.getChildren.add(Ui.label(
        "Uses " + project.references.map(_.getFileName.toString.stripSuffix(".csproj")).mkString(", "),
        "muted small wrap"
      ))
    if others.nonEmpty then
      val refer = MenuButton("Use another project")
      others.foreach(other =>
        refer.getItems.add(Ui.item(other.name)(run(
          s"dotnet add reference ${other.name}",
          Dotnet.refer(project, other),
          ok => if ok then ide.changed()
        )))
      )
      box.getChildren.add(refer)
    box

  private def hints(ready: Boolean): VBox = ide.help match
    case Some((title, on)) =>
      val switch = CheckBox()
      switch.setAccessibleText("Exact hints")
      switch.setSelected(on)
      switch.setOnAction(_ => ide.setHelp(switch.isSelected))
      val words = VBox(
        1,
        Ui.label("Exact hints", "row-title"),
        Ui.label("From " + title + ". It loads the projects, and code of theirs may run.", "muted small wrap")
      )
      HBox.setHgrow(words, Priority.ALWAYS)
      card(line(words, switch))
    case None =>
      val box = card(
        Ui.label("Exact hints", "row-title"),
        Ui.label(
          "Errors while typing, go to definition and renaming need the C# language server of Microsoft. It is free.",
          "muted small wrap"
        )
      )
      if ready then
        box.getChildren.add(Ui.button("Install…")(install("Install the C# language server?", Dotnet.installServer)))
      box

  private def addPackage(project: DotnetProject): Unit =
    val name = TextField()
    name.setPromptText("Dapper or Dapper@2.1.0")
    val command = Ui.label("", "muted small wrap")
    def refresh(): Unit = command.setText(if Dotnet.packageName(name.getText.trim) then
      Dotnet.add(project, name.getText.trim).mkString(" ")
    else "The name as on nuget.org")
    name.textProperty().addListener((_, _, _) => refresh())
    refresh()
    val ok = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "Packages",
      "Add a package to " + project.name,
      VBox(12, Ui.field("Package", name), command, Ui.label("Packages come from nuget.org.", "muted small wrap")),
      460,
      null,
      ButtonType.CANCEL,
      ok
    )
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
      () => !Dotnet.packageName(name.getText.trim),
      name.textProperty()
    ))
    dialog.setOnShown(_ => name.requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
      run(
        "dotnet add package " + name.getText.trim,
        Dotnet.add(project, name.getText.trim),
        ok => if ok then ide.changed()
      )

  private def lookForUpdates(found: Dotnet, project: DotnetProject): Unit =
    ide.status("Looking for newer versions…")
    InBackground(ToolRun(
      Vector("dotnet", "list", project.file.toString, "package", "--outdated", "--format", "json"),
      found.root,
      minutes = 3,
      environment = Dotnet.environment
    ).result()) {
      case scala.util.Success(result) if result.exit == 0 =>
        updates = Dotnet.outdated(result.output).map((name, _, latest) => name -> latest).toMap
        ide.status(if updates.isEmpty then "Every package is up to date"
        else s"${updates.size} packages have a newer version")
        draw()
      case scala.util.Success(_)     => ide.status("Restore the packages first, then look for updates")
      case scala.util.Failure(error) => ide.status(Option(error.getMessage).getOrElse("Cannot look for updates"))
    }

object DotnetPanel:
  trait Ide:
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit
    def start(project: DotnetProject): Unit
    def build(project: Option[DotnetProject]): Unit
    def test(project: Option[DotnetProject]): Unit
    def browse(url: String): Unit
    def status(text: String): Unit
    def reload(): Unit

    /** Packages or references are different now. */
    def changed(): Unit

    /** The language server that is there and whether it may run. */
    def help: Option[(String, Boolean)]
    def setHelp(on: Boolean): Unit
    def newProject(): Unit
