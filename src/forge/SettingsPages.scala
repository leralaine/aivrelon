package forge
import javafx.beans.value.ObservableBooleanValue
import javafx.collections.{FXCollections, ObservableList}
import javafx.geometry.{Insets, Pos}
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.{DirectoryChooser, Window}
import java.nio.file.{Path, Paths}
import java.util.prefs.Preferences

/** The pages of the settings (editor, runtime profile, updates, appearance, AI, downloads) and the window of the
  * inspections. A component of the main window: it knows only what it is given; the settings window and the first start
  * show its pages.
  *
  * @param state
  *   the settings the pages change
  * @param preferences
  *   where settings without a property of `state` are kept (on save, code colours, update channel)
  * @param appearance
  *   the look of aivrelon, which the Appearance page changes
  * @param downloads
  *   the download center, whose buttons are on the Downloads page
  * @param updates
  *   new versions and the update channel
  * @param ui
  *   makes the window of the inspections
  * @param status
  *   writes a line into the window's status
  * @param themes
  *   the themes of switched-on plugins
  * @param layout
  *   lays out the nodes of one page
  * @param numberField
  *   a field for a whole number that follows a setting
  * @param owner
  *   the window a folder chooser belongs to
  * @param openFile
  *   the open file of the project and its language, if a project file is open
  * @param inspections
  *   the inspections of the open project
  * @param problemsChanged
  *   shows the problems again after the level of an inspection changed
  * @param ai
  *   what the AI page needs of the assistant
  */
