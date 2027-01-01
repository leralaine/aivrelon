package forge
import javafx.scene.control.*
import javafx.scene.layout.*
import scala.collection.mutable

/** Where the window holds the components of its settings: the look, the download center and the pages. */
private[forge] trait IdeSettings:
  app: ForgeIde =>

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

  /** The pages of the settings, shown by the settings window and the first start. */
  private[forge] lazy val settings = SettingsPages(
    state,
    preferences,
    appearance,
    downloads,
    updates,
    ui,
    setStatus,
    () => active.themes,
    nodes => page(nodes*),
    numberField,
    () => root.getScene.getWindow,
    () => project.flatMap(_.paths.get(currentFile)).map(_ -> currentFile.language),
    () => inspections,
    () => showProblems(),
    SettingsPages.Ai(
      choices,
      sendButton.disableProperty(),
      () => access.settings(settingsStage),
      () => localSettings(settingsStage),
      () => checkCliVersions()
    )
  )

  private[forge] lazy val inspectionProfiles = mutable.Map.empty[String, Inspections.Profile]
  private[forge] def inspections: Inspections.Profile =
    val key = project.fold("none")(open => Integer.toHexString(open.root.toString.hashCode))
    inspectionProfiles.getOrElseUpdate(key, Inspections.Profile(preferences.node("inspections").node(key)))

  private[forge] def showInspections(chosen: Option[String] = None): Unit = settings.showInspections(chosen)

  // The first start (`IdeSetup`) builds its pages with these names. They go when the R2+R8 branches, which change
  // `IdeSetup`, have merged.
  private[forge] def constructorEditor(): ScrollPane = settings.editor()
  private[forge] def constructorPerformance(): ScrollPane = settings.performance()
  private[forge] def constructorUpdates(): ScrollPane = settings.updatesPage()
  private[forge] def constructorAppearance(): ScrollPane = settings.appearancePage()
  private[forge] def constructorPermissions(): ScrollPane = settings.aiPage()
  private[forge] def constructorDownloads(): ScrollPane = settings.downloadsPage()
  private[forge] def themeChoice(): ComboBox[String] = settings.themeChoice()
  private[forge] def accentChoice(): ComboBox[String] = settings.accentChoice()
  private[forge] def sizeChoice(): Slider = settings.sizeChoice()
  private[forge] def level(
    property: javafx.beans.property.SimpleIntegerProperty,
    from: String,
    to: String,
    name: String
  ): HBox = settings.level(property, from, to, name)
  private[forge] def linkedCheck(property: javafx.beans.property.SimpleBooleanProperty, title: String): CheckBox =
    SettingsPages.linkedCheck(property, title)
