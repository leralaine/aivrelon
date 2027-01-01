package forge

import javafx.geometry.{Insets, Pos}
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.Stage

/** What the window of packs needs from the main window. */
object PackWindow:
  trait Ide:
    def current: Setup
    def aiOn: Boolean

    /** The packs the person chose last time, or None before packs existed. */
    def saved: Option[Set[String]]

    /** Takes these packs: the setup, AI on or off, and the choice kept for the next time. */
    def use(ids: Set[String]): Unit

    /** The person has seen the first start. */
    def seen(): Unit
    def browse(url: String): Unit
    def openTerminal(commands: Vector[String]): Either[String, Unit]

    /** A line for the Output tab. */
    def say(line: String): Unit
    def presets(): Unit
    def detailed(): Unit

    /** Takes the chosen parts of what another editor has; says what was taken. */
    def bring(imported: Imported, parts: Set[ImportPart]): String

  /** What one tool is on this computer, read beside the window. */
  case class Status(tool: Tool, found: Boolean, mine: Option[OwnTool], pending: Vector[String])

  def status(tool: Tool): Status =
    val found = tool.found
    Status(
      tool,
      found,
      tool.mine,
      if found then tool.setup.filterNot(_.ready()).map(_.title) else tool.setup.map(_.title)
    )

/** The first start and Settings → Packs…: the four choices, the packs as checkboxes, what each needs on this computer,
  * where missing tools go, and one button that brings and sets them up after showing every address and command. What VS
  * Code or a JetBrains IDE on this computer has can be brought along (`ImportPanel`).
  */