private[forge] final class SettingsPages(
  state: IdeState,
  preferences: Preferences,
  appearance: Appearance,
  downloads: Downloads,
  updates: UpdateNotice,
  ui: Ui,
  status: String => Unit,
  themes: () => Vector[ActiveTheme],
  layout: Seq[Node] => ScrollPane,
  numberField: (javafx.beans.property.SimpleIntegerProperty, String) => TextField,
  owner: () => Window,
  openFile: () => Option[(Path, Language)],
  inspections: () => Inspections.Profile,
  problemsChanged: () => Unit,
  ai: SettingsPages.Ai
):
  /** Fills the last list of themes again, after plugins brought or took themes. */
  var refreshThemes: () => Unit = () => ()

  private def page(nodes: Node*): ScrollPane = layout(nodes)
  private def section(title: String, subtitle: String): VBox =
    VBox(2, label(title, "section-title"), label(subtitle, "muted small wrap"))
  private def label(text: String, classes: String): Label = Ui.label(text, classes)
  private def spacer(): HBox =
    val result = HBox()
    HBox.setHgrow(result, Priority.ALWAYS)
    result
  private def button(text: String, classes: String, action: () => Unit): Button = Ui.button(text, classes)(action())

  def editor(): ScrollPane =
    page(
      section("Hints", "From the programs that know the language"),
      explainedRow(
        "Show hints while typing",
        "Otherwise the list opens with Ctrl+Space only.",
        SettingsPages.linkedCheck(state.autoComplete, "")
      ),
      section("Imports", "They appear while you type and stay out of the way"),
      explainedRow(
        "Add imports while typing",
        "Only when one class fits. Otherwise aivrelon asks which one you mean.",
        SettingsPages.linkedCheck(state.autoImports, "")
      ),
      explainedRow(
        "Fold imports when a file opens",
        "One line instead of many. Click it to see them all.",
        SettingsPages.linkedCheck(state.foldImports, "")
      ),
      section("Star imports in Java and Kotlin", "import java.util.* instead of a line for every class"),
      explainedRow(
        "Classes of one package",
        "A star appears from this many imports on",
        numberField(state.starClasses, "Classes of one package")
      ),
      explainedRow(
        "Static names of one class",
        "The same for import static in Java",
        numberField(state.starStatics, "Static names of one class")
      ),
      section("On save", "Only when you save yourself, not when aivrelon saves before a run"),
      explainedRow(
        "Reformat the code",
        "Indents and spaces. Names stay as they are.",
        onSaveChoice("format", LanguageSupport.all.filter(_.refactoring.layout.nonEmpty).map(_.language))
      ),
      explainedRow(
        "Remove unused imports",
        "Nothing else in the file changes.",
        onSaveChoice("imports", LanguageSupport.all.filter(_.importing.removesUnused).map(_.language))
      ),
      section("Rules of the open file", "What .editorconfig says"),
      label(fileRules, "wrap soft"),
      section("Inspections", "Which mistakes the analyzer tells about in this project"),
      button("Choose inspections…", "chip-button", () => showInspections())
    )

  private def onSave(action: String): Set[String] =
    Settings.onSave(action)(preferences).split(",").filter(_.nonEmpty).toSet

  private def onSaveChoice(action: String, languages: Vector[Language]): MenuButton =
    def title = if onSave(action).isEmpty then "Off" else onSave(action).toVector.sorted.mkString(", ")
    val choice = MenuButton(title)
    languages.foreach { language =>
      val item = CheckMenuItem(language.title)
      item.setSelected(onSave(action)(language.title))
      item.setOnAction(_ =>
        val next = if item.isSelected then onSave(action) + language.title else onSave(action) - language.title
        Settings.onSave(action)(preferences) = (next.mkString(","))
        choice.setText(title)
      )
      choice.getItems.add(item)
    }
    choice.setAccessibleText("Languages for " + action + " on save")
    choice

  /** What `.editorconfig` says about the open file. */
  private def fileRules: String =
    openFile() match
      case None                   => "Open a file of a project to see its rules."
      case Some((path, language)) =>
        val config = EditorConfig.of(path)
        val indent = config.indent.fold("indent as the file has it")(unit =>
          if unit == "\t" then "tabs" else s"${unit.length} spaces"
        )
        val ends = config.endOfLine.fold(if EditorConfig.windowsLines(path) then "CRLF" else "LF")(value =>
          if value == "\r\n" then "CRLF" else if value == "\r" then "CR" else "LF"
        )
        val extra = Vector(
          Option.when(config.trimTrailing)("spaces at the ends of lines are removed"),
          config.finalNewline.map(on => if on then "a last empty line is added" else "no last empty line")
        ).flatten
        val from = EditorConfig.sources(path)
        (Vector(language.title, indent, ends) ++ extra).mkString(" · ") + "\n" +
          (if from.isEmpty then "No .editorconfig speaks about this file." else "From " + from.mkString(", then "))

  def showInspections(chosen: Option[String] = None): Unit =
    val profile = inspections()
    val rows = Inspections.rules.map { rule =>
      val level = ComboBox[String](FXCollections.observableArrayList(Inspections.Level.values.map(_.title).toSeq*))
      level.setValue(profile.level(rule.id).title)
      level.setAccessibleText("Level of " + rule.title)
      level.setOnAction(_ =>
        Inspections.Level.values.find(_.title == level.getValue).foreach(profile.set(rule.id, _))
        problemsChanged()
      )
      val row = explainedRow(rule.title, rule.example, level)
      if chosen.contains(rule.id) then row.setStyle("-fx-border-color: -forge-accent; -fx-border-width: 2;")
      row -> chosen.contains(rule.id)
    }
    val note = label("For this project only. Errors of the compiler are always shown.", "muted small wrap")
    val box = VBox(8, note +: rows.map(_._1)*)
    box.setPadding(Insets(14))
    val scroll = ScrollPane(box)
    scroll.setFitToWidth(true)
    val window = ui.window("Inspections", scroll, 640, 620)
    window.show()
    rows.zipWithIndex.collectFirst { case ((_, true), index) => scroll.setVvalue(index.toDouble / (rows.size - 1)) }

  private def explainedRow(title: String, subtitle: String, control: Control): HBox =
    control match
      case check: CheckBox => check.setAccessibleText(title)
      case _               =>
    val text = VBox(2, label(title, "row-title"), label(subtitle, "muted small wrap"))
    HBox.setHgrow(text, Priority.ALWAYS)
    val box = HBox(16, text, control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  def performance(): ScrollPane =
    val group = ToggleGroup()
    val box = VBox(12)
    PerformanceMode.values.foreach(mode =>
      val radio = RadioButton(mode.title)
      radio.setToggleGroup(group)
      radio.setSelected(state.mode == mode)
      radio.setOnAction(_ => state.performance.set(mode.title))
      val detail = label(mode.subtitle, "muted small wrap")
      val extras = label(
        mode match
          case PerformanceMode.Notepad  => "No highlighting, prediction, AI/DB/Docker or glass effects"
          case PerformanceMode.Balanced => "Async highlighting · completion · enabled modules"
          case PerformanceMode.Full     => "Diagnostics · metrics · debug inspector · full Liquid Glass"
        ,
        "small wrap"
      )
      val row = VBox(6, radio, detail, extras)
      row.getStyleClass.add("card")
      box.getChildren.add(row)
    )
    page(
      section("Runtime profile", "Switch without restarting"),
      box
    )

  def updatesPage(): ScrollPane =
    val group = ToggleGroup()
    val chosen = updates.channel
    val box = VBox(12)
    UpdateChannel.values.foreach { channel =>
      val radio = RadioButton(channel.title)
      radio.setToggleGroup(group)
      radio.setSelected(channel == chosen)
      radio.setOnAction { _ =>
        Settings.updateChannel(preferences) = channel.id
        updates.channelChanged()
      }
      val row = VBox(6, radio, label(channel.hint, "muted small wrap"))
      row.getStyleClass.add("card")
      box.getChildren.add(row)
    }
    val version = Option(System.getProperty("jpackage.app-version")).fold("a development build")("version " + _)
    page(
      section("Update channel", "You have " + version),
      box,
      section("New versions", "From the releases of aivrelon on GitHub"),
      updates.pane()
    )

  def themeChoice(): ComboBox[String] =
    val builtIn = Vector(
      "aivrelon",
      "System",
      "Prism",
      "Prism Light",
      "Graphite",
      "Light",
      "Ocean",
      "Rose",
      "Forest",
      "Contrast",
      "Custom"
    )
    val list = ComboBox[String]()
    list.setConverter(new javafx.util.StringConverter[String]:
      override def toString(key: String): String = themes().find(_.key == key).fold(key)(_.title)
      override def fromString(text: String): String = text)
    var filling = false
    refreshThemes = () =>
      filling = true
      list.getItems.setAll((builtIn ++ themes().map(_.key))*)
      list.setValue(state.theme.get())
      filling = false
    refreshThemes()
    list.setOnAction(_ =>
      if filling || list.getValue == null then ()
      else if list.getValue == "Custom" && appearance.custom.isEmpty then
        list.setValue(state.theme.get())
        status("Generate a custom theme with AI first")
      else state.theme.set(list.getValue)
    )
    list
  def accentChoice(): ComboBox[String] =
    val accents = ComboBox[String](FXCollections.observableArrayList(Theme.accents.map(_._1)*))
    accents.setValue(state.accent.get())
    accents.setOnAction(_ => state.accent.set(accents.getValue))
    accents
  def sizeChoice(): Slider =
    val size = Slider(12, 16, state.fontSize.get().toDouble)
    size.setMajorTickUnit(1)
    size.setSnapToTicks(true)
    size.setShowTickLabels(true)
    size.valueProperty().addListener((_, _, value) => state.fontSize.set(value.intValue().toString))
    size
  def level(
    property: javafx.beans.property.SimpleIntegerProperty,
    from: String,
    to: String,
    name: String
  ): HBox =
    val slider = Slider(0, 100, property.get())
    slider.setPrefWidth(230)
    slider.setBlockIncrement(5)
    slider.setAccessibleText(name)
    val value = label(property.get().toString + "%", "small")
    value.setMinWidth(40)
    value.setAlignment(Pos.CENTER_RIGHT)
    slider.valueProperty().addListener((_, _, v) => property.set(v.doubleValue().round.toInt))
    val moved: javafx.beans.value.ChangeListener[Number] = (_, _, now) =>
      value.setText(now.toString + "%")
      if slider.getValue.round.toInt != now.intValue then slider.setValue(now.doubleValue)
    // The slider holds the listener, so it goes away together with the window.
    slider.getProperties.put("moved", moved)
    property.addListener(javafx.beans.value.WeakChangeListener(moved))
    val box = Ui.row(label(from, "muted small"), slider, label(to, "muted small"), value)
    val follow: Runnable = () =>
      box.setDisable(state.mode == PerformanceMode.Notepad &&
        (property eq state.glass) ||
        state.theme.get() == "Contrast" &&
        ((property eq state.glass) || (property eq state.strength) || (property eq state.darkness)))
    follow.run()
    state.theme.addListener((_, _, _) => follow.run())
    box

  def appearancePage(): ScrollPane =
    val iconPreview = javafx.scene.image.ImageView()
    iconPreview.setFitWidth(72)
    iconPreview.setFitHeight(72)
    iconPreview.imageProperty().bind(appearance.icon)
    val mood = TextField()
    mood.setPromptText("e.g. calm light glass with blue accents")
    val generate = button("Generate theme with AI", "", () => appearance.generate(mood.getText))
    page(
      // One heading for one thing, and every slider says what it changes (aivrelon-137).
      section("Colours of the window", "Applied to every window"),
      settingRow("Theme", themeChoice()),
      settingRow("Accent", accentChoice()),
      settingRow(
        "Darkness",
        Ui.row(
          button("Original", "link-button", () => state.darkness.set(appearance.originalDarkness)),
          level(state.darkness, "Light", "Dark", "Darkness")
        )
      ),
      label("How light or dark the panels are. Every theme remembers its own Darkness.", "muted small wrap"),
      settingRow("Theme strength", level(state.strength, "Muted", "Vivid", "Theme strength")),
      label(
        "How much colour the panels take from the theme. Text keeps its contrast whatever Darkness and strength say.",
        "muted small wrap"
      ),
      settingRow("Interface size", sizeChoice()),
      settingRow("Left panel", SettingsPages.linkedCheck(state.railNames, SettingsPages.railNames)),
      label(
        "The panel gets wider and every tool shows its name next to its icon. The tooltip says what the tool does.",
        "muted small wrap"
      ),
      section("Liquid Glass", "How much of the colours behind shines through the panels"),
      settingRow("Glass", level(state.glass, "Flat", "Glass", "Liquid Glass")),
      label("Notepad always uses flat panels. Text keeps its contrast at every level.", "muted small wrap"),
      section("Code colours", "Apart from the colours of the window"),
      settingRow("Colours", codeColourChoice()),
      codeSample(),
      section("App icon", "Shown in the Dock, in Finder and in the window"),
      settingRow("Preview", HBox(iconPreview)),
      settingRow("Icon colour", level(state.iconVivid, "Muted", "Vivid", "Icon colour")),
      settingRow("Icon depth", level(state.iconDepth, "Flat", "Deep", "Icon depth")),
      settingRow(
        "Match theme",
        SettingsPages.linkedCheck(state.iconMatchesTheme, "Use the colours of the current theme")
      ),
      section("AI theme", "Validated JSON · contrast checked before applying"),
      mood,
      generate
    )

  private def codeColourChoice(): ComboBox[String] =
    val choice = ComboBox[String](FXCollections.observableArrayList(CodeColours.names*))
    choice.setValue(Some(preferences.get(
      "codeColours",
      ""
    )).filter(CodeColours.names.contains).getOrElse(CodeColours.fromTheme))
    choice.setAccessibleText("Colours of the code")
    choice.setOnAction(_ =>
      Settings.codeColours(preferences) = choice.getValue
      appearance.apply()
    )
    choice

  /** A line of code in the colours that are on now. */
  private def codeSample(): HBox =
    val parts = Vector(
      "return " -> "keyword",
      "greet" -> "call",
      "(" -> "text",
      "\"Hello\"" -> "string",
      ", " -> "text",
      "42" -> "number",
      ") " -> "text",
      "// sample" -> "comment"
    )
    val box = HBox(parts.map { (word, kind) =>
      val piece = Label(word)
      piece.setStyle("-fx-font-family: monospace; -fx-text-fill: " +
        (if kind == "text" then "-forge-code-text" else "-forge-syn-" + kind) + ";")
      piece.setMinWidth(Region.USE_PREF_SIZE)
      piece
    }*)
    box.setStyle("-fx-background-color: -forge-code-bg; -fx-background-radius: 8; -fx-padding: 12;")
    box

  def aiPage(): ScrollPane =
    val providers = ComboBox[String](ai.providers)
    providers.disableProperty().bind(ai.busy)
    providers.setValue(state.provider.get())
    providers.valueProperty().bindBidirectional(state.provider)
    page(
      section("AI actions", "Per-project access and remembered approvals"),
      button("Action permissions…", "primary-button", () => ai.permissions()),
      section("Provider", "Local models and installed CLIs"),
      settingRow("Active adapter", providers),
      button("Local AI…", "", () => ai.local()),
      button("Check AI providers", "", () => ai.check()),
      section("Read-only context", "Every data type can be disabled"),
      SettingsPages.linkedCheck(state.aiCodeAccess, "Active file and selected code"),
      SettingsPages.linkedCheck(state.aiDatabaseAccess, "Database table and column names"),
      SettingsPages.linkedCheck(state.aiTerminalAccess, "Recent terminal output"),
      SettingsPages.linkedCheck(state.aiDebugAccess, "Debugger state and logs"),
      label(
        "Context switches control what aivrelon sends. External providers also have their own settings. Commands run with your user permissions.",
        "muted small wrap"
      )
    )

  def downloadsPage(): ScrollPane =
    val resources = ComboBox[InstallResource](FXCollections.observableArrayList(InstallResource.values*))
    resources.setValue(InstallResource.Jdk25)
    resources.setMaxWidth(Double.MaxValue)
    val target = TextField(Paths.get(System.getProperty("user.home"), "ForgeSDKs").toString)
    val browse = button(
      "Browse",
      "",
      () =>
        val chooser = DirectoryChooser()
        chooser.setTitle("Select installation directory")
        val directory = chooser.showDialog(owner())
        if directory != null then target.setText(directory.getAbsolutePath)
    )
    val targetRow = HBox(6, target, browse)
    HBox.setHgrow(target, Priority.ALWAYS)
    val install = button("Install", "primary-button", () => downloads.install(resources.getValue, target.getText))
    val cancel = button("Cancel download", "", () => downloads.cancel())
    val coordinates = TextField()
    coordinates.setPromptText("org.apache.commons:commons-lang3:3.20.0")
    val library = button("Resolve library", "", () => downloads.resolveLibrary(coordinates.getText, target.getText))
    page(
      section("Download center", "SDKs and libraries stay inside your chosen directory"),
      label("Language or SDK", "small"),
      resources,
      label("Installation directory", "small"),
      targetRow,
      HBox(8, install, cancel),
      label(
        "JDK 25/21 · Go · Kotlin · Python via uv · Rust via rustup\nXcode opens Apple's official system installer when required.",
        "muted small wrap"
      ),
      section("Maven library", "group:artifact:version · transitive dependencies included"),
      coordinates,
      library,
      label(
        "No system Java or shell PATH is changed. Maven artifacts use an isolated Coursier cache in the selected directory. Progress and exact CLI errors appear in Terminal.",
        "muted small wrap"
      )
    )

  private def settingRow(title: String, control: Region): HBox =
    val box = HBox(16, label(title, "row-title"), spacer(), control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

private[forge] object SettingsPages:
  /** What the AI page needs of the assistant: its providers, whether it is busy (the choice waits), and its windows. */
  final case class Ai(
    providers: ObservableList[String],
    busy: ObservableBooleanValue,
    permissions: () => Unit,
    local: () => Unit,
    check: () => Unit
  )

  /** A check box that follows a setting. */
  /** The words of the setting that puts names on the left rail, on the Appearance page and in the setup window. */
  val railNames = "Show tool names on the left panel"

  def linkedCheck(property: javafx.beans.property.SimpleBooleanProperty, title: String): CheckBox =
    val check = CheckBox(title)
    check.setSelected(property.get())
    check.setOnAction(_ => property.set(check.isSelected))
    check
