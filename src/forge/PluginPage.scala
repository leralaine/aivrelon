package forge

import java.nio.file.{Files, Path}
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.{KeyCombination, TransferMode}
import javafx.scene.layout.*
import javafx.stage.{DirectoryChooser, FileChooser, Window}
import scala.util.{Failure, Success, Try}

/** Settings → Plugins: install, switch, inspect and remove. */
/** `changed` receives the plugins every time they were read again. `trouble` tells why a script was switched off.
  * `release` ends a plugin whose folder is about to change; it is called in the background. `resting` starts the
  * plugins with full access that were left out of a careful start.
  */
final class PluginPage(
  ui: Ui,
  store: PluginStore,
  status: String => Unit,
  changed: Vector[InstalledPlugin] => Unit,
  trouble: String => Option[String],
  release: String => Unit,
  resting: () => Option[() => Unit] = () => None
):
  import Ui.*
  private val cards = VBox(8)
  private var owner: () => Window = () => null

  /** Where the catalog and its packages come from; tests give their own. */
  private[forge] var network: CatalogNetwork = CatalogNetwork.github

  def build(window: () => Window): Node =
    owner = window
    val install = button("Install file…", "primary-button")(chooseFile())
    val folder = button("Install folder…")(chooseFolder())
    val github = button("From GitHub…")(chooseRepository())
    val catalog = button("Catalog…")(showCatalog())
    val open = button("Show folder")(showFolder())
    val refresh = iconButton("Read the plugins folder again", "refresh")(reload())
    val header = VBox(
      2,
      label("Plugins", "section-title"),
      label(
        "Add buttons, AI requests, snippets and themes. You can also drop an .aivplugin file, a plugin folder or a plugin of a JetBrains IDE here.",
        "muted small wrap"
      )
    )
    val box = VBox(14, header, row(install, folder, github, catalog, open, space(), refresh), cards)
    box.setOnDragOver(event =>
      if event.getDragboard.hasFiles && event.getDragboard.getFiles.size == 1 then
        event.acceptTransferModes(TransferMode.COPY)
      event.consume()
    )
    box.setOnDragDropped(event =>
      val files = event.getDragboard.getFiles
      val accepted = files.size == 1
      event.setDropCompleted(accepted)
      event.consume()
      if accepted then
        val path = files.get(0).toPath
        javafx.application.Platform.runLater(() => prepare(path))
    )
    InBackground(store.recover())(_ => reload())
    box

  /** The plugins of the catalog as last read, from the saved copy too: the cards offer their newer versions. */
  @volatile private var known: Vector[CatalogEntry] = Vector.empty

  /** True while a plugin of the catalog is being installed or updated: the buttons for another one wait. */
  private val busy = javafx.beans.property.SimpleBooleanProperty(false)

  /** Puts a checked plugin in place. Tests make it fail to see that a failed update keeps the old version. */
  private[forge] var installing: PreparedPlugin => Unit = plugin => store.install(plugin, update = true, asked = true)

  private def busyAware(button: Button): Button =
    button.disableProperty().bind(busy)
    button

  private def catalogCache: Path = store.root.resolve("catalog.json")

  def reload(): Unit = InBackground {
    known = PluginRepositories.savedCatalog(catalogCache).map(_.entries).getOrElse(known)
    val plugins = store.list
    // What a card says about the files is found here: it reads them, and the window does not wait for that.
    (plugins, plugins.map(plugin => plugin.folder -> facts(plugin)).toMap)
  } {
    case Success((plugins, found)) =>
      changed(plugins)
      val conflicts = ActivePlugins.from(plugins).conflicts
      val rest = resting().toVector.map { start =>
        val box = VBox(
          8,
          label("Plugins with full access are resting", "row-title"),
          label(
            "aivrelon did not finish its last start while they were starting. If you know which one is to blame, switch it off or remove it first.",
            "small wrap"
          ),
          button("Start them now") { start(); reload() }
        )
        box.getStyleClass.add("card")
        box
      }
      cards.getChildren.setAll((rest ++
        (if plugins.isEmpty then Vector(empty)
         else plugins.map(p => card(p, conflicts.getOrElse(p.folder, Vector.empty), found(p.folder)))))*)
    case Failure(error) => cards.getChildren.setAll(label(
        "Cannot read the plugins folder: " + InBackground.message(error),
        "danger-text wrap"
      ))
  }

  private def empty: Node =
    val box = VBox(4, label("No plugins yet", "row-title"), label("Installed plugins appear here.", "muted small"))
    box.getStyleClass.add("card")
    box

  private case class Facts(
    foreign: Option[String] = None,
    strangers: Vector[String] = Vector.empty,
    apart: Vector[String] = Vector.empty
  )

  private def facts(plugin: InstalledPlugin): Facts = plugin.manifest.fold(Facts()) { manifest =>
    // A folder that cannot be read says so on its card already.
    Try {
      val off = plugin.state == PluginState.NeedsApproval
      val foreign =
        if off && store.unlisted(manifest, plugin.dir) then
          Some(
            "The list of the files that aivrelon installed is gone, for example because an older aivrelon installed this plugin meanwhile. Turn it on to go on with the files as they are now."
          )
        else
          Option.when(off && store.changed(manifest, plugin.dir))(
            "Its programs are not those that you agreed to: something else than aivrelon has changed them. Turn it on only if you know what did."
          )
      Facts(foreign, PluginFiles.strangers(plugin.dir, manifest), PluginFiles.spared(plugin.dir))
    }.getOrElse(Facts())
  }

  private def card(plugin: InstalledPlugin, conflicts: Vector[String], found: Facts): Node =
    val remove = button("Remove", "danger-button")(askRemove(plugin))
    val broken = plugin.state match
      case PluginState.Broken(found) => Some(found)
      case _                         => None
    val box = plugin.manifest.filter(_ => broken.isEmpty) match
      case None =>
        val problems = broken.getOrElse(Vector.empty)
        VBox(
          6,
          row(
            label(plugin.manifest.fold(plugin.folder)(_.name), "row-title"),
            space(),
            label("Not working", "danger-text small"),
            remove
          ),
          label(PluginPage.problems(problems), "small wrap danger-text")
        )
      case Some(manifest) =>
        val title = VBox(
          2,
          label(manifest.name, "row-title"),
          label(manifest.details, "muted small")
        )
        val switch: Node = plugin.state match
          case PluginState.NeedsApproval => button("Review and turn on…")(approve(plugin, manifest))
          case state                     =>
            val check = CheckBox("On")
            check.setSelected(state == PluginState.On)
            // The box tells by itself whether it is on.
            check.setAccessibleText(manifest.name)
            check.setOnAction { _ =>
              val on = check.isSelected
              // The store may be busy with an installation, and the window does not wait for it.
              check.setDisable(true)
              InBackground(store.turn(plugin, on)) { result =>
                result match
                  case Success(_)     => status(manifest.name + (if on then " is on" else " is off"))
                  case Failure(error) =>
                    ui.error("Cannot switch " + manifest.name, InBackground.message(error), owner())
                reload()
              }
            }
            check
        val text = Vector(manifest.description).filter(_.nonEmpty).map(label(_, "small wrap"))
        val notes = Vector(PluginPage.abilities(manifest)).filter(_.nonEmpty) ++ PluginPage.commands(manifest)
        val Facts(foreign, strangers, apart) = found
        val files = Option.when(strangers.nonEmpty)(
          s"Programs beside the plugin that did not come with it: ${PluginPage.names(strangers)}. The plugin may have written them, and it may run them."
        ) ++ Option.when(apart.nonEmpty)(
          s"Kept from earlier versions: ${PluginPage.names(apart)}. They are in ${PluginScript.visible(plugin.dir.resolve(PluginFiles.aside).toString)}. aivrelon does not start them, but the plugin may still read them."
        )
        val clean = Option.when(apart.nonEmpty)(button("Delete old files…")(askClear(plugin)))
        val warnings = foreign.toVector ++ conflicts ++ trouble(manifest.id).map("There was a problem. " + _)
        // The saved catalog already knows a newer version: the button says which. Otherwise a plugin that came from a
        // repository or from the catalog asks there.
        val offer = known.find(entry =>
          entry.id == manifest.id && entry.described &&
            PluginCatalog.state(entry, Some(manifest.version)).isInstanceOf[CatalogState.UpdateAvailable]
        )
        val update = offer.map(entry =>
          busyAware(button("Update to " + entry.version.getOrElse(""))(installEntry(entry, updating = true, () => ())))
        ).orElse(PluginSource.readRecord(plugin.dir).map(record =>
          busyAware(button("Update")(if record.fromCatalog then updateFromCatalog(manifest) else updateFrom(plugin)))
        )).toVector
        VBox(((row((Vector(title, space(), switch) ++ update :+ remove)*) +: text) ++
          (notes ++ files).map(label(_, "muted small wrap")) ++ warnings.map(label(_, "small wrap danger-text")) ++
          clean)*)
    box.setSpacing(6)
    box.getStyleClass.add("card")
    box

  private def chooseFile(): Unit =
    val chooser = FileChooser()
    chooser.setTitle("Choose a plugin")
    chooser.getExtensionFilters.addAll(
      FileChooser.ExtensionFilter(
        "Plugins",
        "*.aivplugin",
        "*.aivpackage",
        "*.zip",
        "*.jar",
        "*.icls",
        "*.json",
        "*.xml"
      ),
      FileChooser.ExtensionFilter("aivrelon plugin", "*.aivplugin"),
      FileChooser.ExtensionFilter("JetBrains plugin, theme or templates", "*.zip", "*.jar", "*.icls", "*.json", "*.xml")
    )
    Option(chooser.showOpenDialog(owner())).foreach(file => prepare(file.toPath))

  /** A plugin file that aivrelon was started with. It is checked and asked about like a chosen one. */
  def offer(file: Path): Unit = prepare(file)

  private def chooseFolder(): Unit =
    val chooser = DirectoryChooser()
    chooser.setTitle("Choose a folder with plugin.json")
    Option(chooser.showDialog(owner())).foreach(folder => prepare(folder.toPath))

  /** Asks for the address of a plugin repository, the ref and the way to fetch it. */
  private def chooseRepository(): Unit =
    val repository = TextField()
    repository.setPromptText("https://github.com/owner/aivrelon-plugin-name")
    val ref = TextField()
    ref.setPromptText("v1.0.0")
    val method = ChoiceBox[String]()
    method.getItems.addAll(PluginSource.methods*)
    method.setValue("archive")
    val form = VBox(
      8,
      label("Repository on GitHub", "small"),
      repository,
      label("Tag, branch or commit", "small"),
      ref,
      label("How to get it: the archive needs no git, git needs git installed", "small"),
      method
    )
    val install = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "Install from GitHub",
      "Install a plugin from its repository",
      form,
      480,
      owner(),
      ButtonType.CANCEL,
      install
    )
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == install then
      installFrom(repository.getText, ref.getText, method.getValue, updating = false)

  /** The plugins recommended in the catalog, with what is installed and what can be updated. A plugin with a package is
    * installed from it after the user agreed to what the catalog says it may do; an entry of the older form installs
    * from its repository, as the user asked.
    */
  private[forge] def showCatalog(): Unit =
    InBackground((PluginRepositories.catalog(catalogCache, network), installedVersions())) {
      case Failure(error)                                    => emptyCatalog(Left(InBackground.message(error)))
      case Success((Left(message), _))                       => emptyCatalog(Left(message))
      case Success((Right(list), _)) if list.entries.isEmpty => emptyCatalog(Right(list))
      case Success((Right(list), installed))                 =>
        known = list.entries
        val content = VBox(10)
        def refresh(): Unit = InBackground(installedVersions()) { found =>
          content.getChildren.setAll(catalogRows(list, found.getOrElse(Map.empty), () => refresh())*)
        }
        content.getChildren.setAll(catalogRows(list, installed, () => refresh())*)
        ui.dialog(
          "Catalog",
          "Plugins recommended by aivrelon",
          scrolled(content),
          600,
          owner(),
          ButtonType.CLOSE
        ).showAndWait()
    }

  /** The version of every plugin that is installed, by id. */
  private def installedVersions(): Map[String, String] =
    store.list.flatMap(_.manifest).map(manifest => manifest.id -> manifest.version).toMap

  private def catalogRows(list: CatalogList, installed: Map[String, String], done: () => Unit): Vector[Node] =
    val states = list.entries.map(entry => entry -> PluginCatalog.state(entry, installed.get(entry.id)))
    val updates = states.collect { case (entry, CatalogState.UpdateAvailable(_, _)) if entry.described => entry }
    val notes =
      Vector("Showing the saved list: the network is not available.").filter(_ => list.saved) ++
        Option.when(list.skipped.nonEmpty)(
          s"${list.skipped.size} more ${
              if list.skipped.size == 1 then "entry needs" else "entries need"
            } a newer aivrelon."
        )
    val head = Option.when(updates.nonEmpty) {
      val all = busyAware(button(s"Update all (${updates.size})", "primary-button")(updateAll(updates, done)))
      row(label(s"Updates: ${updates.map(_.name).mkString(", ")}", "small wrap"), space(), all)
    }
    val rows = states.map { (entry, state) =>
      val status = state match
        case CatalogState.Available                      => None
        case CatalogState.Installed(version)             => Some(label(s"Installed, version $version", "muted small"))
        case CatalogState.UpdateAvailable(have, offered) =>
          Some(label(s"Version $have is installed, $offered is available", "small"))
        case CatalogState.Unfit(reason) => Some(label(reason, "danger-text small wrap"))
      val action = state match
        case CatalogState.Available =>
          Some(busyAware(named(
            button("Install")(installEntry(entry, updating = false, done)),
            "Install " + entry.name
          )))
        case CatalogState.UpdateAvailable(_, _) =>
          Some(busyAware(named(button("Update")(installEntry(entry, updating = true, done)), "Update " + entry.name)))
        case _ => None
      val text = VBox(
        (Vector(
          label(entry.name, "row-title"),
          label(entry.description, "muted small wrap"),
          label(PluginPage.entryDetails(entry), "muted small wrap")
        ) ++ status)*
      )
      text.setSpacing(2)
      VBox(6, row((Vector(text, space()) ++ action)*), Separator())
    }
    notes.map(label(_, "muted small wrap")) ++ head ++ rows

  private def named(button: Button, text: String): Button =
    button.setAccessibleText(text)
    button

  /** No plugin to show: the window says why, offers to read the catalog again and names the other ways. */
  private def emptyCatalog(read: Either[String, CatalogList]): Unit =
    val again = ButtonType("Try again", ButtonBar.ButtonData.OK_DONE)
    val words = VBox(10, PluginCatalog.nothingShown(read).map(line => label(line, "muted wrap"))*)
    val answer = ui.dialog("Catalog", "Plugins recommended by aivrelon", words, 560, owner(), again, ButtonType.CLOSE)
      .showAndWait()
    if answer.orElse(ButtonType.CLOSE) == again then showCatalog()

  /** Installs or updates one plugin of the catalog. With a package the user first sees what the catalog says the plugin
    * may do; the package must then be exactly that, or nothing is installed.
    */
  private def installEntry(entry: CatalogEntry, updating: Boolean, done: () => Unit): Unit =
    entry.source match
      case CatalogOrigin.Repository(repository, ref) => installFrom(repository, ref, "archive", updating)
      case _                                         => if claim() then confirmAndDeliver(entry, updating, done)

  /** Takes the one place for installing from the catalog. False, and nothing starts, while another holds it. */
  private def claim(): Boolean =
    if busy.get then
      status("Another plugin is being installed")
      false
    else
      busy.set(true)
      true

  /** Asks and installs while holding the place; every way out gives it back exactly once. */
  private def confirmAndDeliver(entry: CatalogEntry, updating: Boolean, done: () => Unit): Unit =
    // The answer is about the installation that is there when the question comes.
    InBackground(store.installation(entry.id)) {
      case Failure(error) =>
        busy.set(false)
        ui.error("Cannot read the plugins folder", InBackground.message(error), owner())
      case Success(over) => confirmAndDeliver(entry, updating, over, done)
    }

  private def confirmAndDeliver(entry: CatalogEntry, updating: Boolean, over: Option[String], done: () => Unit): Unit =
    val verb = if updating then "Update" else "Install"
    val headline = s"$verb ${entry.name} ${entry.version.getOrElse("")}?"
    val lines = PluginPage.entryDetails(entry) +: PluginPage.entryConsent(entry)
    val agreed =
      try agree(headline, lines, PluginPage.warning(entry.access), verb)
      catch
        case scala.util.control.NonFatal(error) =>
          busy.set(false)
          throw error
    if !agreed then busy.set(false)
    else
      status("Fetching " + entry.name)
      InBackground(deliver(entry, over)) { result =>
        busy.set(false)
        result match
          case Success(Left(plugin))       => ask(plugin, leaves = true, told = _ => done())
          case Success(Right(name))        => status(name + (if updating then " updated" else " installed"))
          case Failure(error: PluginError) =>
            status("Plugin was not installed")
            ui.error(s"${entry.name} was not installed", PluginPage.problems(error.problems), owner())
          case Failure(error) =>
            status("Plugin was not installed")
            ui.error(s"${entry.name} was not installed", InBackground.message(error), owner())
        reload()
        done()
      }

  /** Every plugin with a newer version in the catalog, one after another. One that fails keeps its old version. */
  private def updateAll(entries: Vector[CatalogEntry], done: () => Unit): Unit =
    if claim() then
      InBackground(store.list.flatMap(found => found.manifest.map(manifest => manifest.id -> found)).toMap) {
        case Failure(error) =>
          busy.set(false)
          ui.error("Cannot read the plugins folder", InBackground.message(error), owner())
        case Success(installed) => askUpdateAll(entries, installed, done)
      }

  private def askUpdateAll(entries: Vector[CatalogEntry], installed: Map[String, InstalledPlugin], done: () => Unit)
    : Unit =
    val lines = entries.flatMap { entry =>
      val covered = store.covers(entry.id, entry.access, entry.permissions)
      Vector(s"${entry.name} ${entry.version.getOrElse("")}") ++
        Option.when(PluginPage.asksMore(entry, installed.get(entry.id).flatMap(_.manifest), covered))(
          "   asks for more than before:\n" + PluginPage.entryConsent(entry).mkString("\n")
        )
    }
    val warnings = entries.flatMap(entry => PluginPage.warning(entry.access).map(entry.name + ": " + _)).distinct
    val agreed =
      try
        agree(
          s"Update ${entries.size} plugins?",
          lines,
          warnings.headOption.map(_ => warnings.mkString("\n")),
          "Update all"
        )
      catch
        case scala.util.control.NonFatal(error) =>
          busy.set(false)
          throw error
    if !agreed then busy.set(false)
    else
      status(s"Updating ${entries.size} plugins")
      InBackground(entries.map(entry =>
        entry -> Try(deliver(entry, installed.get(entry.id).flatMap(_.seen.generation)))
      )) { result =>
        busy.set(false)
        val waiting = result.toOption.toVector.flatten.collect { case (_, Success(Left(plugin))) => plugin }
        val failed = result.toOption.toVector.flatten.collect { case (entry, Failure(error)) =>
          s"${entry.name}: " +
            (error match
              case problem: PluginError => problem.problems.map(_.message).mkString(" ")
              case other                => InBackground.message(other))
        }
        status(if failed.isEmpty then s"${entries.size - waiting.size} plugins updated"
        else s"${failed.size} plugins were not updated")
        if failed.nonEmpty then
          ui.error(
            "Some plugins were not updated",
            (failed :+ "They keep the version they had.").mkString("\n"),
            owner()
          )
        // The catalog did not say what they start, so each of them is a question of its own.
        waiting.foreach(ask(_, leaves = true, told = _ => done()))
        reload()
        done()
      }

  /** Downloads, checks and installs a plugin of the catalog in the place of the installation `over`, the one that the
    * question was about. Runs in the background; returns its name, or the checked plugin when it starts something that
    * the catalog did not say: then the user is asked about what is really in it.
    */
  private def deliver(entry: CatalogEntry, over: Option[String]): Either[PreparedPlugin, String] =
    val staging = Files.createTempDirectory("aivrelon-package-")
    try
      val folder = PluginDelivery.fetch(entry, network, staging).fold(
        problems => throw PluginError(problems.map(PluginProblem("", _))),
        identity
      )
      val plugin = store.prepare(folder)
      try
        store.still(plugin, over)
        if PluginDelivery.unsaid(entry, plugin.manifest, plugin.replaces) then Left(plugin)
        else
          release(plugin.manifest.id)
          installing(plugin)
          Right(plugin.manifest.name)
      catch
        case scala.util.control.NonFatal(error) =>
          store.discard(plugin)
          throw error
    finally PluginRepositories.deleteTree(staging)

  /** A plugin installed from the catalog: its entry there, if it has a newer version. */
  private def updateFromCatalog(manifest: PluginManifest): Unit =
    if claim() then
      status("Reading the catalog")
      InBackground(PluginRepositories.catalog(catalogCache, network)) { read =>
        val offer = read match
          case Success(Right(list)) =>
            known = list.entries
            list.entries.find(_.id == manifest.id).map(entry =>
              entry -> PluginCatalog.state(entry, Some(manifest.version))
            )
          case _ => None
        offer match
          case Some((entry, CatalogState.UpdateAvailable(_, _))) if entry.described =>
            // The place stays taken: the question and the install follow.
            confirmAndDeliver(entry, updating = true, () => ())
          case _ =>
            busy.set(false)
            (read, offer) match
              case (Success(Left(message)), _) => ui.error("Cannot read the catalog", message, owner())
              case (Failure(error), _) => ui.error("Cannot read the catalog", InBackground.message(error), owner())
              case (_, Some((entry, CatalogState.UpdateAvailable(_, _)))) =>
                installEntry(entry, updating = true, () => ())
              case (_, Some((_, CatalogState.Unfit(reason)))) =>
                ui.error("Cannot update " + manifest.name, reason, owner())
              case _ => status("No updates")
      }

  private def agree(headline: String, lines: Vector[String], warning: Option[String], action: String): Boolean =
    val ok = ButtonType(action, ButtonBar.ButtonData.OK_DONE)
    val shown = lines.map(label(_, "wrap soft")) ++ warning.map(label(_, "wrap danger-text"))
    val dialog = ui.dialog("Plugin", headline, VBox(10, shown*), 480, owner(), ButtonType.CANCEL, ok)
    // The plugin may start programs as soon as it is there, so Enter alone does not agree.
    ui.calm(dialog, Vector(ButtonType.CANCEL, ok))
    dialog.showAndWait().orElse(ButtonType.CANCEL) == ok

  /** Gets a plugin from its repository, checks it and builds it. Then the user is asked as for any other plugin. */
  private def installFrom(repository: String, ref: String, method: String, updating: Boolean): Unit =
    status("Fetching " + repository.trim)
    InBackground {
      val staging = Files.createTempDirectory("aivrelon-repo-")
      try
        val commit = if method == "git" then PluginRepositories.fetchGit(repository, ref.trim, staging)
        else PluginRepositories.fetchArchive(repository, ref.trim, staging)
        val code = staging.resolve("code")
        val manifest = PluginManifest.read(code).fold(problems => throw PluginError(problems), identity)
        PluginRepositories.checkRepository(manifest, repository).left.foreach(problems => throw PluginError(problems))
        PluginRepositories.finish(code, manifest, PluginSource.system).left.foreach(problems =>
          throw PluginError(problems)
        )
        // An update that has the same version and the same commit changes nothing.
        val installed = store.root.resolve(manifest.id)
        val unchanged = updating && PluginManifest.read(installed).toOption.exists(_.version == manifest.version) &&
          (commit.isEmpty || PluginSource.readRecord(installed).flatMap(_.commit) == commit)
        if unchanged then None
        else
          PluginSource.writeRecord(code, SourceRecord(PluginSource.normalize(repository).get, ref.trim, method, commit))
          Some(store.prepare(code))
      finally PluginRepositories.deleteTree(staging)
    } {
      case Failure(error: PluginError) =>
        status("Plugin was not installed")
        ui.error("This plugin has mistakes", PluginPage.problems(error.problems), owner())
      case Failure(error) =>
        status("Plugin was not installed")
        ui.error("Cannot install from the repository", InBackground.message(error), owner())
      case Success(None)         => status("No updates")
      case Success(Some(plugin)) => ask(plugin)
    }

  private def updateFrom(plugin: InstalledPlugin): Unit =
    PluginSource.readRecord(plugin.dir).foreach(record =>
      installFrom(record.repository, record.ref, record.method, updating = true)
    )

  private def showFolder(): Unit =
    InBackground {
      Files.createDirectories(store.root)
      val program =
        if PlatformTools.mac then "/usr/bin/open" else if PlatformTools.windows then "explorer.exe" else "xdg-open"
      Processes.builder(program, store.root.toString).start()
    } {
      case Failure(error) =>
        ui.error("Cannot open the plugins folder", store.root.toString + "\n" + InBackground.message(error), owner())
      case _ => ()
    }

  private[forge] def prepare(source: Path): Unit =
    status("Checking " + source.getFileName)
    InBackground(JetBrainsImport.recognizes(source)) { found =>
      if found.getOrElse(false) then port(source) else prepareOwn(source)
    }

  /** A plugin of a JetBrains IDE: what can come over is made into a plugin of ours, and the user sees the whole report
    * before anything is installed.
    */
  private def port(source: Path): Unit =
    InBackground {
      val report = JetBrainsImport.read(source)
      val folder = Files.createTempDirectory("aivrelon-port-")
      try
        JetBrainsImport.make(report, folder)
        report -> Option.when(report.manifest.nonEmpty)(store.prepare(folder))
      finally
        Files.deleteIfExists(folder.resolve(PluginManifest.fileName))
        Files.deleteIfExists(folder)
    } {
      case Failure(error) =>
        status("Plugin was not installed")
        ui.error("Cannot read this plugin", InBackground.message(error), owner())
      case Success((report, None)) =>
        status("Nothing of this plugin can come over by itself")
        val dialog = ui.dialog(
          "Plugin",
          if report.parts.isEmpty then "This is not a plugin that aivrelon knows" else "Nothing comes over by itself",
          scrolled(label(
            if report.parts.isEmpty then "There are no themes, templates or actions in this file." else report.text,
            "wrap soft"
          )),
          520,
          owner(),
          ButtonType.CLOSE
        )
        dialog.show()
      case Success((report, Some(plugin))) => ask(plugin, Some(report))
    }
  private def scrolled(content: Node): ScrollPane =
    val scroll = ScrollPane(content)
    scroll.setFitToWidth(true)
    scroll.setPrefViewportHeight(260)
    scroll

  /** A piece of window and code in the colours of a theme. */
  private def preview(theme: ThemeDefinition): Node =
    val tokens = Theme.Tokens(Theme.custom(theme), theme.accent, .75, 1)
    def piece(text: String, colour: String) =
      val l = Label(text)
      l.setStyle(s"-fx-text-fill: $colour; -fx-font-family: \"Monospaced\";")
      l
    def colour(name: String, fallback: String) = theme.code.getOrElse(name, fallback)
    val code = VBox(
      2,
      HBox(
        piece("class ", colour("keyword", theme.accent)),
        piece("Shop", colour("type", theme.text)),
        piece(" {", colour("codeText", theme.text))
      ),
      HBox(
        piece("  open", colour("call", theme.text)),
        piece("(", colour("codeText", theme.text)),
        piece("\"Hi\"", colour("string", theme.muted)),
        piece(", ", colour("codeText", theme.text)),
        piece("7", colour("number", theme.accent)),
        piece(")", colour("codeText", theme.text))
      ),
      HBox(piece("  // done", colour("comment", theme.muted)))
    )
    code.setStyle(s"-fx-background-color: ${theme.codeBackground}; -fx-background-radius: 6; -fx-padding: 8;")
    val name = Label(theme.name)
    name.setStyle(s"-fx-text-fill: ${theme.text}; -fx-font-weight: bold;")
    val box = VBox(6, name, code)
    box.setStyle(tokens.variables +
      s" -fx-background-color: ${theme.background}; -fx-background-radius: 9; -fx-padding: 10;")
    box

  private def prepareOwn(source: Path): Unit =
    InBackground(PluginPage.prepareFile(store, source)) {
      case Failure(error: PluginError) =>
        status("Plugin was not installed")
        ui.error("This plugin has mistakes", PluginPage.problems(error.problems), owner())
      case Failure(error) =>
        status("Plugin was not installed")
        ui.error("Cannot read this plugin", InBackground.message(error), owner())
      case Success(plugin) => ask(plugin)
    }

  private var trying = false

  private final class Later(val number: Long, val told: TryOutcome => Unit, val start: () => Unit)
  private var requested = 0L

  /** Folders that are being copied and built at this moment: one after another, so the last one is the newest. */
  private var copying = Set.empty[Path]

  /** What came while a question was open or the folder was being copied: the newest version of every plugin in every
    * folder.
    */
  private var later = scala.collection.immutable.VectorMap.empty[(Path, Option[String]), Later]

  /** Plugin Studio wants to see a plugin at work. The user is asked the first time, for new permissions, for another
    * folder and for a plugin that is switched off; later versions replace it quietly. `told` hears what became of it,
    * `stopped` says that Plugin Studio does not want it any more, `id` is the plugin that it means. Without `updates`
    * the folder is a copy for this one time, so nothing is agreed about later versions.
    */
  def tryOut(
    source: Path,
    told: TryOutcome => Unit = _ => (),
    id: Option[String] = None,
    stopped: () => Boolean = () => false,
    updates: Boolean = true,
    turn: Long = 0
  ): Unit =
    requested += 1
    // The number of the request itself, when it has one: it counts for every aivrelon and stays when this one waits.
    val number = if turn > 0 then turn else requested
    // A request that was prepared for long does not push out one that came after it.
    val place = (source, id)
    def postpone(): Unit = later.get(place) match
      case Some(newer) if newer.number > number => told(TryOutcome.Superseded)
      case other                                =>
        other.foreach(_.told(TryOutcome.Superseded))
        later += place -> Later(number, told, () => tryOut(source, told, id, stopped, updates, turn))
    if trying || copying(source) then postpone()
    else
      copying += source
      InBackground {
        if stopped() then None
        // The answer to the question that was open when this one was sent.
        else if id.exists(store.declined(_, source, turn)) then Some(None)
        else
          val plugin = store.prepare(source)
          if id.exists(_ != plugin.manifest.id) then
            store.discard(plugin)
            throw PluginError(Vector(PluginProblem("", "The id in plugin.json has just changed.")))
          val result =
            if !store.quiet(plugin) then QuietUpdate.Ask
            else
              // What came too late stops nothing either.
              if !stopped() && !store.late(plugin, turn) then release(plugin.manifest.id)
              // Meanwhile the user may have switched it off here or stopped the updates in Plugin Studio.
              store.installQuietly(plugin, stopped, turn)
          Some(Some((plugin, result)))
      } { found =>
        copying -= source
        arrived(found)
        // With a question open this one waits for the answer like all the others.
        if !trying then
          later.find(_._1._1 == source).foreach { (key, item) =>
            later -= key
            item.start()
          }
      }
      def arrived(found: Try[Option[Option[(PreparedPlugin, QuietUpdate)]]]): Unit = found match
        // Plugin Studio took it back in time: it hears that nobody is asked about this one any more.
        case Success(None)                                   => told(TryOutcome.Withdrawn)
        case Success(Some(None))                             => told(TryOutcome.Declined)
        case Success(Some(Some((_, QuietUpdate.Withdrawn)))) =>
          told(TryOutcome.Withdrawn)
          reload()
        case Success(Some(Some((plugin, QuietUpdate.Ask)))) =>
          // The version that is installed goes on until the answer.
          reload()
          // One question at a time, however often the author saves. The newest version follows the answer.
          if trying || stopped() then
            if trying then postpone() else told(TryOutcome.Withdrawn)
            InBackground(store.discard(plugin))(_ => ())
          else
            trying = true
            try
              ask(
                plugin,
                tried = updates,
                turn = turn,
                told = outcome =>
                  trying = false
                  told(outcome)
                  val next = later
                  later = later.empty
                  next.foreach((key, item) =>
                    // The answer was about this plugin; after a no the same question is not asked again at once.
                    if outcome == TryOutcome.Declined && key == place then item.told(TryOutcome.Declined)
                    else item.start()
                  )
              )
            catch
              case scala.util.control.NonFatal(error) =>
                trying = false
                throw error
        // A newer copy is installed already: it holds everything that this request was about.
        case Success(Some(Some((_, QuietUpdate.Superseded)))) =>
          told(TryOutcome.Superseded)
          reload()
        case Success(Some(Some((plugin, QuietUpdate.Installed)))) =>
          status(plugin.manifest.name + " updated from Plugin Studio")
          told(TryOutcome.Installed)
          reload()
        case Failure(error) =>
          val reason = InBackground.message(error)
          status("Plugin Studio: " + reason.linesIterator.nextOption().getOrElse("the plugin cannot be read"))
          told(TryOutcome.Failed(reason))
          reload()

  private def ask(
    plugin: PreparedPlugin,
    ported: Option[PortReport] = None,
    tried: Boolean = false,
    turn: Long = 0,
    leaves: Boolean = false,
    told: TryOutcome => Unit = _ => ()
  ): Unit =
    val manifest = plugin.manifest
    val hidden = plugin.replaces.isEmpty && store.taken(manifest.id)
    val headline = plugin.replaces match
      case None if hidden => s"Replace the damaged ${manifest.id} with ${manifest.name} ${manifest.version}?"
      case None           => s"Install ${manifest.name} ${manifest.version}?"
      case Some(old) if old.version == manifest.version => s"Install ${manifest.name} ${manifest.version} again?"
      case Some(old) => s"Replace ${manifest.name} ${old.version} with ${manifest.version}?"
    val extra = ported.toVector.flatMap { report =>
      val themes = manifest.themes.take(6).map(preview)
      Option.when(themes.nonEmpty)(FlowPane(8, 8, themes*)).toVector :+ scrolled(label(report.text, "wrap soft"))
    }
    val from = Option.when(tried)(plugin.origin).toVector.map(folder =>
      label(
        s"From this folder of Plugin Studio:\n${PluginScript.visible(folder.toString)}\nUntil you stop the updates in Plugin Studio, what is saved there later comes and starts without a question, as long as it asks for nothing more.",
        "small wrap"
      )
    )
    // One that is switched off stays off when it `leaves` the switch alone.
    val now = store.allowed(manifest.id).map((on, from) => (on || leaves, from))
    val changes = plugin.replaces.toVector.flatMap(old =>
      PluginPage.changes(old, manifest, now, Option.when(tried)(plugin.origin.toString))
    ).map(label(_, "wrap"))
    val turnsOn = now.exists(!_._1)
    val action =
      if plugin.replaces.isEmpty && !hidden then "Install"
      else if turnsOn then "Replace and turn on"
      else "Replace"
    val agreed = consent(headline, manifest, action, changes ++ from ++ extra)
    InBackground {
      if agreed then
        // An answer that came too late stops nothing either.
        store.still(plugin)
        release(manifest.id)
        // Only a question that said so turns a plugin on that is switched off, now or since the question.
        store.install(plugin, tried, update = !turnsOn, asked = true, turn = turn)
      else if turn > 0 then store.decline(plugin)
      else store.discard(plugin)
    } {
      case Failure(error) =>
        told(TryOutcome.Failed(InBackground.message(error)))
        status("Plugin was not installed")
        ui.error("Cannot install " + manifest.name, InBackground.message(error), owner())
        reload()
      case Success(_) =>
        status(if agreed then
          manifest.name +
            (if store.allowed(manifest.id).exists(!_._1) then " installed. It stays switched off" else " installed")
        else "Plugin was not installed")
        told(if agreed then TryOutcome.Installed else TryOutcome.Declined)
        reload()
    }

  private def approve(plugin: InstalledPlugin, shown: PluginManifest): Unit =
    // Read again, so the question is about what is on disk now. The answer counts only for exactly that.
    InBackground(store.list.find(_.folder == plugin.folder)) {
      case Success(Some(now)) if now.manifest.exists(_.id == shown.id) =>
        val manifest = now.manifest.get
        if consent(s"Turn on ${manifest.name} ${manifest.version}?", manifest, "Turn on") then
          InBackground(store.approve(now)) { result =>
            result match
              case Success(_)     => status(manifest.name + " is on")
              case Failure(error) => ui.error("Cannot turn on " + manifest.name, InBackground.message(error), owner())
            reload()
          }
        else reload()
      case _ => reload()
    }

  private def consent(
    headline: String,
    manifest: PluginManifest,
    action: String,
    extra: Vector[Node] = Vector.empty
  ): Boolean =
    val lines = Vector(label(manifest.details, "muted small")) ++
      Vector(manifest.description).filter(_.nonEmpty).map(label(_, "wrap soft")) ++
      Vector(label(PluginPage.consentText(manifest), "wrap soft")) ++
      PluginPage.startup(manifest, store.root.resolve(manifest.id)).map(label(_, "wrap soft")) ++
      PluginPage.warning(manifest).map(label(_, "wrap danger-text")) ++ extra
    val ok = ButtonType(action, ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "Plugin",
      headline,
      VBox(10, lines*),
      if extra.isEmpty then 480 else 600,
      owner(),
      ButtonType.CANCEL,
      ok
    )
    // From here on the plugin may start programs, so Enter alone does not agree.
    ui.calm(dialog, Vector(ButtonType.CANCEL, ok))
    dialog.showAndWait().orElse(ButtonType.CANCEL) == ok

  private[forge] def askClear(plugin: InstalledPlugin): Unit =
    val name = plugin.manifest.fold(plugin.folder)(_.name)
    def failed(error: Throwable): Unit =
      ui.error("Cannot delete the old files", InBackground.message(error), owner())
    InBackground(PluginFiles.sparedNow(plugin.dir)) {
      case Failure(error) => failed(error)
      case Success(found) =>
        if ui.confirm(
            s"Delete the old files of $name?",
            "aivrelon kept these files from earlier versions. The plugin may still read them, for example to take over your old data, so look at them if you are not sure. They will be deleted from this computer:\n" +
              found.keys.toVector.sorted.map(file => "   " + PluginScript.visible(file)).mkString("\n") +
              "\nThey are in " +
              PluginScript.visible(plugin.dir.resolve(PluginFiles.aside).toString),
            "Delete",
            owner(),
            danger = true
          )
        then
          InBackground(store.clearSpared(plugin, found)) { result =>
            result match
              case Success(_)     => status(s"Old files of $name deleted")
              case Failure(error) => failed(error)
            reload()
          }
    }

  private def askRemove(plugin: InstalledPlugin): Unit =
    val name = plugin.manifest.fold(plugin.folder)(_.name)
    if ui.confirm(
        s"Remove $name?",
        "The plugin folder will be deleted from this computer, with everything that the plugin has stored there:\n" +
          plugin.dir + store.spare(plugin.folder).fold("")(old => s"\nSo will the version before it:\n$old"),
        "Remove",
        owner(),
        danger = true
      )
    then
      InBackground {
        store.still(plugin)
        release(plugin.folder)
        store.remove(plugin)
      } { result =>
        result.failed.foreach(error => ui.error("Cannot remove " + name, InBackground.message(error), owner()))
        if result.isSuccess then status(name + " removed")
        reload()
      }

