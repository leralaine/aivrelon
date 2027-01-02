package forge

import javafx.beans.property.{SimpleBooleanProperty, SimpleObjectProperty, SimpleStringProperty}
import java.util.prefs.Preferences
import scala.collection.mutable

final class IdeState:
  val languages: mutable.LinkedHashMap[Language, SimpleBooleanProperty] =
    mutable.LinkedHashMap.from(Language.values.map(l => l -> new SimpleBooleanProperty(true)))
  val databaseEnabled = SimpleBooleanProperty(true)
  val dockerEnabled = SimpleBooleanProperty(true)
  val aiEnabled = SimpleBooleanProperty(true)
  val aiDatabaseAccess = SimpleBooleanProperty(true)
  val aiCodeAccess = SimpleBooleanProperty(true)
  val aiTerminalAccess = SimpleBooleanProperty(true)
  val aiDebugAccess = SimpleBooleanProperty(true)
  val provider = SimpleStringProperty("Kimi")
  val performance = SimpleStringProperty(PerformanceMode.Balanced.title)
  val theme = SimpleStringProperty("System")
  val accent = SimpleStringProperty("Violet")
  val fontSize = SimpleStringProperty("13")
  val glass = javafx.beans.property.SimpleIntegerProperty(75)
  val strength = javafx.beans.property.SimpleIntegerProperty(100)

  /** Of the current theme; every theme keeps its own. */
  val darkness = javafx.beans.property.SimpleIntegerProperty(60)
  val iconVivid = javafx.beans.property.SimpleIntegerProperty(100)
  val iconDepth = javafx.beans.property.SimpleIntegerProperty(0)
  val iconMatchesTheme = SimpleBooleanProperty(true)

  /** The left rail shows the names of its buttons next to their icons. */
  val railNames = SimpleBooleanProperty(false)
  val autoComplete = new SimpleBooleanProperty(true)

  /** Run looks for leaks and lazy loading first. */
  val analyzeBeforeRun = SimpleBooleanProperty(false)

  /** The set of keyboard shortcuts. */
  val keymap = SimpleStringProperty(Keymap.Aivrelon.title)
  val autoImports = SimpleBooleanProperty(true)
  val foldImports = SimpleBooleanProperty(true)

  /** From how many imports of one package a star is written. */
  val starClasses = javafx.beans.property.SimpleIntegerProperty(StarLimits.usual)
  val starStatics = javafx.beans.property.SimpleIntegerProperty(StarLimits.usual)
  val status = SimpleStringProperty("Ready")
  val gitPanel = SimpleBooleanProperty(true)
  val buildPanel = SimpleBooleanProperty(true)

  /** Whether the console is open when aivrelon starts. */
  val consoleAtStart = SimpleBooleanProperty(true)
  val tabs = SimpleObjectProperty[Set[String]](Setup.tabs.toSet)

  /** Kinds of work whose pieces of code are offered. */
  val kits = SimpleObjectProperty[Vector[String]](Vector.empty)
  val tool = SimpleObjectProperty[Option[BuildTool]](None)
  val framework = SimpleObjectProperty[Option[PythonFramework]](None)

  /** The project template that is chosen first. */
  val starter = SimpleObjectProperty[Option[String]](None)
  val presets = SimpleObjectProperty[Vector[String]](Vector.empty)

  private def panels =
    Vector("vcs" -> gitPanel, "database" -> databaseEnabled, "docker" -> dockerEnabled, "build" -> buildPanel)
  def setup: Setup = Setup(
    languages.collect { case (language, on) if on.get() => language }.toSet,
    panels.filter(_._2.get()).map(_._1).toSet,
    tabs.get(),
    consoleAtStart.get(),
    mode,
    kits.get(),
    tool.get(),
    framework.get(),
    starter.get(),
    presets.get()
  )

  /** True while a whole setup is set: what follows each language and panel waits, and `afterSetup` makes the window
    * once. A preset changed twenty settings, and each made the tree and the rail again, until the watchdog said the
    * window did not answer (aivrelon-137).
    */
  private[forge] var settingUp = false
  private[forge] var afterSetup: () => Unit = () => ()
  def setup_=(next: Setup): Unit =
    settingUp = true
    try
      languages.foreach((language, on) => on.set(next.languages(language)))
      panels.foreach((name, on) => on.set(next.panels(name)))
      performance.set(next.mode.title)
      kept(next)
    finally settingUp = false
    afterSetup()

  /** The part that has no setting of its own from earlier versions. */
  def kept(next: Setup): Unit =
    gitPanel.set(next.panels("vcs"))
    buildPanel.set(next.panels("build"))
    tabs.set(next.tabs)
    consoleAtStart.set(next.console)
    kits.set(next.kits)
    tool.set(next.tool)
    framework.set(next.framework)
    starter.set(next.starter)
    presets.set(next.presets)

  def mode: PerformanceMode =
    PerformanceMode.values.find(_.title == performance.get()).getOrElse(PerformanceMode.Balanced)

  def languageEnabled(language: Language): Boolean = languages(language).get()

  /** Reads the settings that are kept; gives the theme the person made, if there is one. */
  def load(preferences: Preferences): Option[ThemeDefinition] =
    Language.values.foreach(language =>
      languages(language).set(Settings.language(language.title)(preferences))
    )
    databaseEnabled.set(Settings.database(preferences))
    dockerEnabled.set(Settings.docker(preferences))
    aiEnabled.set(Settings.ai(preferences))
    aiCodeAccess.set(Settings.aiCode(preferences))
    aiDatabaseAccess.set(Settings.aiDatabase(preferences))
    aiTerminalAccess.set(Settings.aiTerminal(preferences))
    aiDebugAccess.set(Settings.aiDebug(preferences))
    provider.set(if Settings.codexAdapter(preferences) then Settings.provider(preferences)
    else "Codex")
    performance.set(Settings.performance(preferences))
    theme.set(Settings.theme(preferences))
    val custom = ThemeContract.parse(Settings.customTheme(preferences)).toOption
    if theme.get() == "Custom" && custom.isEmpty then theme.set("Graphite")
    if theme.get() == "Luma" then theme.set("aivrelon")
    if !Settings.aivrelonDesign(preferences) &&
      theme.get() != "Custom"
    then theme.set("aivrelon")
    accent.set(Settings.accent(preferences))
    fontSize.set(Settings.fontSize(preferences))
    glass.set(Settings.glass(preferences).max(0).min(100))
    strength.set(Settings.strength(preferences).max(0).min(100))
    iconVivid.set(Settings.iconVivid(preferences).max(0).min(100))
    iconDepth.set(Settings.iconDepth(preferences).max(0).min(100))
    iconMatchesTheme.set(Settings.iconTheme(preferences))
    railNames.set(Settings.railNames(preferences))
    autoComplete.set(Settings.completeAuto(preferences))
    analyzeBeforeRun.set(Settings.analyzeRun(preferences))
    keymap.set(Keymap.of(Settings.keysSet(preferences)).title)
    autoImports.set(Settings.importsAuto(preferences))
    foldImports.set(Settings.importsFold(preferences))
    starClasses.set(Settings.importsStar(preferences).max(1))
    starStatics.set(Settings.importsStarStatic(preferences).max(1))
    // Only somebody who never used aivrelon gets the simple view. Everybody else keeps what they had.
    val fresh =
      Vector("performance", "aivrelonDesign", "lumaDesign", "setup.asked").forall(preferences.get(_, null) == null)
    if fresh then
      setup = Setup.simple
      Seq(
        aiEnabled,
        aiCodeAccess,
        aiDatabaseAccess,
        aiTerminalAccess,
        aiDebugAccess
      ).foreach(_.set(false))
      Settings.setupAsked(preferences) = "no"
    else Setup.read(Settings.setup(preferences)).foreach(kept)
    custom

  /** Keeps the settings, with the theme the person made. */
  def save(preferences: Preferences, custom: Option[ThemeDefinition]): Unit =
    Settings.setup(preferences) = setup.json
    Language.values.foreach(language =>
      Settings.language(language.title)(preferences) = (languageEnabled(language))
    )
    Settings.database(preferences) = databaseEnabled.get()
    Settings.docker(preferences) = dockerEnabled.get()
    Settings.ai(preferences) = aiEnabled.get()
    Settings.aiCode(preferences) = aiCodeAccess.get()
    Settings.aiDatabase(preferences) = aiDatabaseAccess.get()
    Settings.aiTerminal(preferences) = aiTerminalAccess.get()
    Settings.aiDebug(preferences) = aiDebugAccess.get()
    Settings.codexAdapter(preferences) = true
    Settings.provider(preferences) = provider.get()
    Settings.aivrelonDesign(preferences) = true
    Settings.performance(preferences) = performance.get()
    Settings.theme(preferences) = theme.get()
    custom.foreach(made => Settings.customTheme(preferences) = made.serialized)
    Settings.accent(preferences) = accent.get()
    Settings.fontSize(preferences) = fontSize.get()
    Settings.glass(preferences) = glass.get()
    Settings.strength(preferences) = strength.get()
    Settings.iconVivid(preferences) = iconVivid.get()
    Settings.iconDepth(preferences) = iconDepth.get()
    Settings.iconTheme(preferences) = iconMatchesTheme.get()
    Settings.railNames(preferences) = railNames.get()
    Settings.completeAuto(preferences) = autoComplete.get()
    Settings.analyzeRun(preferences) = analyzeBeforeRun.get()
    Settings.keysSet(preferences) = keymap.get()
    Settings.importsAuto(preferences) = autoImports.get()
    Settings.importsFold(preferences) = foldImports.get()
    Settings.importsStar(preferences) = starClasses.get()
    Settings.importsStarStatic(preferences) = starStatics.get()
    preferences.flush()
