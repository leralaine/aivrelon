package forge
import javafx.collections.FXCollections
import javafx.geometry.{Insets, Pos}
import javafx.scene.{control => jfxc}
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.DirectoryChooser
import java.nio.file.Paths
import scala.collection.mutable

/** The pages of the settings. A part of the main window. */
private[forge] trait IdeSettings:
  app: ForgeIde =>

  private[forge] def constructorEditor(): ScrollPane =
    page(
      sectionHeader("Hints", "From the programs that know the language"),
      explainedRow(
        "Show hints while typing",
        "Otherwise the list opens with Ctrl+Space only.",
        linkedCheck(state.autoComplete, "")
      ),
      sectionHeader("Imports", "They appear while you type and stay out of the way"),
      explainedRow(
        "Add imports while typing",
        "Only when one class fits. Otherwise aivrelon asks which one you mean.",
        linkedCheck(state.autoImports, "")
      ),
      explainedRow(
        "Fold imports when a file opens",
        "One line instead of many. Click it to see them all.",
        linkedCheck(state.foldImports, "")
      ),
      sectionHeader("Star imports in Java and Kotlin", "import java.util.* instead of a line for every class"),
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
      sectionHeader("On save", "Only when you save yourself, not when aivrelon saves before a run"),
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
      sectionHeader("Rules of the open file", "What .editorconfig says"),
      label(fileRules, "wrap soft"),
      sectionHeader("Inspections", "Which mistakes the analyzer tells about in this project"),
      button("Choose inspections…", "chip-button", () => showInspections())
    )

  private[forge] def onSaveChoice(action: String, languages: Vector[Language]): MenuButton =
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

  private[forge] def fileRules: String =
    project.flatMap(_.paths.get(currentFile)) match
      case None       => "Open a file of a project to see its rules."
      case Some(path) =>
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
        (Vector(currentFile.language.title, indent, ends) ++ extra).mkString(" · ") + "\n" +
          (if from.isEmpty then "No .editorconfig speaks about this file." else "From " + from.mkString(", then "))

  private[forge] lazy val inspectionProfiles = mutable.Map.empty[String, Inspections.Profile]
  private[forge] def inspections: Inspections.Profile =
    val key = project.fold("none")(open => Integer.toHexString(open.root.toString.hashCode))
    inspectionProfiles.getOrElseUpdate(key, Inspections.Profile(preferences.node("inspections").node(key)))

  private[forge] def showInspections(chosen: Option[String] = None): Unit =
    val profile = inspections
    val rows = Inspections.rules.map { rule =>
      val level = ComboBox[String](FXCollections.observableArrayList(Inspections.Level.values.map(_.title).toSeq*))
      level.setValue(profile.level(rule.id).title)
      level.setAccessibleText("Level of " + rule.title)
      level.setOnAction(_ =>
        Inspections.Level.values.find(_.title == level.getValue).foreach(profile.set(rule.id, _))
        showProblems()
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

  private[forge] def explainedRow(title: String, subtitle: String, control: Control): HBox =
    control match
      case check: CheckBox => check.setAccessibleText(title)
      case _               =>
    val text = VBox(2, label(title, "row-title"), label(subtitle, "muted small wrap"))
    HBox.setHgrow(text, Priority.ALWAYS)
    val box = HBox(16, text, control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  private[forge] def constructorPerformance(): ScrollPane =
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
      sectionHeader("Runtime profile", "Switch without restarting"),
      box
    )

  private[forge] def constructorUpdates(): ScrollPane =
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
      sectionHeader("Update channel", "You have " + version),
      box,
      sectionHeader("New versions", "From the releases of aivrelon on GitHub"),
      updates.pane()
    )

  private[forge] def themeChoice(): ComboBox[String] =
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
    val themes = ComboBox[String]()
    themes.setConverter(new javafx.util.StringConverter[String]:
      override def toString(key: String): String = active.themes.find(_.key == key).fold(key)(_.title)
      override def fromString(text: String): String = text)
    var filling = false
    refreshThemeList = () =>
      filling = true
      themes.getItems.setAll((builtIn ++ active.themes.map(_.key))*)
      themes.setValue(state.theme.get())
      filling = false
    refreshThemeList()
    themes.setOnAction(_ =>
      if filling || themes.getValue == null then ()
      else if themes.getValue == "Custom" && appearance.custom.isEmpty then
        themes.setValue(state.theme.get())
        setStatus("Generate a custom theme with AI first")
      else state.theme.set(themes.getValue)
    )
    themes
  private[forge] def accentChoice(): ComboBox[String] =
    val accents = ComboBox[String](FXCollections.observableArrayList(Theme.accents.map(_._1)*))
    accents.setValue(state.accent.get())
    accents.setOnAction(_ => state.accent.set(accents.getValue))
    accents
  private[forge] def sizeChoice(): Slider =
    val size = Slider(12, 16, state.fontSize.get().toDouble)
    size.setMajorTickUnit(1)
    size.setSnapToTicks(true)
    size.setShowTickLabels(true)
    size.valueProperty().addListener((_, _, value) => state.fontSize.set(value.intValue().toString))
    size
  private[forge] def level(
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

  private[forge] def constructorAppearance(): ScrollPane =
    val iconPreview = javafx.scene.image.ImageView()
    iconPreview.setFitWidth(72)
    iconPreview.setFitHeight(72)
    iconPreview.imageProperty().bind(appearance.icon)
    val mood = TextField()
    mood.setPromptText("e.g. calm light glass with blue accents")
    val generate = button("Generate theme with AI", "", () => appearance.generate(mood.getText))
    page(
      // One heading for one thing, and every slider says what it changes (aivrelon-137).
      sectionHeader("Colours of the window", "Applied to every window"),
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
      sectionHeader("Liquid Glass", "How much of the colours behind shines through the panels"),
      settingRow("Glass", level(state.glass, "Flat", "Glass", "Liquid Glass")),
      label("Notepad always uses flat panels. Text keeps its contrast at every level.", "muted small wrap"),
      sectionHeader("Code colours", "Apart from the colours of the window"),
      settingRow("Colours", codeColourChoice()),
      codeSample(),
      sectionHeader("App icon", "Shown in the Dock, in Finder and in the window"),
      settingRow("Preview", HBox(iconPreview)),
      settingRow("Icon colour", level(state.iconVivid, "Muted", "Vivid", "Icon colour")),
      settingRow("Icon depth", level(state.iconDepth, "Flat", "Deep", "Icon depth")),
      settingRow("Match theme", linkedCheck(state.iconMatchesTheme, "Use the colours of the current theme")),
      sectionHeader("AI theme", "Validated JSON · contrast checked before applying"),
      mood,
      generate
    )

  private[forge] def codeColourChoice(): ComboBox[String] =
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
  private[forge] def codeSample(): HBox =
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

  private[forge] def constructorPermissions(): ScrollPane =
    val providers = ComboBox[String](choices)
    providers.disableProperty().bind(sendButton.disableProperty())
    providers.setValue(state.provider.get())
    providers.valueProperty().bindBidirectional(state.provider)
    page(
      sectionHeader("AI actions", "Per-project access and remembered approvals"),
      button("Action permissions…", "primary-button", () => access.settings(settingsStage)),
      sectionHeader("Provider", "Local models and installed CLIs"),
      settingRow("Active adapter", providers),
      button("Local AI…", "", () => localSettings(settingsStage)),
      button("Check AI providers", "", () => checkCliVersions()),
      sectionHeader("Read-only context", "Every data type can be disabled"),
      linkedCheck(state.aiCodeAccess, "Active file and selected code"),
      linkedCheck(state.aiDatabaseAccess, "Database table and column names"),
      linkedCheck(state.aiTerminalAccess, "Recent terminal output"),
      linkedCheck(state.aiDebugAccess, "Debugger state and logs"),
      label(
        "Context switches control what aivrelon sends. External providers also have their own settings. Commands run with your user permissions.",
        "muted small wrap"
      )
    )

  /** The look of aivrelon, set on the Appearance page. */
  private[forge] lazy val appearance = Appearance(
    state,
    preferences,
    ui,
    () => active.themes,
    setStatus,
    () => terminalView.requestLayout(),
    () => MacAppMenu.installWhenReady(() => showAbout(), () => openConstructor()),
    () => applyAppearance(),
    Appearance.Ai(
      () => activeAi.nonEmpty,
      () => providerAction(state.provider.get()),
      () => aiSnapshot,
      (what, text) => access.permit(what, text)
    ),
    taskQueue
  )

  /** The download center, whose buttons are on the page below. */
  private[forge] lazy val downloads = Downloads(setStatus, appendTerminal, () => showConsole("Output"), taskQueue)

  private[forge] def constructorDownloads(): ScrollPane =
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
        val directory = chooser.showDialog(root.getScene.getWindow)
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
      sectionHeader("Download center", "SDKs and libraries stay inside your chosen directory"),
      label("Language or SDK", "small"),
      resources,
      label("Installation directory", "small"),
      targetRow,
      HBox(8, install, cancel),
      label(
        "JDK 25/21 · Go · Kotlin · Python via uv · Rust via rustup\nXcode opens Apple's official system installer when required.",
        "muted small wrap"
      ),
      sectionHeader("Maven library", "group:artifact:version · transitive dependencies included"),
      coordinates,
      library,
      label(
        "No system Java or shell PATH is changed. Maven artifacts use an isolated Coursier cache in the selected directory. Progress and exact CLI errors appear in Terminal.",
        "muted small wrap"
      )
    )

  private[forge] def linkedCheck(property: javafx.beans.property.SimpleBooleanProperty, title: String): CheckBox =
    val check = CheckBox(title)
    check.setSelected(property.get())
    check.setOnAction(_ => property.set(check.isSelected))
    check

  private[forge] def moduleRow(title: String, subtitle: String, control: Control, color: String): HBox =
    val icon = squircle(title.take(1), "module-squircle", "module-glyph")
    icon.setStyle("-forge-module-color: " + color)
    val text = VBox(2, label(title, "row-title"), label(subtitle, "muted small"))
    val box = HBox(12, icon, text, spacerHBox(), control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box

  /** A long list shows more of itself: a smaller picture and less space around. */
  private[forge] def compact(row: HBox): Unit =
    row.getStyleClass.add("compact-row")
    row.getChildren.get(0) match
      case icon: StackPane =>
        icon.getChildren.get(0).setScaleX(30.0 / 44)
        icon.getChildren.get(0).setScaleY(30.0 / 44)
        // The shape keeps its size for the layout, so it is taken out of it.
        icon.getChildren.get(0).setManaged(false)
        icon.getChildren.get(0).relocate(-7, -7)
        icon.setPrefSize(30, 30)
        icon.setMinSize(30, 30)
        icon.setMaxSize(30, 30)
      case _ =>

  private[forge] def settingRow(title: String, control: Region): HBox =
    val box = HBox(16, label(title, "row-title"), spacerHBox(), control)
    box.setAlignment(Pos.CENTER_LEFT)
    box.getStyleClass.add("card")
    box