object PluginPage:

  /** A chosen file or folder, checked and copied beside the installed plugins. A package (.aivpackage) is read with its
    * checks first, and against the digest of the `.sha256` file beside it when there is one.
    */
  def prepareFile(store: PluginStore, source: Path): PreparedPlugin =
    if !source.getFileName.toString.endsWith(Packages.extension) || !Files.isRegularFile(source) then
      store.prepare(source)
    else
      val staging = Files.createTempDirectory("aivrelon-package-")
      try
        val beside = source.resolveSibling(source.getFileName.toString + ".sha256")
        val digest = Option.when(Files.isRegularFile(beside))(Files.readString(beside).trim.takeWhile(!_.isWhitespace))
        val folder = staging.resolve("plugin")
        Packages.read(source, digest, folder).flatMap(found =>
          Either.cond(found.kind == "plugin", found, s"This package is a ${found.kind}, not a plugin.")
        ).flatMap(found =>
          Either.cond(
            found.supports(PluginSource.system),
            found,
            s"It works on ${found.systems.mkString(", ")}, not on ${PluginSource.system}."
          )
        ).flatMap(found => ApiVersion.problem(found.api).toLeft(found)).left.foreach(message =>
          throw PluginError(Vector(PluginProblem("", message)))
        )
        PluginDelivery.clean(folder)
        store.prepare(folder)
      finally PluginRepositories.deleteTree(staging)
  def abilities(manifest: PluginManifest): String =
    def count(size: Int, one: String) = Option.when(size > 0)(s"$size $one${if size == 1 then "" else "s"}")
    val parts = count(manifest.commands.size, "command") ++ count(manifest.snippets.size, "snippet") ++
      count(manifest.themes.size, "theme")
    (parts.toVector ++ ordered(manifest).map(_.meaning)).mkString(" · ")

  def commands(manifest: PluginManifest): Option[String] = Option.when(manifest.commands.nonEmpty)(
    manifest.commands.map(c =>
      c.title + c.shortcut.fold("")(keys => s" (${KeyCombination.valueOf(keys).getDisplayText})")
    ).mkString("Commands: ", ", ", "")
  )

  /** The line under the name of a catalog entry: version, kind and what it needs, or where it comes from. */
  def entryDetails(entry: CatalogEntry): String = entry.source match
    case CatalogOrigin.Repository(repository, ref) => s"$repository · $ref"
    case other                                     =>
      val where = other match
        case CatalogOrigin.Package(_, _, size)  => PluginPage.size(size)
        case CatalogOrigin.Folder(_, ref, path) => s"$path at $ref"
        case _                                  => ""
      (entry.version.map("version " + _).toVector ++ Vector(entry.access.title) ++
        Option.when(entry.needs.nonEmpty)("needs " + entry.needs.mkString(", ")) ++ Vector(where)).mkString(" · ")

  def size(bytes: Long): String =
    if bytes < 1024 * 1024 then s"${(bytes + 1023) / 1024} KB" else f"${bytes / 1048576.0}%.1f MB"

  /** Whether an update asks the user for more than before: no installed manifest to compare with, permissions or access
    * beyond what the user agreed to (`covered`), or programs to run or things it needs that the installed version did
    * not have.
    */
  def asksMore(entry: CatalogEntry, installed: Option[PluginManifest], covered: Boolean): Boolean =
    installed match
      case None           => true
      case Some(manifest) =>
        !covered || entry.runs.exists(!PluginDelivery.runs(manifest).contains(_)) ||
        entry.needs.exists(!PluginDelivery.needs(manifest).contains(_)) ||
        entry.starts.exists(_.exists(!PluginDelivery.starts(manifest).contains(_)))

  /** What the catalog says a plugin may do, shown before its package is downloaded. */
  def entryConsent(entry: CatalogEntry): Vector[String] =
    Vector(entry.description).filter(_.nonEmpty) ++
      Vector(permissionsText(
        PluginPermission.values.filter(entry.permissions).toVector,
        entry.starts.fold(entry.runs)(_.filter(_.kind == "run").map(_.words)).map("   " + _)
      )) ++
      entry.starts.toVector.flatten.filter(_.kind != "run").map(start =>
        "As long as it is on, this starts:\n   " + start.words
      ) ++
      Option.when(entry.starts.isEmpty && (entry.access != PluginLevel.Simple || entry.runs.nonEmpty))(
        "This catalog does not say what starts by itself. If the download starts something new, you are asked again with the exact commands before it is installed."
      ) ++
      Option.when(entry.needs.nonEmpty)("It needs on this computer: " + entry.needs.mkString(", ") + ".") ++
      Vector(entry.source match
        case CatalogOrigin.Folder(repository, _, _) =>
          s"It is downloaded from $repository and checked against what the catalog says before anything is installed."
        case _ => "The download is checked against the SHA-256 of the catalog before anything is installed.")

  /** What starts without anybody pressing a button, exactly as it will be started. `folder` is where it is installed.
    */
  def startup(
    manifest: PluginManifest,
    folder: Path,
    locate: String => Option[String] = PlatformTools.locate
  ): Option[String] = manifest.level match
    case PluginLevel.Simple => None
    case PluginLevel.Script =>
      Some(PluginScript.command(manifest, folder, locate).fold(
        reason => "It starts a program by itself, but not on this computer yet: " + reason,
        command =>
          s"As long as it is on, it starts this program by itself, in the folder ${PluginScript.visible(folder.toString)}:\n   ${PluginScript.shown(command)}"
      ))
    case PluginLevel.FullAccess => Some(
        s"As long as it is on, this code runs by itself inside aivrelon:\n   the class ${manifest.entryClass.getOrElse(
            ""
          )} of ${manifest.jar.fold("")(jar => PluginScript.visible(folder.resolve(jar).toString))}"
      )

  /** A few names, and how many more there are. */
  private def names(all: Vector[String]): String =
    all.take(5).map(PluginScript.visible).mkString(", ") + (if all.size > 5 then s" and ${all.size - 5} more" else "")

  def consentText(manifest: PluginManifest): String =
    val programs = manifest.commands.collect { case PluginCommand(_, title, _, _, PluginAction.Run(command)) =>
      s"   $title: ${PluginScript.shown(command)}"
    }
    permissionsText(ordered(manifest), programs)

  private def permissionsText(permissions: Vector[PluginPermission], programs: Vector[String]): String =
    if permissions.isEmpty then "It asks for no permissions."
    else
      "It will be able to:\n" + permissions.map(permission =>
        "•  " + permission.meaning +
          (if permission == PluginPermission.Run && programs.nonEmpty then programs.mkString("\n", "\n", "") else "")
      ).mkString("\n")

  /** What the user should know about replacing `old`, beyond what the new one may do. `now` is whether the old one is
    * on and the folder of Plugin Studio that it came from, `from` the folder of the new one.
    */
  def changes(
    old: PluginManifest,
    manifest: PluginManifest,
    now: Option[(Boolean, Option[String])],
    from: Option[String]
  ): Vector[String] =
    val before = now.flatMap(_._2)
    val programs =
      PluginDelivery.starts(manifest).filterNot(PluginDelivery.starts(old).contains).map(_.words)
    Vector(
      Option.when(now.exists(!_._1))("It is switched off now. Replacing it turns it on."),
      Option.when(before != from && (before.nonEmpty || from.nonEmpty))(
        "It comes from another place than the installed one, which came from " +
          before.fold("a file, the catalog or a repository.")(folder =>
            s"this folder of Plugin Studio:\n${PluginScript.visible(folder)}"
          )
      ),
      Option.when(programs.nonEmpty)("It starts programs that the installed one does not:\n" +
        programs.map("   " + _).mkString("\n"))
    ).flatten

  def warning(manifest: PluginManifest): Option[String] = warning(manifest.level)

  def warning(level: PluginLevel): Option[String] = level match
    case PluginLevel.Simple => None
    case PluginLevel.Script => Some(
        "This plugin runs its own script with your user rights. aivrelon cannot limit what the script does outside the editor. Continue only if you trust the author."
      )
    case PluginLevel.FullAccess => Some(
        "This plugin runs inside aivrelon and can do anything that aivrelon can. Continue only if you trust the author."
      )

  def problems(found: Vector[PluginProblem]): String =
    val shown = found.take(12).map("•  " + _)
    (if found.size > 12 then shown :+ s"…and ${found.size - 12} more" else shown).mkString("\n")

  private def ordered(manifest: PluginManifest): Vector[PluginPermission] =
    PluginPermission.values.filter(manifest.permissions).toVector
