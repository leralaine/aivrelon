package forge
import scala.annotation.nowarn
import javafx.animation.{KeyFrame, Timeline}
import javafx.application.{Application, Platform}
import javafx.beans.property.ReadOnlyStringWrapper
import javafx.collections.{FXCollections, ObservableList}
import javafx.concurrent.Task
import javafx.event.ActionEvent
import javafx.geometry.{Insets, Orientation, Pos}
import javafx.scene.{Scene, control => jfxc, shape => jfxshape}
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyCodeCombination, KeyCombination, KeyEvent}
import javafx.scene.layout.*
import javafx.scene.shape.SVGPath
import javafx.scene.paint.Color
import javafx.stage.{DirectoryChooser, Modality, Popup, Stage, StageStyle}
import javafx.util.Duration
import org.fxmisc.richtext.CodeArea
import org.fxmisc.richtext.LineNumberFactory
import java.nio.file.{Files, Path, Paths}
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.{CompletableFuture, Executors, TimeUnit}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.concurrent.duration.*
import scala.util.Try
import scala.util.chaining.*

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
    val look = AppIcon.look(Option.when(state.iconMatchesTheme.get())(tokens), light, state.iconVivid.get() / 100.0, state.iconDepth.get() / 100.0)
    if !iconLook.contains(look) then
      val first = iconLook.isEmpty
      iconLook = Some(look)
      appIcon.set(AppIcon.fx(256, look))
      // The window may be closed before the sliders rest: its worker takes nothing any more.
      iconPause.setOnFinished(_ => if !iconWorker.isShutdown then iconWorker.execute(() => Try {
        AppIcon.showInDock(look)
        if PlatformTools.linux && System.getProperty("jpackage.app-path") != null then AppIcon.keepInMenu(look, !first)
        // An untouched app is left as it was installed. After an update the chosen icon is put back.
        AppIcon.bundle.foreach(app =>
          if !first || preferences.getBoolean("icon.kept", false) && !AppIcon.hasCustomIcon(app) then
            if AppIcon.keep(app, look) then preferences.putBoolean("icon.kept", true)
        )
      }))
      iconPause.playFromStart()

  /** The theme that the Darkness slider belongs to now: its name and its original colours. */
  private[forge] var shaded: (String, Palette) = ("", null)
  private[forge] def darknessKey: String = ("darkness." + shaded._1).take(Preferences.MAX_KEY_LENGTH)
  private[forge] def keepDarkness(): Unit = if shaded._2 != null then
    if state.darkness.get() == Shade.original(shaded._2) then preferences.remove(darknessKey) else preferences.putInt(darknessKey, state.darkness.get())
  private[forge] def changeDarkness(by: Int): Unit =
    if shaded._2.flat then setStatus("Contrast stays as it is, to keep text sharp") else state.darkness.set((state.darkness.get() + by).max(0).min(100))

  /** Colours only, cheap enough to run on every slider step. */
  private[forge] def applyTheme(): Unit =
    // The terminal draws itself, so it must be told that the colours changed.
    Platform.runLater(() => terminalView.requestLayout())
    val custom = if state.theme.get() == "Custom" then customTheme else active.themes.find(_.key == state.theme.get()).map(_.theme)
    val name = state.theme.get() match
      case "aivrelon" => if state.mode == PerformanceMode.Full then "Graphite" else "Light"
      case "System" => if systemDark then "Graphite" else "Light"
      case other => other
    val made = custom.map(Theme.custom).getOrElse(Theme.palettes.getOrElse(name,Theme.palettes("Graphite")))
    if shaded._1 != name || shaded._2 != made then
      shaded = (name, made)
      state.darkness.set(preferences.getInt(darknessKey, Shade.original(made)).max(0).min(100))
    val palette = Shade(made, state.darkness.get())
    // A theme with a colour of its own keeps it until another accent is chosen.
    val accent = custom.map(_.accent).getOrElse(made.accent.filter(_ => state.accent.get() == "Violet")
      .getOrElse(Theme.accents.toMap.getOrElse(state.accent.get(),"#9b8afb")))
    val glass = if state.mode == PerformanceMode.Notepad then 0.0 else state.glass.get() / 100.0
    val colours = CodeColours.of(preferences.get("codeColours", ""), palette.light)
    val tokens = Theme.Tokens(palette.copy(syntax = palette.syntax ++ colours),accent,glass,state.strength.get() / 100.0)
    themeTokens = tokens.variables
    refreshIcon(tokens, palette.light)
    val style = tokens.style(state.fontSize.get())
    ui.roots.foreach { target =>
      target.getStyleClass.removeIf(c => c.startsWith("theme-") || c.startsWith("performance-") || c == "prism")
      if palette.prism then target.getStyleClass.add("prism")
      target.getStyleClass.addAll(if palette.light then "theme-light" else "theme-dark",
        "performance-" + state.mode.title.toLowerCase.replace(" ", "-"))
      target.setStyle(style)
    }

  private[forge] def updateMetrics(): Unit =
    metricsLabel.setText(s"RUNTIME\nJDK ${System.getProperty("java.version")} · Scala 3 · JavaFX\n\n${memoryHistory.summary}\n\nPROFILE\n${state.mode.title}\n${state.mode.subtitle}\n\nMODULES\nLanguages: ${state.languages.count(_._2.get())}/${Language.values.length}\nDatabase: ${state.databaseEnabled.get()}\nDocker: ${state.dockerEnabled.get()}\nAI: ${state.aiEnabled.get()}\n\nEDITOR\nSyntax highlighting: ${state.mode != PerformanceMode.Notepad}\nDiagnostics: ${state.mode != PerformanceMode.Notepad}\nPrediction: ${state.mode != PerformanceMode.Notepad}")

  private[forge] def loadPreferences(): Unit =
    Language.values.foreach(language => state.languages(language).set(preferences.getBoolean("lang." + language.title, true)))
    state.databaseEnabled.set(preferences.getBoolean("database", true))
    state.dockerEnabled.set(preferences.getBoolean("docker", true))
    state.aiEnabled.set(preferences.getBoolean("ai", true))
    state.aiCodeAccess.set(preferences.getBoolean("ai.code", true))
    state.aiDatabaseAccess.set(preferences.getBoolean("ai.database", true))
    state.aiTerminalAccess.set(preferences.getBoolean("ai.terminal", true))
    state.aiDebugAccess.set(preferences.getBoolean("ai.debug", true))
    state.provider.set(if preferences.getBoolean("codexAdapter", false) then preferences.get("provider", "Codex") else "Codex")
    state.performance.set(preferences.get("performance", PerformanceMode.Balanced.title))
    state.theme.set(preferences.get("theme", "System"))
    customTheme = ThemeContract.parse(preferences.get("customTheme", "")).toOption
    if state.theme.get() == "Custom" && customTheme.isEmpty then state.theme.set("Graphite")
    if state.theme.get() == "Luma" then state.theme.set("aivrelon")
    if !preferences.getBoolean("aivrelonDesign", preferences.getBoolean("lumaDesign", false)) && state.theme.get() != "Custom" then state.theme.set("aivrelon")
    state.accent.set(preferences.get("accent", "Violet"))
    state.fontSize.set(preferences.get("fontSize", "13"))
    state.glass.set(preferences.getInt("glass", 75).max(0).min(100))
    state.strength.set(preferences.getInt("strength", 100).max(0).min(100))
    state.iconVivid.set(preferences.getInt("icon.vivid", 100).max(0).min(100))
    state.iconDepth.set(preferences.getInt("icon.depth", 0).max(0).min(100))
    state.iconMatchesTheme.set(preferences.getBoolean("icon.theme", true))
    state.autoComplete.set(preferences.getBoolean("complete.auto", true))
    state.analyzeBeforeRun.set(preferences.getBoolean("analyze.run", false))
    state.keymap.set(Keymap.of(preferences.get("keys.set", "")).title)
    state.autoImports.set(preferences.getBoolean("imports.auto", true))
    state.foldImports.set(preferences.getBoolean("imports.fold", true))
    state.starClasses.set(preferences.getInt("imports.star", StarLimits.usual).max(1))
    state.starStatics.set(preferences.getInt("imports.star.static", StarLimits.usual).max(1))
    // Only somebody who never used aivrelon gets the simple view. Everybody else keeps what they had.
    val fresh = Vector("performance", "aivrelonDesign", "lumaDesign", "setup.asked").forall(preferences.get(_, null) == null)
    if fresh then
      state.setup = Setup.simple
      Seq(state.aiEnabled, state.aiCodeAccess, state.aiDatabaseAccess, state.aiTerminalAccess, state.aiDebugAccess).foreach(_.set(false))
      preferences.put("setup.asked", "no")
    else Setup.read(preferences.get("setup", "")).foreach(state.kept)
    state.languages.values.foreach(_.addListener((_, _, _) => { refreshFileTree(); updateRelated() }))
    Seq(state.gitPanel, state.buildPanel).foreach(_.addListener((_, _, _) => refreshNavigation()))
    state.tabs.addListener((_, _, _) =>
      calledTabs = Set.empty
      refreshTabs())
    state.consoleAtStart.addListener((_, _, now) => bottomTabs.setVisible(now))
    state.tool.addListener((_, _, now) => now.foreach(buildToolCombo.setValue))
    state.framework.addListener((_, _, now) => now.foreach(pythonFrameworkCombo.setValue))
    Seq(state.databaseEnabled, state.dockerEnabled, state.aiEnabled).foreach(_.addListener((_, _, _) =>
      refreshNavigation()
      refreshAiVisibility()
      updateMetrics()
    ))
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
      applyTheme())
    state.iconVivid.addListener((_, _, _) => applyTheme())
    state.iconDepth.addListener((_, _, _) => applyTheme())
    state.iconMatchesTheme.addListener((_, _, _) => applyTheme())

  private[forge] def savePreferences(): Unit =
    preferences.put("setup", state.setup.json)
    Language.values.foreach(language => preferences.putBoolean("lang." + language.title, state.languageEnabled(language)))
    preferences.putBoolean("database", state.databaseEnabled.get())
    preferences.putBoolean("docker", state.dockerEnabled.get())
    preferences.putBoolean("ai", state.aiEnabled.get())
    preferences.putBoolean("ai.code", state.aiCodeAccess.get())
    preferences.putBoolean("ai.database", state.aiDatabaseAccess.get())
    preferences.putBoolean("ai.terminal", state.aiTerminalAccess.get())
    preferences.putBoolean("ai.debug", state.aiDebugAccess.get())
    preferences.putBoolean("codexAdapter", true)
    preferences.put("provider", state.provider.get())
    preferences.putBoolean("aivrelonDesign", true)
    preferences.put("performance", state.performance.get())
    preferences.put("theme", state.theme.get())
    customTheme.foreach(theme => preferences.put("customTheme", theme.serialized))
    preferences.put("accent", state.accent.get())
    preferences.put("fontSize", state.fontSize.get())
    preferences.putInt("glass", state.glass.get())
    preferences.putInt("strength", state.strength.get())
    preferences.putInt("icon.vivid", state.iconVivid.get())
    preferences.putInt("icon.depth", state.iconDepth.get())
    preferences.putBoolean("icon.theme", state.iconMatchesTheme.get())
    preferences.putBoolean("complete.auto", state.autoComplete.get())
    preferences.putBoolean("analyze.run", state.analyzeBeforeRun.get())
    preferences.put("keys.set", state.keymap.get())
    preferences.putBoolean("imports.auto", state.autoImports.get())
    preferences.putBoolean("imports.fold", state.foldImports.get())
    preferences.putInt("imports.star", state.starClasses.get())
    preferences.putInt("imports.star.static", state.starStatics.get())
    preferences.flush()
