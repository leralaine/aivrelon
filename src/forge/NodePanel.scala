package forge

import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Files, Path}
import PanelParts.*

/** The side panel of a project with package.json: its commands, packages and helpers. */
final class NodePanel(ui: Ui, ide: NodePanel.Ide):
  val pane: VBox = VBox()
  VBox.setVgrow(pane, Priority.ALWAYS)
  private var projects = Vector.empty[NodeProject]
  private var chosen = Option.empty[Path]
  private var updates = Map.empty[String, String]
  private def current: Option[NodeProject] =
    projects.find(item => chosen.contains(item.folder)).orElse(projects.headOption)
  def show(found: Vector[NodeProject]): Unit =
    if found.map(_.folder) != projects.map(_.folder) then updates = Map.empty
    projects = found
    draw()

  private def install(project: NodeProject, command: Vector[String], headline: String): Unit =
    if ui.confirm(
        headline,
        command.mkString(" ") + "\n\nin " + project.folder +
          "\n\nPackages come from the internet and may run their own commands while they are installed.",
        "Install"
      )
    then
      ide.run(command.mkString(" "), project.folder, command)(ok => if ok then ide.packagesChanged())

  private def draw(): Unit =
    val body = VBox(12)
    body.getStyleClass.add("side-view")
    current match
      case None => body.getChildren.addAll(
          Ui.label("There is no package.json in this folder.", "muted wrap"),
          Ui.button("New project…", "primary-button")(ide.newProject())
        )
      case Some(project) =>
        if projects.size > 1 then
          val choice = ComboBox[String](FXCollections.observableArrayList(projects.map(ide.shown)*))
          choice.setMaxWidth(Double.MaxValue)
          choice.setValue(ide.shown(project))
          choice.setOnAction(_ => {
            chosen = projects.lift(choice.getSelectionModel.getSelectedIndex).map(_.folder); updates = Map.empty; draw()
          })
          body.getChildren.add(choice)
        val chips = FlowPane(
          6,
          6,
          (project.libraries.map(_.title) :+ project.manager.program).map(name => Ui.label(name, "status-pill accent"))*
        )
        body.getChildren.add(chips)
        if PlatformTools.program("node").isEmpty then
          body.getChildren.add(card(
            Ui.label("Node.js is not installed", "row-title"),
            Ui.label(
              "Commands, tests and exact hints need it. Install it and start aivrelon again.",
              "muted small wrap"
            ),
            Ui.button("Open nodejs.org", "primary-button")(ide.browse(NodeProject.site))
          ))
        else if PlatformTools.program(project.manager.program).isEmpty then
          body.getChildren.add(card(
            Ui.label(s"${project.manager.program} is not installed", "row-title"),
            Ui.label("This project installs its packages with it.", "muted small wrap")
          ))
        else if !project.installed then
          body.getChildren.add(card(
            Ui.label("The packages are not installed", "row-title"),
            Ui.label(project.manager.install.mkString(" "), "muted small"),
            Ui.button(
              "Install packages…",
              "primary-button"
            )(install(project, project.manager.install, "Install the packages of this project?"))
          ))
        body.getChildren.addAll(commands(project), helpers(project), packages(project))
    pane.getChildren.setAll(
      Ui.paneHeader("Node.js", Ui.iconButton("Read package.json again", "refresh")(ide.reload())),
      scrolled(body)
    )

  private def commands(project: NodeProject): VBox =
    val rows = project.scripts.map { (name, text) =>
      val go = Ui.iconButton("Run " + name, "run")(ide.run(
        project.manager.script(name).mkString(" ") + ide.suffix(project),
        project.folder,
        project.manager.script(name)
      )(_ => ()))
      val words = VBox(1, Ui.label(name, "row-title"), wide(Ui.label(text, "muted small")))
      HBox.setHgrow(words, Priority.ALWAYS)
      words.setMinWidth(0)
      NodeDebug.script(text).fold(line(words, go))(arguments =>
        line(words, Ui.iconButton("Debug " + name, "debug")(ide.debug(project, arguments)), go)
      )
    }
    card((heading("Commands") +:
      (if rows.isEmpty then Vector(Ui.label("package.json has no scripts.", "muted small wrap")) else rows))*)

  private def helpers(project: NodeProject): VBox =
    val help = ide.help(project)
    val switch = CheckBox()
    switch.setAccessibleText("Exact hints")
    switch.setSelected(help._2)
    switch.setDisable(help._3)
    switch.setOnAction(_ => ide.setHelp(switch.isSelected))
    val hints = VBox(1, Ui.label("Exact hints", "row-title"), Ui.label(help._1, "muted small wrap"))
    HBox.setHgrow(hints, Priority.ALWAYS)
    val buttons = FlowPane(6, 6)
    if project.typescript.isEmpty && project.manager != PackageManager.Bun then
      buttons.getChildren.add(Ui.button("Add TypeScript…")(install(
        project,
        project.manager.add(Vector("typescript", "@types/node"), dev = true),
        "Add TypeScript to this project?"
      )))
    if Checks.commands(project).nonEmpty then buttons.getChildren.add(Ui.button("Check project")(ide.check(project)))
    buttons.getChildren.add(Ui.button("Run tests")(ide.test(project)))
    Generators.of(project).foreach((title, kinds) =>
      buttons.getChildren.add(Ui.button(s"Add to $title…")(generate(project, title, kinds)))
    )
    if project.has(WebLibrary.React) then buttons.getChildren.add(Ui.button("New component…")(component(project)))
    card(heading("Tools"), line(hints, switch), buttons)

  private def generate(project: NodeProject, title: String, kinds: Vector[String]): Unit =
    val kind = ComboBox[String](FXCollections.observableArrayList(kinds*))
    kind.setValue(kinds.head)
    kind.setMaxWidth(Double.MaxValue)
    val name = TextField()
    name.setPromptText("users/user-list")
    val ok = ButtonType("Create", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      title,
      "Add to " + title,
      VBox(12, Ui.field("What", kind), Ui.field("Name", name)),
      420,
      null,
      ButtonType.CANCEL,
      ok
    )
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
      () => !Generators.fits(name.getText.trim),
      name.textProperty()
    ))
    dialog.setOnShown(_ => name.requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
      Generators.command(project, kind.getValue, name.getText.trim) match
        case None          => ide.status(s"The commands of $title are not installed. Install the packages first")
        case Some(command) => ide.settle(() =>
            ide.run(s"$title: ${kind.getValue} ${name.getText.trim}", project.folder, command)(ok =>
              if ok then ide.filesChanged(None)
            )
          )

  private def component(project: NodeProject): Unit =
    val typed = project.has(WebLibrary.TypeScript)
    ui.prompt("New component", "UserCard", "Create").foreach { name =>
      if !name.matches("[A-Z][A-Za-z0-9]*") then
        ide.status("A component starts with a capital letter, for example UserCard")
      else
        val source = if Files.isDirectory(project.folder.resolve("src")) then "src/components/" else "components/"
        val path = ide.shownFolder(project) + source + name + (if typed then ".tsx" else ".jsx")
        ide.settle(() => ide.create(path, Generators.component(name, typed)))
    }

  private def packages(project: NodeProject): VBox =
    def rows(dev: Boolean) = project.packages.filter(_.dev == dev).map { item =>
      val more = MenuButton("⋯")
      more.getStyleClass.add("row-menu")
      more.setAccessibleText("Actions for " + item.name)
      updates.get(item.name).foreach(latest =>
        more.getItems.add(Ui.item(s"Update to $latest…")(install(
          project,
          project.manager.add(Vector(item.name + "@" + latest), dev),
          s"Update ${item.name}?"
        )))
      )
      more.getItems.addAll(
        Ui.item("About the package")(ide.browse("https://www.npmjs.com/package/" + item.name)),
        Ui.item("Remove…") {
          val command = project.manager.remove(item.name)
          if ui.confirm(s"Remove ${item.name}?", command.mkString(" ") + "\n\nin " + project.folder, "Remove") then
            ide.run(command.mkString(" "), project.folder, command)(ok => if ok then ide.packagesChanged())
        }
      )
      line(
        wide(Ui.label(item.name)),
        Ui.label(
          updates.get(item.name).fold(item.version)(latest => item.version + " → " + latest),
          if updates.contains(item.name) then "small accent-text" else "muted small"
        ),
        more
      )
    }
    val add = Ui.button("Add…")(addPackage(project))
    val look = Ui.button("Updates")(lookForUpdates(project))
    val box = card(heading("Packages"), HBox(6, add, look))
    box.getChildren.addAll(rows(false)*)
    val dev = rows(true)
    if dev.nonEmpty then
      box.getChildren.add(Ui.label("Only for development", "muted small"))
      box.getChildren.addAll(dev*)
    if project.packages.isEmpty then box.getChildren.add(Ui.label("No packages yet.", "muted small"))
    box

  private def addPackage(project: NodeProject): Unit =
    val names = TextField()
    names.setPromptText("react-router zod")
    val dev = CheckBox("Only for development")
    val command = Ui.label("", "muted small wrap")
    def wanted = names.getText.trim.split("\\s+").toVector.filter(_.nonEmpty)
    def refresh(): Unit = command.setText(if wanted.nonEmpty && wanted.forall(NodeProject.packageName) then
      project.manager.add(wanted, dev.isSelected).mkString(" ")
    else "Names as on npmjs.com, with spaces between them")
    names.textProperty().addListener((_, _, _) => refresh())
    dev.setOnAction(_ => refresh())
    refresh()
    val ok = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "Packages",
      "Add packages",
      VBox(
        12,
        Ui.field("Packages", names),
        dev,
        command,
        Ui.label(
          "Packages come from the internet and may run their own commands while they are installed.",
          "muted small wrap"
        )
      ),
      460,
      null,
      ButtonType.CANCEL,
      ok
    )
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
      () => !(wanted.nonEmpty && wanted.forall(NodeProject.packageName)),
      names.textProperty()
    ))
    dialog.setOnShown(_ => names.requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
      val run = project.manager.add(wanted, dev.isSelected)
      ide.run(run.mkString(" "), project.folder, run)(ok => if ok then ide.packagesChanged())

  private def lookForUpdates(project: NodeProject): Unit =
    // Yarn and Bun print no list that a program can read, npm reads the same package.json.
    val program = if project.manager == PackageManager.Pnpm then "pnpm" else "npm"
    ide.status("Looking for newer versions…")
    InBackground(ToolRun(
      Vector(program, "outdated", if program == "pnpm" then "--format=json" else "--json"),
      project.folder,
      minutes = 2
    ).result()) {
      case scala.util.Success(result) =>
        updates = NodeProject.outdated(result.output).map((name, _, latest) => name -> latest).toMap
        ide.status(if updates.isEmpty then "Every package is up to date"
        else s"${updates.size} packages have a newer version")
        draw()
      case scala.util.Failure(error) => ide.status(Option(error.getMessage).getOrElse("Cannot look for updates"))
    }

object NodePanel:
  trait Ide:
    def shown(project: NodeProject): String

    /** The folder inside of the open one, empty or with a slash at the end. */
    def shownFolder(project: NodeProject): String

    /** Tells commands of several projects apart. */
    def suffix(project: NodeProject): String
    def run(name: String, folder: Path, command: Vector[String])(done: Boolean => Unit): Unit
    def browse(url: String): Unit
    def status(text: String): Unit
    def reload(): Unit
    def packagesChanged(): Unit
    def filesChanged(open: Option[String]): Unit

    /** Saves or drops open changes first. */
    def settle(work: () => Unit): Unit
    def create(path: String, text: String): Unit

    /** What is known about hints, whether they are on, and whether the switch is out of use. */
    def help(project: NodeProject): (String, Boolean, Boolean)
    def setHelp(on: Boolean): Unit
    def check(project: NodeProject): Unit
    def debug(project: NodeProject, arguments: Vector[String]): Unit
    def test(project: NodeProject): Unit
    def newProject(): Unit