final class PackWindow(ui: Ui, ide: PackWindow.Ide):
  import PackWindow.*
  import Ui.{button, label, row, space}

  /** Tests give their own network and computer. */
  var network: ToolNetwork = ToolNetwork.web
  var platform: Platform = Platform.here
  var find: String => Option[String] = PlatformTools.program
  var places: () => EditorImport.Places = () => EditorImport.Places.here
  private var stage: Option[Stage] = None
  private var running = false

  /** Read by the work beside the window: a closed window stops it between steps. */
  @volatile private var open = false

  def showing: Boolean = stage.exists(_.isShowing)

  def show(first: Boolean = false): Unit =
    stage.filter(_.isShowing).foreach(_.close())
    val ticked = scala.collection.mutable.LinkedHashSet.from(
      ide.saved.getOrElse(Packs.on(ide.current, ide.aiOn)).toVector.sortBy(id => Packs.all.indexWhere(_.id == id))
    )
    val choices = ToggleGroup()
    val checks = scala.collection.mutable.LinkedHashMap.empty[String, CheckBox]
    var statuses = Map.empty[String, Status]
    var adjusting = false
    val tools = VBox(8)
    val answer = label("", "muted small wrap")
    answer.setAccessibleText("What happens")
    val manager = Manager.of(platform.system, find).fold("the package manager")(_.title)
    val own =
      RadioButton(s"aivrelon's own folder (${ToolFolder.root}): no administrator rights, removed with one button")
    val system = RadioButton(s"Through $manager, for the whole computer")
    val where = ToggleGroup()
    Vector(own, system).foreach(_.setToggleGroup(where))
    own.setSelected(true)
    own.setWrapText(true)
    system.setWrapText(true)
    val bring = button("Download and set up…", "primary-button")(())
    bring.setAccessibleText("Download and set up")
    val wanted = scala.collection.mutable.Map.empty[String, Boolean]

    def chosen: Set[String] = ticked.toSet

    def drawTools(): Unit =
      val shown = Packs.shown(chosen)
      val lines = shown.map { tool =>
        statuses.get(tool.id) match
          case None        => label("…  " + tool.title, "muted small")
          case Some(found) =>
            val text = VBox(2)
            val title = label(
              (if found.found then "✓  " else "✗  ") + tool.title + found.mine.fold("")(mine =>
                s" ${mine.version}, in aivrelon's folder"
              ),
              "row-title small"
            )
            text.getChildren.add(title)
            if tool.gives.nonEmpty then text.getChildren.add(label(tool.gives, "muted small wrap"))
            if found.pending.nonEmpty then
              text.getChildren.add(label("To set up: " + found.pending.mkString(", "), "small wrap"))
            HBox.setHgrow(text, Priority.ALWAYS)
            val line = HBox(8, text)
            line.setAlignment(Pos.CENTER_LEFT)
            if !found.found then
              val take = CheckBox("Bring")
              take.setAccessibleText("Bring " + tool.title)
              // Of the AI programs one is enough: the first is ticked.
              take.setSelected(wanted.getOrElse(tool.id, ticksFirst(tool)))
              take.setOnAction(_ =>
                wanted(tool.id) = take.isSelected
                refreshBring()
              )
              val site = button("Site", "link-button")(ide.browse(tool.need.site))
              site.setAccessibleText("Where to get " + tool.title)
              line.getChildren.addAll(take, site)
            found.mine.foreach { mine =>
              val remove = button("Remove", "link-button")(removeTool(mine))
              remove.setAccessibleText("Remove " + tool.title)
              line.getChildren.add(remove)
            }
            line
      }
      tools.getChildren.setAll(
        (if lines.isEmpty then Vector(label("The chosen packs need nothing more on this computer.", "muted small wrap"))
         else lines)*
      )
      refreshBring()

    def selected: Vector[Tool] =
      Packs.shown(chosen).filter(tool =>
        statuses.get(tool.id).exists(status =>
          !status.found && wanted.getOrElse(tool.id, ticksFirst(tool)) ||
            status.found && status.pending.nonEmpty
        )
      )
    def ticksFirst(tool: Tool): Boolean =
      Packs.all.find(_.oneOf.contains(tool)).forall(_.oneOf.headOption.contains(tool))

    def refreshBring(): Unit =
      val count = selected.size
      bring.setDisable(running || count == 0)
      bring.setText(if count == 0 then "Nothing to download or set up" else s"Download and set up ($count)…")

    def check(): Unit =
      val shown = Packs.shown(chosen)
      statuses = statuses.filter((id, _) => shown.exists(_.id == id))
      drawTools()
      InBackground(shown.map(tool => tool.id -> PackWindow.status(tool)).toMap) { done =>
        done.foreach { found =>
          statuses = statuses ++ found
          drawTools()
        }
        done.failed.foreach(error => answer.setText("The tools could not be checked: " + Problems.text(error)))
      }

    def choose(next: Set[String], choice: PackChoice): Unit =
      adjusting = true
      ticked.clear()
      ticked ++= Packs.all.map(_.id).filter(next)
      checks.foreach((id, box) => box.setSelected(ticked(id)))
      choices.getToggles.forEach(toggle => if toggle.getUserData == choice then toggle.setSelected(true))
      adjusting = false
      check()

    def removeTool(mine: OwnTool): Unit =
      if ui.confirm(
          s"Remove ${mine.title}?",
          s"${mine.title} ${mine.version} goes from ${ToolFolder.folder(mine.id)}. Programs of the system stay.",
          "Remove",
          danger = true
        )
      then
        InBackground(ToolFolder.remove(mine.id)) { done =>
          answer.setText(done.toEither.left.map(Problems.text).flatten.fold(
            identity,
            _ => s"${mine.title} is removed."
          ))
          check()
        }

    def start(): Unit =
      val picked = selected
      val placed = if own.isSelected then Where.Own else Where.System
      running = true
      refreshBring()
      answer.setText("Reading the makers' lists of versions…")
      InBackground(ToolPlan.make(picked, placed, platform, network, find)) { made =>
        made.toEither.left.map(Problems.text) match
          case Left(problem) =>
            running = false
            answer.setText(problem)
            refreshBring()
          case Right(plan) if plan.empty =>
            running = false
            answer.setText(if plan.problems.isEmpty then "Nothing to do." else plan.problems.mkString("\n"))
            refreshBring()
          case Right(plan) =>
            val go = ButtonType("Download and set up", ButtonBar.ButtonData.OK_DONE)
            val yes = ui.choose(
              "Download and set up?",
              "Nothing has been downloaded yet. This is what happens:\n\n" + plan.text(),
              Vector(ButtonType.CANCEL, go)
            ) == go
            if !yes then
              running = false
              answer.setText("Nothing was downloaded.")
              refreshBring()
            else
              def tell(line: String): Unit = Threads.ui {
                answer.setText(line)
                ide.say(line)
              }
              InBackground(ToolInstall.run(plan, tell, () => !open, network, platform)) { done =>
                running = false
                val result = done.toEither.left.map(Problems.text).flatten
                val terminal = Option.when(result.isRight && plan.terminal.nonEmpty)(ide.openTerminal(plan.terminal))
                answer.setText(result.fold(
                  problem => "Stopped: " + problem,
                  _ =>
                    terminal match
                      case Some(Left(problem)) => problem
                      case Some(Right(_))      => "Watch the terminal. When it is done, press Check again."
                      case None                =>
                        "Done." + (if plan.problems.isEmpty then "" else " " + plan.problems.mkString(" "))
                ))
                check()
              }
      }

    val cards = VBox(8)
    PackChoice.values.foreach { choice =>
      val radio = RadioButton()
      radio.setToggleGroup(choices)
      radio.setUserData(choice)
      radio.setAccessibleText(choice.title)
      val text = VBox(2, label(choice.title, "row-title"), label(choice.detail, "muted small wrap"))
      HBox.setHgrow(text, Priority.ALWAYS)
      val card = HBox(10, radio, text)
      card.setAlignment(Pos.CENTER_LEFT)
      card.getStyleClass.addAll("card", "setup-card")
      text.setOnMouseClicked(_ => radio.fire())
      radio.setOnAction(_ => if choice != PackChoice.Custom then choose(Packs.of(choice), choice))
      cards.getChildren.add(card)
    }
    val list = VBox(6)
    Packs.groups.foreach { group =>
      list.getChildren.add(label(group, "field-label"))
      Packs.all.filter(_.group == group).foreach { pack =>
        val box = CheckBox(pack.title)
        box.setAccessibleText(pack.title + ". " + pack.detail)
        box.setSelected(ticked(pack.id))
        box.setOnAction(_ =>
          if !adjusting then
            if box.isSelected then ticked += pack.id else ticked -= pack.id
            val now = Packs.choice(chosen)
            choices.getToggles.forEach(toggle => if toggle.getUserData == now then toggle.setSelected(true))
            check()
        )
        checks(pack.id) = box
        val line = VBox(1, box, label(pack.detail, "muted small wrap"))
        line.setPadding(Insets(0, 0, 0, 4))
        list.getChildren.add(line)
      }
    }
    val choice = Packs.choice(chosen)
    choices.getToggles.forEach(toggle => if toggle.getUserData == choice then toggle.setSelected(true))
    bring.setOnAction(_ => start())
    val again = button("Check again", "link-button")(check())
    val right = VBox(
      10,
      label("On this computer", "field-label"),
      tools,
      label("Where missing tools go", "field-label"),
      own,
      system,
      row(bring, again),
      answer,
      label("Every address, digest and command is shown before anything is downloaded.", "muted small wrap")
    )
    def scroll(content: Region, width: Double): ScrollPane =
      val pane = ScrollPane(content)
      pane.setFitToWidth(true)
      pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
      content.setPadding(Insets(0, 10, 0, 0))
      pane.setPrefWidth(width)
      pane
    val imports = ImportPanel(places, ide.bring)
    val left = VBox(12, cards, imports.node, list)
    val middle = HBox(16, scroll(left, 430), scroll(right, 420))
    middle.getChildren.forEach(part => HBox.setHgrow(part, Priority.ALWAYS))
    VBox.setVgrow(middle, Priority.ALWAYS)
    val use = button(if first then "Start with these packs" else "Use these packs", "primary-button")(())
    use.setAccessibleText("Use these packs")
    val presets = button("Presets…", "link-button") { stage.foreach(_.close()); ide.presets() }
    val detailed = button("Set up in detail…", "link-button") { stage.foreach(_.close()); ide.detailed() }
    val foot = row(
      label("Change it any time in Settings → Packs…. Accounts and the look stay as they are.", "muted small wrap"),
      space(),
      presets,
      detailed,
      button(if first then "Not now" else "Cancel")(stage.foreach(_.close())),
      use
    )
    val body = VBox(
      14,
      label(if first then "Welcome to aivrelon" else "Packs", "window-title"),
      label("The editor is always there. Choose what comes with it.", "wrap soft"),
      middle,
      foot
    )
    val window = ui.window(if first then "Welcome" else "Packs", body, 940, 680)
    use.setOnAction(_ =>
      ide.use(chosen)
      window.close()
    )
    val hidden = window.getOnHidden
    window.setOnHidden(event =>
      hidden.handle(event)
      open = false
      if first then ide.seen()
    )
    stage = Some(window)
    open = true
    window.show()
    check()
    imports.load()
