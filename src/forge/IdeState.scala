package forge

import javafx.beans.property.{SimpleBooleanProperty, SimpleObjectProperty, SimpleStringProperty}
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
