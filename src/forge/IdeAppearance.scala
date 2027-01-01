package forge
import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import scala.util.Try

/** Themes, preferences that are kept and the look of the window. A part of the main window. */
private[forge] trait IdeAppearance:
  app: ForgeIde =>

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

  private[forge] def applyAppearance(): Unit =
    val full = state.mode == PerformanceMode.Full
    val footer = root.getBottom.asInstanceOf[VBox]
    if full && !footer.getChildren.contains(docks.console) then
      workspace.setBottom(null)
      footer.getChildren.add(0, docks.console)
    else if !full && workspace.getBottom == null then
      footer.getChildren.remove(docks.console)
      workspace.setBottom(docks.console)
    diagnosticSummary.setManaged(full)
    diagnosticSummary.setVisible(full)
    related.setManaged(full)
    related.setVisible(related.isManaged)
    generation += 1
    applyTheme()
    updateMetrics()
    refreshAiVisibility()
    refreshNavigation()
    if codeArea != null then
      scheduleHighlight()
      scheduleDiagnostics()

  /** The preview follows at once, the Dock and the bundle when the sliders rest. */
  private[forge] def refreshIcon(tokens: Theme.Tokens, light: Boolean): Unit =
    val look = AppIcon.look(
      Option.when(state.iconMatchesTheme.get())(tokens),
      light,
      state.iconVivid.get() / 100.0,
      state.iconDepth.get() / 100.0
    )
    if !iconLook.contains(look) then
      val first = iconLook.isEmpty
      iconLook = Some(look)
      appIcon.set(AppIcon.fx(256, look))
      // The window may be closed before the sliders rest: its worker takes nothing any more.
      iconPause.setOnFinished(_ =>
        if !iconWorker.isShutdown then
          iconWorker.execute(() =>
            Try {
              AppIcon.showInDock(look)
              if first then
                Platform.runLater(() => MacAppMenu.installWhenReady(() => showAbout(), () => openConstructor()))
              if PlatformTools.linux && System.getProperty("jpackage.app-path") != null then
                AppIcon.keepInMenu(look, !first)
              // An untouched app is left as it was installed. After an update the chosen icon is put back.
              AppIcon.bundle.foreach(app =>
                if !first || Settings.iconKept(preferences) && !AppIcon.hasCustomIcon(app) then
                  if AppIcon.keep(app, look) then Settings.iconKept(preferences) = true
              )
            }
          )
      )
      iconPause.playFromStart()

  /** The theme that the Darkness slider belongs to now: its name and its original colours. */
  private[forge] var shaded: (String, Palette) = ("", null)
  private def darkness(made: Palette): Setting[Int] = Settings.darkness(shaded._1, Shade.original(made))
  private[forge] def keepDarkness(): Unit = if shaded._2 != null then
    if state.darkness.get() == Shade.original(shaded._2) then darkness(shaded._2).remove(preferences)
    else darkness(shaded._2)(preferences) = state.darkness.get()
  private[forge] def changeDarkness(by: Int): Unit =
    if shaded._2.flat then setStatus("Contrast stays as it is, to keep text sharp")
    else state.darkness.set((state.darkness.get() + by).max(0).min(100))

  /** Colours only, cheap enough to run on every slider step. */
  private[forge] def applyTheme(): Unit =
    // The terminal draws itself, so it must be told that the colours changed.
    Platform.runLater(() => terminalView.requestLayout())
    val custom =
      if state.theme.get() == "Custom" then customTheme else active.themes.find(_.key == state.theme.get()).map(_.theme)
    val name = state.theme.get() match
      case "aivrelon" => if state.mode == PerformanceMode.Full then "Graphite" else "Light"
      case "System"   => if systemDark then "Graphite" else "Light"
      case other      => other
    val made = custom.map(Theme.custom).getOrElse(Theme.palettes.getOrElse(name, Theme.palettes("Graphite")))
    if shaded._1 != name || shaded._2 != made then
      shaded = (name, made)
      state.darkness.set(darkness(made)(preferences).max(0).min(100))
    val palette = Shade(made, state.darkness.get())
    // A theme with a colour of its own keeps it until another accent is chosen.
    val accent = custom.map(_.accent).getOrElse(made.accent.filter(_ => state.accent.get() == "Violet")
      .getOrElse(Theme.accents.toMap.getOrElse(state.accent.get(), "#9b8afb")))
    val glass = if state.mode == PerformanceMode.Notepad then 0.0 else state.glass.get() / 100.0
    val colours = CodeColours.of(Settings.codeColours(preferences), palette.light)
    val tokens =
      Theme.Tokens(palette.copy(syntax = palette.syntax ++ colours), accent, glass, state.strength.get() / 100.0)
    themeTokens = tokens.variables
    refreshIcon(tokens, palette.light)
    val style = tokens.style(state.fontSize.get())
    ui.roots.foreach { target =>
      target.getStyleClass.removeIf(c => c.startsWith("theme-") || c.startsWith("performance-") || c == "prism")
      if palette.prism then target.getStyleClass.add("prism")
      target.getStyleClass.addAll(
        if palette.light then "theme-light" else "theme-dark",
        "performance-" + state.mode.title.toLowerCase.replace(" ", "-")
      )
      target.setStyle(style)
    }

  private[forge] def updateMetrics(): Unit =
    metricsLabel.setText(
      s"RUNTIME\nJDK ${System.getProperty("java.version")} · Scala 3 · JavaFX\n\n${memoryHistory.summary}\n\nPROFILE\n${state.mode.title}\n${state.mode.subtitle}\n\nMODULES\nLanguages: ${state.languages.count(_._2.get())}/${Language.values.length}\nDatabase: ${state.databaseEnabled.get()}\nDocker: ${state.dockerEnabled.get()}\nAI: ${state.aiEnabled.get()}\n\nEDITOR\nSyntax highlighting: ${state.mode !=
          PerformanceMode.Notepad}\nDiagnostics: ${state.mode != PerformanceMode.Notepad}\nPrediction: ${state.mode !=
          PerformanceMode.Notepad}"
    )

  private[forge] def loadPreferences(): Unit =
    Language.values.foreach(language =>
      state.languages(language).set(Settings.language(language.title)(preferences))
    )
    state.databaseEnabled.set(Settings.database(preferences))
    state.dockerEnabled.set(Settings.docker(preferences))
    state.aiEnabled.set(Settings.ai(preferences))
    state.aiCodeAccess.set(Settings.aiCode(preferences))
    state.aiDatabaseAccess.set(Settings.aiDatabase(preferences))
    state.aiTerminalAccess.set(Settings.aiTerminal(preferences))
    state.aiDebugAccess.set(Settings.aiDebug(preferences))
    state.provider.set(if Settings.codexAdapter(preferences) then Settings.provider(preferences)
    else "Codex")
    state.performance.set(Settings.performance(preferences))
    state.theme.set(Settings.theme(preferences))
    customTheme = ThemeContract.parse(Settings.customTheme(preferences)).toOption
    if state.theme.get() == "Custom" && customTheme.isEmpty then state.theme.set("Graphite")
    if state.theme.get() == "Luma" then state.theme.set("aivrelon")
    if !Settings.aivrelonDesign(preferences) &&
      state.theme.get() != "Custom"
    then state.theme.set("aivrelon")
    state.accent.set(Settings.accent(preferences))
    state.fontSize.set(Settings.fontSize(preferences))
    state.glass.set(Settings.glass(preferences).max(0).min(100))
    state.strength.set(Settings.strength(preferences).max(0).min(100))
    state.iconVivid.set(Settings.iconVivid(preferences).max(0).min(100))
    state.iconDepth.set(Settings.iconDepth(preferences).max(0).min(100))
    state.iconMatchesTheme.set(Settings.iconTheme(preferences))
    state.autoComplete.set(Settings.completeAuto(preferences))
    state.analyzeBeforeRun.set(Settings.analyzeRun(preferences))
    state.keymap.set(Keymap.of(Settings.keysSet(preferences)).title)
    state.autoImports.set(Settings.importsAuto(preferences))
    state.foldImports.set(Settings.importsFold(preferences))
    state.starClasses.set(Settings.importsStar(preferences).max(1))
    state.starStatics.set(Settings.importsStarStatic(preferences).max(1))
    // Only somebody who never used aivrelon gets the simple view. Everybody else keeps what they had.
    val fresh =
      Vector("performance", "aivrelonDesign", "lumaDesign", "setup.asked").forall(preferences.get(_, null) == null)
    if fresh then
      state.setup = Setup.simple
      Seq(
        state.aiEnabled,
        state.aiCodeAccess,
        state.aiDatabaseAccess,
        state.aiTerminalAccess,
        state.aiDebugAccess
      ).foreach(_.set(false))
      Settings.setupAsked(preferences) = "no"
    else Setup.read(Settings.setup(preferences)).foreach(state.kept)
    state.languages.values.foreach(_.addListener((_, _, _) =>
      if !state.settingUp then { refreshFileTree(); updateRelated() }
    ))
    Seq(
      state.gitPanel,
      state.buildPanel
    ).foreach(_.addListener((_, _, _) => if !state.settingUp then refreshNavigation()))
    state.tabs.addListener((_, _, _) =>
      calledTabs = Set.empty
      refreshTabs()
    )
    state.consoleAtStart.addListener((_, _, now) => bottomTabs.setVisible(now))
    // The setup's tool counts only where the project does not tell its own.
    state.tool.addListener((_, _, _) => showProjectTool())
    watchChosenTool()
    state.framework.addListener((_, _, now) => now.foreach(pythonFrameworkCombo.setValue))
    def panelsChanged(): Unit =
      refreshNavigation()
      refreshAiVisibility()
      updateMetrics()
    Seq(state.databaseEnabled, state.dockerEnabled, state.aiEnabled).foreach(_.addListener((_, _, _) =>
      if !state.settingUp then panelsChanged()
    ))
    state.afterSetup = () =>
      refreshFileTree()
      updateRelated()
      panelsChanged()
    state.performance.addListener((_, _, _) =>
      syncScripts()
      applyAppearance()
    )
    state.theme.addListener((_, _, _) => applyAppearance())
    CliLocator.chosen = chosenAi
    state.keymap.addListener((_, _, _) => showPlugins(installedPlugins))
    state.accent.addListener((_, _, _) => applyTheme())
    state.fontSize.addListener((_, _, _) => applyTheme())
    state.glass.addListener((_, _, _) => applyTheme())
    state.fontSize.addListener((_, _, size) => terminalView.resizeText(size.toDouble - 1))
    state.strength.addListener((_, _, _) => applyTheme())
    state.darkness.addListener((_, _, _) =>
      keepDarkness()
      applyTheme()
    )
    state.iconVivid.addListener((_, _, _) => applyTheme())
    state.iconDepth.addListener((_, _, _) => applyTheme())
    state.iconMatchesTheme.addListener((_, _, _) => applyTheme())

  private[forge] def savePreferences(): Unit =
    Settings.setup(preferences) = state.setup.json
    Language.values.foreach(language =>
      Settings.language(language.title)(preferences) = (state.languageEnabled(language))
    )
    Settings.database(preferences) = state.databaseEnabled.get()
    Settings.docker(preferences) = state.dockerEnabled.get()
    Settings.ai(preferences) = state.aiEnabled.get()
    Settings.aiCode(preferences) = state.aiCodeAccess.get()
    Settings.aiDatabase(preferences) = state.aiDatabaseAccess.get()
    Settings.aiTerminal(preferences) = state.aiTerminalAccess.get()
    Settings.aiDebug(preferences) = state.aiDebugAccess.get()
    Settings.codexAdapter(preferences) = true
    Settings.provider(preferences) = state.provider.get()
    Settings.aivrelonDesign(preferences) = true
    Settings.performance(preferences) = state.performance.get()
    Settings.theme(preferences) = state.theme.get()
    customTheme.foreach(theme => Settings.customTheme(preferences) = theme.serialized)
    Settings.accent(preferences) = state.accent.get()
    Settings.fontSize(preferences) = state.fontSize.get()
    Settings.glass(preferences) = state.glass.get()
    Settings.strength(preferences) = state.strength.get()
    Settings.iconVivid(preferences) = state.iconVivid.get()
    Settings.iconDepth(preferences) = state.iconDepth.get()
    Settings.iconTheme(preferences) = state.iconMatchesTheme.get()
    Settings.completeAuto(preferences) = state.autoComplete.get()
    Settings.analyzeRun(preferences) = state.analyzeBeforeRun.get()
    Settings.keysSet(preferences) = state.keymap.get()
    Settings.importsAuto(preferences) = state.autoImports.get()
    Settings.importsFold(preferences) = state.foldImports.get()
    Settings.importsStar(preferences) = state.starClasses.get()
    Settings.importsStarStatic(preferences) = state.starStatics.get()
    preferences.flush()

  /** The AI request that makes a theme now; owned by the window's thread. */
  private[forge] var themeGeneration: Option[AiRequest] = None

  private[forge] def generateTheme(mood: String): Unit =
    if mood == null || mood.trim.isEmpty then
      setStatus("Describe the desired theme first")
      return
    if themeGeneration.nonEmpty || activeAi.nonEmpty then
      setStatus("Another AI request is already running")
      return
    val snapshot = aiSnapshot
    providerAction(state.provider.get()) match
      case None               => setStatus("Choose an available AI provider")
      case Some(requestModel) =>
        setStatus("Generating a validated theme…")
        try
          val execution =
            taskQueue.track("Theme · " + mood.take(40), "ai", requestModel(ThemeContract.generatorPrompt(mood)))
          themeGeneration = Some(execution)
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              themeGeneration = None
              if error != null then setStatus(error.getMessage)
              else if result.exitCode != 0 then setStatus(result.combinedOutput)
              else
                ThemeContract.parse(result.stdout) match
                  case Left(reason) => setStatus("Theme rejected: " + reason)
                  case Right(theme)
                      if snapshot != aiSnapshot ||
                        !access.permit("Apply theme " + theme.serialized, theme.serialized) =>
                    setStatus("Theme not applied. Review AI permissions.")
                  case Right(theme) =>
                    customTheme = Some(theme)
                    state.theme.set("Custom")
                    applyAppearance()
                    setStatus("Applied AI theme: " + theme.name)
            )
          )
        catch case error: Exception => setStatus(error.getMessage)
