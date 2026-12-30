package forge

import javafx.beans.value.{ChangeListener, ObservableValue}
import javafx.collections.FXCollections
import javafx.geometry.{Insets, Pos}
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.Stage

/** One question of the detailed setup. `rare` ones wait behind More, `whole` ones take the full width. */
case class SetupEntry(
  title: String,
  hint: String,
  control: () => Node,
  rare: Boolean = false,
  words: String = "",
  whole: Boolean = false
):
  def fits(query: String): Boolean =
    val text = (title + " " + hint + " " + words).toLowerCase
    query.toLowerCase.split("\\s+").filter(_.nonEmpty).forall(text.contains)
case class SetupSection(title: String, icon: String, question: String, entries: Vector[SetupEntry])

object SetupWindow:
  trait Ide:
    def current: Setup

    /** Takes the new setup and keeps the old one for Undo. */
    def take(next: Setup): Unit
    def before: Option[Setup]
    def undo(): Unit
    def aiOn: Boolean
    def sections: Vector[SetupSection]

    /** Everything the small picture of the window depends on. */
    def watched: Vector[ObservableValue[?]]
    def browse(url: String): Unit

    /** The user has seen the first window. */
    def seen(): Unit

/** The first start, the presets and the detailed setup. */
final class SetupWindow(ui: Ui, ide: SetupWindow.Ide):
  import Ui.{button, label, row, space}

  def welcome(): Unit =
    var stage: Stage = null
    var next = () => ()
    def choice(title: String, text: String, classes: String)(action: => Unit): Button =
      val b = button("", "setup-choice " + classes) {
        next = () => action
        stage.close()
      }
      val words = VBox(2, label(title, "row-title"), label(text, "small wrap"))
      words.setPrefWidth(420)
      b.setGraphic(words)
      b.setAccessibleText(title)
      b.setMaxWidth(Double.MaxValue)
      b.setMinHeight(66)
      b.setPrefHeight(66)
      b
    val body = VBox(
      12,
      label("Welcome to aivrelon", "window-title"),
      label(
        "This is the most basic version: your files and the editor. Here you can add what you need. You can change your mind at any time in Configure → My setup.",
        "wrap soft"
      ),
      choice(
        "Choose a preset",
        "Python for data, Kotlin for Android, React… Say what you do and get the right tools.",
        "primary-button"
      )(presets()),
      choice(
        "Set it up in detail",
        "Languages, panels, plugins, AI and accounts, one simple question after another.",
        ""
      )(detailed()),
      choice("Keep it simple", "Nothing more. Start writing.", "")(())
    )
    stage = ui.window("Welcome", body, 500, 390)
    val hidden = stage.getOnHidden
    stage.setOnHidden(event =>
      hidden.handle(event)
      ide.seen()
      next()
    )
    stage.show()

  def presets(): Unit =
    val start = ide.current
    var stage: Stage = null
    val chosen = scala.collection.mutable.LinkedHashSet.from(start.presets.flatMap(Preset.find))
    val groups = ListView[String](FXCollections.observableArrayList(Preset.groups*))
    groups.getStyleClass.add("starter-list")
    groups.setPrefWidth(200)
    groups.setMinWidth(180)
    groups.setAccessibleText("Languages")
    val cards = VBox(8)
    val result = VBox(8)
    val apply = button("Use this setup", "primary-button") {
      ide.take(Preset.setup(chosen.toVector))
      stage.close()
    }
    def show(): Unit =
      apply.setDisable(chosen.isEmpty)
      val shown = Vector.newBuilder[Node]
      if chosen.isEmpty then shown += label("Tick one or several kinds of work. They add up.", "muted wrap")
      else
        shown += label(chosen.map(preset => preset.group + ": " + preset.title).mkString("\n"), "row-title wrap")
        val next = Preset.setup(chosen.toVector)
        val changes = start.changes(next)
        def part(title: String, all: Vector[SetupChange]) = if all.nonEmpty then
          shown += label(title, "field-label")
          shown += label(all.map(_.text).mkString(", "), "small wrap")
        part("You get", changes.filter(_.on))
        part("Put away", changes.filterNot(_.on))
        Preset.disagreements(chosen.toVector).foreach(words => shown += label(words, "warning-text small wrap"))
        if changes.isEmpty then shown += label("This is what you have now.", "muted small wrap")
        if next.languages.size < Language.values.length then
          shown += label(
            "Your files are always all shown. A language that is off only has no help while you write.",
            "muted small wrap"
          )
        val needs = Preset.needs(chosen.toVector)
        if needs.nonEmpty then
          shown += label("Programs for this work", "field-label")
          shown += programs(needs)
          shown += label("Nothing is downloaded before you say so.", "muted small wrap")
        shown += label("Accounts, AI and the look of the program stay as they are.", "muted small wrap")
      result.getChildren.setAll(shown.result()*)
    def list(group: String): Unit =
      cards.getChildren.setAll(Preset.all.filter(_.group == group).map { preset =>
        val check = CheckBox()
        check.setAccessibleText(preset.title + ". " + preset.detail)
        check.setSelected(chosen(preset))
        check.setOnAction(_ =>
          if check.isSelected then chosen += preset else chosen -= preset
          groups.refresh()
          show()
        )
        val text = VBox(2, label(preset.title, "row-title"), label(preset.detail, "muted small wrap"))
        HBox.setHgrow(text, Priority.ALWAYS)
        val card = HBox(12, check, text)
        card.setAlignment(Pos.CENTER_LEFT)
        card.getStyleClass.addAll("card", "setup-card")
        text.setOnMouseClicked(_ => check.fire())
        card
      }*)
    groups.setCellFactory(_ =>
      new ListCell[String]:
        override protected def updateItem(item: String, empty: Boolean): Unit =
          super.updateItem(item, empty)
          val count = if item == null then 0 else chosen.count(_.group == item)
          setText(if empty || item == null then null else item + (if count == 0 then "" else "  ·  " + count))
    )
    groups.getSelectionModel.selectedItemProperty().addListener((_, _, now) => if now != null then list(now))
    val middle = HBox(16, groups, scroll(cards), side(result))
    HBox.setHgrow(middle.getChildren.get(1), Priority.ALWAYS)
    VBox.setVgrow(middle, Priority.ALWAYS)
    val foot = row()
    ide.before.foreach(_ =>
      foot.getChildren.add(button("Undo last preset", "link-button") {
        ide.undo()
        stage.close()
      })
    )
    foot.getChildren.addAll(
      button("Simplest view", "link-button") {
        ide.take(Setup.simple)
        stage.close()
      },
      button("Set up in detail…", "link-button") {
        stage.close()
        detailed()
      },
      space(),
      button("Cancel")(stage.close()),
      apply
    )
    val body = VBox(14, label("What do you do?", "window-title"), middle, foot)
    stage = ui.window("Presets", body, 900, 640)
    groups.getSelectionModel.select(chosen.headOption.fold(Preset.groups.head)(_.group))
    show()
    stage.show()

  /** The programs of a kind of work: which are here, and one button that brings the ticked ones. */
  private def programs(needs: Vector[Need]): Node =
    val system = AiSetup.here
    val ticks = scala.collection.mutable.LinkedHashSet.empty[String]
    val answer = label("", "muted small wrap")
    val install = button("Download and install ticked", "primary-button")(())
    install.setDisable(true)
    install.setOnAction(_ => bring(Installer.commands(ticks.toVector, system, PlatformTools.program), answer))
    var offered = false
    val lines = needs.map { need =>
      if need.found() then label("✓  " + need.title + " is on this computer", "small wrap")
      else
        val site = button("Where to get it", "link-button")(ide.browse(need.site))
        site.setAccessibleText("Where to get " + need.title)
        if Installer.can(need.title, system, PlatformTools.program) then
          offered = true
          val tick = CheckBox(need.title)
          tick.setOnAction(_ =>
            if tick.isSelected then ticks += need.title else ticks -= need.title
            install.setDisable(ticks.isEmpty)
          )
          row(tick, site)
        else row(label("✗  " + need.title + ": get it from its site", "small wrap"), site)
    }
    val box = VBox(8, lines*)
    if offered then box.getChildren.addAll(install, answer)
    box

  /** Shows what will run and runs it only after a yes. */
  private def bring(commands: Vector[String], answer: Label): Unit =
    val go = ButtonType("Download and install", ButtonBar.ButtonData.OK_DONE)
    val text =
      "A terminal opens and runs these commands. They download from the package manager of your system and may ask for your password:\n\n" +
        commands.mkString("\n")
    if ui.choose("Download and install?", text, Vector(go, ButtonType.CANCEL)) == go then
      answer.setText(AiSetup.openTerminal(
        commands.mkString("\n"),
        "Done. Close this window and start aivrelon again."
      ).fold(
        identity,
        _ => "Watch the terminal. When it is done, start aivrelon again so that it finds the programs."
      ))

  /** What comes with a language, and the programs it needs. */
  def tools(kit: Ecosystem): Unit =
    var stage: Stage = null
    val current = ide.current
    val next = kit.add(current)
    val shown = Vector.newBuilder[Node]
    shown += label("Tools for " + kit.language.title, "window-title")
    val added = current.changes(next).filter(_.on).map(_.text)
    shown += label("Added to your window", "field-label")
    shown += label(if added.isEmpty then "Everything of this is on already." else added.mkString(", "), "small wrap")
    shown += label("Programs on this computer", "field-label")
    shown += programs(kit.needs)
    shown += label("Nothing is downloaded before you say so. Nothing you have now is put away.", "muted small wrap")
    val content = VBox(8, shown.result()*)
    val page = scroll(content)
    VBox.setVgrow(page, Priority.ALWAYS)
    val body = VBox(
      14,
      page,
      row(
        space(),
        button("Cancel")(stage.close()),
        button("Add these tools", "primary-button") {
          ide.take(next)
          stage.close()
        }
      )
    )
    stage = ui.window("Tools for " + kit.language.title, body, 520, 520)
    stage.show()

  def detailed(first: String = ""): Unit =
    var stage: Stage = null
    val sections = ide.sections
    val names = ListView[SetupSection](FXCollections.observableArrayList(sections*))
    names.getStyleClass.add("starter-list")
    names.setPrefWidth(190)
    names.setMinWidth(180)
    names.setAccessibleText("Sections")
    names.setCellFactory(_ =>
      new ListCell[SetupSection]:
        override protected def updateItem(item: SetupSection, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty || item == null then null else item.title)
          setGraphic(if empty || item == null then null
          else
            val holder = StackPane(small(item.icon, 14))
            holder.setMinSize(22, 18)
            holder)
    )
    val search = TextField()
    search.setPromptText("Search all settings")
    search.setAccessibleText("Search all settings")
    val content = VBox(12)
    val page = scroll(content)
    def line(entry: SetupEntry): Node =
      val control = entry.control()
      if entry.whole then
        control
      else
        control match
          case check: CheckBox => check.setAccessibleText(entry.title)
          case _               =>
        val text = VBox(2, label(entry.title, "row-title"))
        if entry.hint.nonEmpty then text.getChildren.add(label(entry.hint, "muted small wrap"))
        HBox.setHgrow(text, Priority.ALWAYS)
        val box = HBox(16, text, control)
        box.setAlignment(Pos.CENTER_LEFT)
        box.getStyleClass.add("card")
        box
    def show(section: SetupSection): Unit =
      val (rare, usual) = section.entries.partition(_.rare)
      content.getChildren.setAll(label(section.question, "section-title wrap"))
      content.getChildren.addAll(usual.map(line)*)
      if rare.nonEmpty then
        val more = button("More", "link-button")(())
        more.setOnAction(_ =>
          content.getChildren.remove(more)
          content.getChildren.addAll(rare.map(line)*)
        )
        content.getChildren.add(more)
      page.setVvalue(0)
    def find(query: String): Unit =
      val found = sections.map(section =>
        section -> section.entries.filter(entry =>
          entry.title.nonEmpty && (entry.fits(query) || SetupEntry(section.title, "", null).fits(query))
        )
      ).filter(_._2.nonEmpty)
      content.getChildren.setAll((if found.isEmpty then Vector(label("Nothing found. Try another word.", "muted wrap"))
                                  else
                                    found.flatMap((section, entries) =>
                                      label(section.title, "section-title") +: entries.map(line)
                                    )
      )*)
      page.setVvalue(0)
    names.getSelectionModel.selectedItemProperty().addListener((_, _, now) =>
      if now != null then
        if search.getText.nonEmpty then search.clear()
        show(now)
    )
    search.textProperty().addListener((_, _, now) =>
      if now.trim.nonEmpty then find(now.trim) else Option(names.getSelectionModel.getSelectedItem).foreach(show)
    )
    val picture = VBox(8)
    def draw(): Unit = picture.getChildren.setAll(
      label("Your window", "field-label"),
      sketch(ide.current, ide.aiOn),
      label("Changes apply at once. Skip whatever you like.", "muted small wrap")
    )
    val follow: ChangeListener[Any] = (_, _, _) => draw()
    val watched = ide.watched.map(_.asInstanceOf[ObservableValue[Any]])
    watched.foreach(_.addListener(follow))
    draw()
    val middle = HBox(16, VBox(8, search, names), page, side(picture))
    VBox.setVgrow(names, Priority.ALWAYS)
    HBox.setHgrow(page, Priority.ALWAYS)
    VBox.setVgrow(middle, Priority.ALWAYS)
    val foot = row(
      button("Presets…", "link-button") {
        stage.close()
        presets()
      },
      space(),
      button("Done", "primary-button")(stage.close())
    )
    val body = VBox(14, label("Set up aivrelon", "window-title"), middle, foot)
    stage = ui.window("My setup", body, 1000, 700)
    val hidden = stage.getOnHidden
    stage.setOnHidden(event =>
      hidden.handle(event)
      watched.foreach(_.removeListener(follow))
    )
    names.getSelectionModel.select(sections.indexWhere(_.title == first).max(0))
    stage.show()
    names.requestFocus()

  private def scroll(content: Region): ScrollPane =
    val pane = ScrollPane(content)
    pane.setFitToWidth(true)
    pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    content.setPadding(Insets(0, 10, 0, 0))
    pane
  private def side(content: Region): ScrollPane =
    val pane = scroll(content)
    pane.setMinWidth(240)
    pane.setPrefWidth(240)
    pane
  private def small(key: String, size: Double): Node =
    val icon = Ui.icon(key)
    val bounds = icon.getLayoutBounds
    val by = size / bounds.getWidth.max(bounds.getHeight)
    icon.setScaleX(by)
    icon.setScaleY(by)
    javafx.scene.Group(icon)

  /** A drawing of the main window: what is on the left, in the middle, on the right and below. */
  private def sketch(setup: Setup, ai: Boolean): Region =
    val quiet = setup.mode == PerformanceMode.Notepad
    val rail = VBox(7)
    rail.getChildren.addAll((Vector("search", "project") ++
      Vector("vcs", "database", "docker", "build").filter(name => setup.panels(name) && (name == "vcs" || !quiet)) ++
      Option.when(ai && !quiet)("ai")).map(small(_, 9))*)
    rail.setAlignment(Pos.TOP_CENTER)
    rail.setMinWidth(20)
    rail.setPadding(Insets(8, 0, 0, 0))
    def block(style: String): Region =
      val region = StackPane()
      region.getStyleClass.addAll("sketch-block", style)
      region
    val files = block("sketch-side")
    files.setMinWidth(34)
    val code = VBox(
      5,
      Vector(60, 84, 48, 72, 30).map { width =>
        val bar = Region()
        bar.getStyleClass.add("sketch-line")
        bar.setMaxWidth(width * 0.8)
        bar.setMinHeight(3)
        bar
      }*
    )
    code.setPadding(Insets(9))
    val editor = StackPane(code)
    editor.getStyleClass.addAll("sketch-block", "sketch-code")
    VBox.setVgrow(editor, Priority.ALWAYS)
    val center = VBox(4, editor)
    if setup.console then
      val below = label(setup.tabs.size.toString + (if setup.tabs.size == 1 then " tab" else " tabs"), "muted small")
      val console = StackPane(below)
      console.getStyleClass.addAll("sketch-block", "sketch-side")
      console.setMinHeight(32)
      center.getChildren.add(console)
    HBox.setHgrow(center, Priority.ALWAYS)
    val box = HBox(4, rail, files, center)
    if ai && !quiet then
      val panel = block("sketch-side")
      panel.setMinWidth(46)
      box.getChildren.add(panel)
    box.setMinHeight(150)
    box.setMaxHeight(150)
    box.getStyleClass.add("sketch")
    box.setAccessibleText("A small picture of your window")
    box
