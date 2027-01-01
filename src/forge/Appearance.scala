package forge
import javafx.application.Platform
import javafx.beans.property.SimpleObjectProperty
import javafx.scene.image.Image
import java.util.prefs.Preferences
import scala.util.Try

/** The look of aivrelon: the colours of the theme on every window, the Darkness of each theme, the icon that follows
  * the theme, and a theme that an AI makes. A component of the main window: it knows only what it is given.
  *
  * @param state
  *   the chosen theme, accent, font size, glass, strength, darkness and icon settings
  * @param preferences
  *   where the Darkness of every theme and the kept icon are remembered
  * @param ui
  *   the open windows, which all get the colours
  * @param themes
  *   the themes of switched-on plugins
  * @param status
  *   writes a line into the window's status
  * @param repaint
  *   tells what draws itself (the terminal) that the colours changed
  * @param menu
  *   puts the application menu of macOS in place once the icon is first shown
  * @param relayout
  *   lays the window out again after an AI made a theme
  * @param ai
  *   who makes a theme, and whether the person lets it apply what it made
  * @param tasks
  *   the window's task list, where the AI request can be seen and stopped
  */
private[forge] final class Appearance(
  state: IdeState,
  preferences: Preferences,
  ui: Ui,
  themes: () => Vector[ActiveTheme],
  status: String => Unit,
  repaint: () => Unit,
  menu: () => Unit,
  relayout: () => Unit,
  ai: Appearance.Ai,
  tasks: TaskQueue
):
  /** The icon of aivrelon, shown by the window, the rail, the settings and About. */
  val icon: SimpleObjectProperty[Image] = SimpleObjectProperty[Image]()

  /** Whether the system is dark; the theme "System" follows it. Owned by the window's thread. */
  var systemDark = false

  /** The theme the person or an AI made, when "Custom" is chosen. */
  var custom: Option[ThemeDefinition] = None

  /** The colours as CSS variables, for popups that are not in a window of `ui`. */
  def tokens: String = variables

  private var variables = ""
  private var iconLook: Option[AppIcon.Look] = None
  private val iconPause = javafx.animation.PauseTransition(javafx.util.Duration.millis(400))
  private val iconWorker = Threads.single("app-icon")
  private var generation: Option[AiRequest] = None

  /** The theme that the Darkness slider belongs to now: its name and its original colours. */
  private var shaded: (String, Palette) = ("", null)
  private def darkness(made: Palette): Setting[Int] = Settings.darkness(shaded._1, Shade.original(made))

  /** The Darkness the current theme was made with. */
  def originalDarkness: Int = Shade.original(shaded._2)

  /** Follows the settings of the look: every change is drawn at once, and the Darkness is kept for its theme. */
  def listen(): Unit =
    Seq(state.accent, state.fontSize).foreach(_.addListener((_, _, _) => apply()))
    Seq(state.glass, state.strength, state.iconVivid, state.iconDepth).foreach(_.addListener((_, _, _) => apply()))
    state.iconMatchesTheme.addListener((_, _, _) => apply())
    state.darkness.addListener((_, _, _) =>
      keepDarkness()
      apply()
    )

  private def keepDarkness(): Unit = if shaded._2 != null then
    if state.darkness.get() == Shade.original(shaded._2) then darkness(shaded._2).remove(preferences)
    else darkness(shaded._2)(preferences) = state.darkness.get()

  /** Lighter or darker by `by` steps of the Darkness slider. */
  def changeDarkness(by: Int): Unit =
    if shaded._2.flat then status("Contrast stays as it is, to keep text sharp")
    else state.darkness.set((state.darkness.get() + by).max(0).min(100))

  /** Colours only, cheap enough to run on every slider step. */
  def apply(): Unit =
    // The terminal draws itself, so it must be told that the colours changed.
    Platform.runLater(() => repaint())
    val chosen =
      if state.theme.get() == "Custom" then custom else themes().find(_.key == state.theme.get()).map(_.theme)
    val name = state.theme.get() match
      case "aivrelon" => if state.mode == PerformanceMode.Full then "Graphite" else "Light"
      case "System"   => if systemDark then "Graphite" else "Light"
      case other      => other
    val made = chosen.map(Theme.custom).getOrElse(Theme.palettes.getOrElse(name, Theme.palettes("Graphite")))
    if shaded._1 != name || shaded._2 != made then
      shaded = (name, made)
      state.darkness.set(darkness(made)(preferences).max(0).min(100))
    val palette = Shade(made, state.darkness.get())
    // A theme with a colour of its own keeps it until another accent is chosen.
    val accent = chosen.map(_.accent).getOrElse(made.accent.filter(_ => state.accent.get() == "Violet")
      .getOrElse(Theme.accents.toMap.getOrElse(state.accent.get(), "#9b8afb")))
    val glass = if state.mode == PerformanceMode.Notepad then 0.0 else state.glass.get() / 100.0
    val colours = CodeColours.of(Settings.codeColours(preferences), palette.light)
    val tokens =
      Theme.Tokens(palette.copy(syntax = palette.syntax ++ colours), accent, glass, state.strength.get() / 100.0)
    variables = tokens.variables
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

  /** The preview follows at once, the Dock and the bundle when the sliders rest. */
  private def refreshIcon(tokens: Theme.Tokens, light: Boolean): Unit =
    val look = AppIcon.look(
      Option.when(state.iconMatchesTheme.get())(tokens),
      light,
      state.iconVivid.get() / 100.0,
      state.iconDepth.get() / 100.0
    )
    if !iconLook.contains(look) then
      val first = iconLook.isEmpty
      iconLook = Some(look)
      icon.set(AppIcon.fx(256, look))
      // The window may be closed before the sliders rest: its worker takes nothing any more.
      iconPause.setOnFinished(_ =>
        if !iconWorker.isShutdown then
          iconWorker.execute(() =>
            Try {
              AppIcon.showInDock(look)
              if first then Platform.runLater(() => menu())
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

  /** Whether an AI makes a theme now. */
  def generating: Boolean = generation.nonEmpty

  /** Asks the chosen AI for a theme that fits `mood`, checks it and applies it if the person allows. */
  def generate(mood: String): Unit =
    if mood == null || mood.trim.isEmpty then
      status("Describe the desired theme first")
      return
    if generation.nonEmpty || ai.busy() then
      status("Another AI request is already running")
      return
    val snapshot = ai.snapshot()
    ai.provider() match
      case None               => status("Choose an available AI provider")
      case Some(requestModel) =>
        status("Generating a validated theme…")
        try
          val execution =
            tasks.track("Theme · " + mood.take(40), "ai", requestModel(ThemeContract.generatorPrompt(mood)))
          generation = Some(execution)
          execution.result.whenComplete((result, error) =>
            Platform.runLater(() =>
              generation = None
              if error != null then status(error.getMessage)
              else if result.exitCode != 0 then status(result.combinedOutput)
              else
                ThemeContract.parse(result.stdout) match
                  case Left(reason) => status("Theme rejected: " + reason)
                  case Right(theme)
                      if snapshot != ai.snapshot() ||
                        !ai.permit("Apply theme " + theme.serialized, theme.serialized) =>
                    status("Theme not applied. Review AI permissions.")
                  case Right(theme) =>
                    custom = Some(theme)
                    state.theme.set("Custom")
                    relayout()
                    status("Applied AI theme: " + theme.name)
            )
          )
        catch case error: Exception => status(error.getMessage)

  /** Stops the AI request and the icon's worker when the window closes. */
  def close(): Unit =
    iconWorker.shutdown()
    generation.foreach(_.cancel())
    generation = None

private[forge] object Appearance:
  /** What making a theme needs of the assistant: whether it is busy, who answers, what it may do now (a request whose
    * permissions changed meanwhile is not applied), and the person's yes.
    */
  final case class Ai(
    busy: () => Boolean,
    provider: () => Option[AiProvider],
    snapshot: () => Any,
    permit: (String, String) => Boolean
  )
