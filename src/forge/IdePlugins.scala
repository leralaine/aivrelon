package forge
import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.KeyCombination
import javafx.scene.layout.*
import javafx.stage.Stage
import org.fxmisc.richtext.CodeArea
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.CompletableFuture
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Plugins: what they add and what they may do. A part of the main window. */
private[forge] trait IdePlugins:
  app: ForgeIde =>

  private[forge] lazy val pluginStore = PluginStore(PluginStore.defaultRoot, preferences)
  private[forge] lazy val plugins = PluginPage(
    ui,
    pluginStore,
    setStatus,
    showPlugins,
    id => scripts.trouble(id).orElse(modules.trouble(id)),
    id =>
      val found = CompletableFuture[Vector[PluginScript]]()
      Platform.runLater(() =>
        modules.stop(id)
        found.complete(scripts.release(id))
      )
      if !PluginScript.stopNow(found.get()) then
        throw IllegalStateException(
          "The script of the plugin does not end. Close aivrelon, start it again and try once more."
        )
    ,
    () =>
      Option.when(careful && installedPlugins.exists(resting))(() =>
        careful = false
        syncScripts()
      )
  )
  private[forge] def resting(plugin: InstalledPlugin): Boolean = plugin.state == PluginState.On &&
    plugin.manifest.exists(_.level == PluginLevel.FullAccess)
  private[forge] lazy val scripts: PluginScripts =
    PluginScripts(pluginHost, work => Platform.runLater(work), barred = pluginStore.barred(_))
  private[forge] val panelPrefix = "plugin-panel:"
  private[forge] def panelKey(id: String): String = panelPrefix + id
  private[forge] def panelView(id: String): PluginPanelView = panelViews.getOrElseUpdate(
    id,
    PluginPanelView((control, value, values) => scripts.panelUsed(id, control, value, values))
  )

  /** Scripts rest in the Notepad profile. */
  private[forge] def syncScripts(): Unit =
    scripts.sync(installedPlugins, state.mode != PerformanceMode.Notepad)
    modules.sync(installedPlugins, state.mode != PerformanceMode.Notepad && !careful)

  private[forge] def panelNode(key: String): Option[javafx.scene.Node] = modulePanels.get(key).map(_._4)
    .orElse(Option(key.stripPrefix(panelPrefix)).filter(id => scripts.panel(id).nonEmpty).map(panelView(_).node))
  private[forge] def pluginEvent(kind: String, except: Option[String] = None): Unit =
    scripts.notify(kind, except)
    modules.notify(kind, moduleState, except)
  private[forge] def pluginWants(kind: String): Boolean = scripts.wants(kind) || modules.wants(kind)

  private[forge] case class ModuleState(
    file: String,
    language: String,
    text: String,
    selection: String,
    line: Int,
    project: Path
  ) extends aivrelon.plugin.EditorState
  private[forge] def moduleState: ModuleState =
    val now = pluginHost.editor
    ModuleState(now.file.getOrElse(""), now.language, now.text, now.selection, now.line, now.project.orNull)

  private[forge] lazy val modules: PluginModules = PluginModules(
    new ModuleHost:
      def context(life: PluginLifetime): aivrelon.plugin.PluginContext = ModuleContext(life)
      def starting(): Unit =
        startGuard.begin()
        startPause.playFromStart()
      def stumbled(plugin: PluginManifest, reason: String): Unit =
        pluginHost.log(plugin, reason)
        pluginHost.message(plugin, reason.linesIterator.nextOption().getOrElse("") + " · see Logs")
      def gaveUp(plugin: PluginManifest, reason: String): Unit = pluginHost.gaveUp(plugin, reason)
      override def blocked(plugin: PluginManifest, reason: String): Unit = pluginHost.blocked(plugin, reason)
      override def onWindow(work: => Unit): Unit =
        if Platform.isFxApplicationThread then work else Platform.runLater(() => work)
      override def slow(plugin: PluginManifest, millis: Long): Unit =
        val words = s"held the window for ${(millis + 500) / 1000} s"
        appendLog("PLUGIN", plugin.name + " · " + words)
        setStatus(plugin.name + " " + words)
      // Not on the thread of the window, which the plugin holds: only the preferences are touched.
      override def hung(plugin: PluginManifest, still: Boolean): Unit =
        if still then Settings.hungPlugin(preferences) = plugin.id else Settings.hungPlugin.remove(preferences)
        Problems.ignore("Settings are written again with the next change")(preferences.flush())
    ,
    pluginStore.barred(_)
  )

  /** What a plugin with full access gets. Every method does its work on the thread of the window: a plugin on its own
    * thread waits for it there, and the window never waits for the plugin.
    */
  private[forge] final class ModuleContext(life: PluginLifetime) extends aivrelon.plugin.PluginContext:
    private val plugin = life.plugin
    private def key(id: String) = panelKey(plugin.id) + "/" + id
    private def done[A](result: Either[String, A]): A =
      result.fold(reason => throw IllegalStateException(reason), identity)
    private def fx[A](work: => A): A =
      if Platform.isFxApplicationThread then work
      else
        val result = CompletableFuture[A]()
        Platform.runLater(() =>
          try result.complete(work)
          catch case scala.util.control.NonFatal(error) => result.completeExceptionally(error)
          ()
        )
        try result.get()
        catch case error: java.util.concurrent.ExecutionException => throw error.getCause
    private def add[A](list: java.util.List[A], item: A): Runnable = fx {
      list.add(item)
      life.keep { list.remove(item); () }
    }
    def ui(work: Runnable): Unit = fx(work.run())
    def addPanel(id: String, title: String, content: javafx.scene.Node): Runnable = fx {
      require(!modulePanels.contains(key(id)), s"There is a panel \"$id\" already.")
      VBox.setVgrow(content, Priority.ALWAYS)
      modulePanels(key(id)) = (plugin, life.dir, title, content)
      refreshNavigation()
      life.keep {
        modulePanels.remove(key(id))
        sideContent.getChildren.remove(content)
        refreshNavigation()
      }
    }
    def showPanel(id: String): Unit = fx(if modulePanels.contains(key(id)) then showSide(key(id)))
    def showInEditor(content: javafx.scene.Node): Runnable = fx {
      val cover = StackPane(content)
      cover.getStyleClass.add("editor-shell")
      add(editorArea.getChildren, cover)
    }
    def addToolbarItem(item: javafx.scene.Node): Runnable = add(moduleTools.getChildren, item)
    def addStatusItem(item: javafx.scene.Node): Runnable = add(moduleStatus.getChildren, item)
    def addMenuItem(item: MenuItem): Runnable = add(codeArea.getContextMenu.getItems, item)
    def addStyle(css: String): Runnable = fx(
      add(
        app.root.getScene.getStylesheets,
        "data:text/css;charset=UTF-8;base64," + java.util.Base64.getEncoder.encodeToString(css.getBytes("UTF-8"))
      )
    )
    def addSyntax(extension: String, rules: java.util.LinkedHashMap[String, String]): Runnable =
      val name = extension.stripPrefix(".").toLowerCase
      val compiled = rules.asScala.toVector.map((pattern, style) =>
        java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.MULTILINE) -> style
      )
      fx {
        moduleSyntax += name -> compiled
        Project.added += name
        scheduleHighlight()
        life.keep {
          if moduleSyntax.get(name).exists(_ eq compiled) then
            moduleSyntax -= name
            Project.added -= name
            scheduleHighlight()
        }
      }
    def onCommand(id: String, action: Runnable): Runnable = fx(life.onCommand(id, action))
    def onEvent(name: String, action: java.util.function.Consumer[aivrelon.plugin.EditorState]): Runnable =
      fx(life.onEvent(name, action))
    def onStop(action: Runnable): Unit = fx(life.keep(action.run())): Unit
    def current: aivrelon.plugin.EditorState = fx(moduleState)
    def files: java.util.List[String] = fx(pluginHost.files.asJava)
    def read(file: String): String = fx(done(pluginHost.read(file)))
    def open(file: String, line: Int): Unit = fx(done(pluginHost.open(file, Some(line))))
    def replaceText(text: String): Unit = fx(done(pluginHost.replaceText(plugin, text)))
    def replaceSelection(text: String): Unit = fx(done(pluginHost.replaceSelection(plugin, text)))
    def saveAll(): Boolean = fx(confirmChanges(project.toVector.flatMap(_.modified)))
    def filesChanged(): Unit = fx(reloadProject())
    def message(text: String): Unit = fx(pluginHost.message(plugin, text))
    def log(text: String): Unit = fx(pluginHost.log(plugin, text))
    def run(command: java.util.List[String]): Unit = fx(done(pluginHost.run(plugin, command.asScala.toVector)))

    /** The answer comes where the plugin's code runs: on its own thread, or on the thread of the window. */
    def ask(text: String): CompletableFuture[String] = fx {
      val answer = CompletableFuture[String]()
      val started = if !pluginHost.aiReadsCode then
        Left("The AI may not see code. Allow code access in AI Access first.")
      else
        pluginHost.ask(plugin, text)(result =>
          life.dispatch {
            result.fold(reason => answer.completeExceptionally(IllegalStateException(reason)), answer.complete); ()
          }
        )
      started match
        case Left(reason)   => answer.completeExceptionally(IllegalStateException(reason))
        case Right(request) => life.keep(request.cancel())
      answer
    }
    def folder: Path = life.dir
    def stage: Stage = fx(app.root.getScene.getWindow.asInstanceOf[Stage])
    def root: BorderPane = app.root
    def editor: CodeArea = codeArea

  private[forge] object pluginHost extends PluginHost:
    def editor: EditorState =
      val opened = openedFiles.contains(currentFile)
      EditorState(
        Option.when(opened)(currentFile.name),
        currentFile.language.title,
        textVersion,
        editorText,
        Option(codeArea.getSelectedText).getOrElse(""),
        codeArea.getCurrentParagraph + 1,
        project.map(_.root),
        codeArea.getCaretColumn + 1
      )
    def message(plugin: PluginManifest, text: String): Unit =
      setStatus(plugin.name + ": " + text.linesIterator.mkString(" "))
    def log(plugin: PluginManifest, line: String): Unit = appendLog("PLUGIN", plugin.name + " · " + line)
    private def visible: Vector[SourceFile] = app.files.toVector.filter(file => state.languageEnabled(file.language))
    private def find(name: String): Either[String, SourceFile] =
      visible.find(_.name == name).toRight(s"The project has no file \"$name\".")
    def files: Vector[String] = visible.map(_.name)
    def read(name: String): Either[String, String] = find(name).flatMap(file =>
      project.filterNot(_ => openedFiles.contains(file)).fold(Right(file.code))(p =>
        Try(p.peek(file)).toEither.left.map(InBackground.message)
      )
    )
    def open(name: String, line: Option[Int]): Either[String, Unit] = find(name).flatMap { file =>
      openFile(file)
      if currentFile != file then Left(s"Cannot open \"$name\".")
      else
        line.foreach { number =>
          codeArea.moveTo((number - 1).max(0).min(codeArea.getParagraphs.size() - 1), 0)
          codeArea.requestFollowCaret()
        }
        codeArea.requestFocus()
        Right(())
    }
    private def edit(plugin: PluginManifest)(work: => Unit): Either[String, Unit] =
      if !codeArea.isEditable then Left("This file cannot be edited now.")
      else
        editingPlugin = Some(plugin.id)
        try work
        finally editingPlugin = None
        Right(())
    def replaceText(plugin: PluginManifest, text: String): Either[String, Unit] =
      edit(plugin)(replaceEditorText(text.replace("\r\n", "\n")))
    def replaceSelection(plugin: PluginManifest, text: String): Either[String, Unit] = edit(plugin) {
      codeArea.getUndoManager.preventMerge()
      codeArea.replaceSelection(text.replace("\r\n", "\n"))
      codeArea.getUndoManager.preventMerge()
    }
    def run(plugin: PluginManifest, command: Vector[String]): Either[String, Unit] =
      runs.runPlugin(
        plugin.name + " · " + command.head,
        project.map(_.root).getOrElse(Paths.get(sys.props("user.home"))),
        command
      )
      Right(())
    def aiReadsCode: Boolean = state.aiCodeAccess.get()
    def ask(plugin: PluginManifest, text: String)(done: Either[String, String] => Unit): Either[String, AiRequest] =
      val provider = state.provider.get()
      if !state.aiEnabled.get() then Left("Turn on AI Assistant in Settings first.")
      else
        providerAction(provider).toRight(provider + " was not found.").flatMap { requestModel =>
          setStatus(plugin.name + " · asking " + provider)
          appendLog("AI", plugin.name + " asks " + provider)
          Try(requestModel(Proposals.instructions(AccessMode.Plan, Vector.empty, false) + "\n\n" +
            text)).toEither.left.map(InBackground.message).map { request =>
            request.result.whenComplete((result, error) =>
              Platform.runLater(() =>
                setStatus(plugin.name + " · " + provider + " finished")
                done(
                  if error != null then Left(InBackground.message(error))
                  else if result.cancelled then Left("Request cancelled.")
                  else if result.timedOut then Left(provider + " did not answer in time.")
                  else if result.exitCode == 0 && result.stdout.trim.nonEmpty then Right(result.stdout.trim)
                  else Left(provider + " could not answer: " + result.combinedOutput.take(500))
                )
              )
            )
            request
          }
        }
    def panelChanged(plugin: PluginManifest, show: Boolean): Unit =
      val key = panelKey(plugin.id)
      val known = sideButtons.get(key).flatMap(b => Option(b.getAccessibleText))
      scripts.panel(plugin.id) match
        case None        => panelViews.remove(plugin.id)
        case Some(panel) => panelView(plugin.id).show(panel)
      if scripts.panel(plugin.id).map(_.title) != known then
        sideButtons.remove(key)
        refreshNavigation()
      if show then showSide(key)
    def refused(plugin: PluginManifest, reason: String, answered: Boolean): Unit =
      log(plugin, reason)
      if !answered then message(plugin, reason)
    def restarted(plugin: PluginManifest, reason: String): Unit =
      log(plugin, reason)
      message(plugin, "it stopped and was started again")
    def gaveUp(plugin: PluginManifest, reason: String): Unit =
      pluginStore.turn(plugin.id, false)
      appendLog("PLUGIN", plugin.name + " · switched off · " + reason)
      setStatus(plugin.name + " was switched off after a problem. See Settings → Plugins.")
      // Later, because this can happen while the plugins are being started.
      Platform.runLater(() => plugins.reload())
    override def blocked(plugin: PluginManifest, reason: String): Unit =
      appendLog("PLUGIN", plugin.name + " · not started · " + reason)
      setStatus(plugin.name + " was not started. See Settings → Plugins.")

  /** Puts the commands, keys and themes of the switched-on plugins in place and takes away the rest. */
  private[forge] def showPlugins(plugins: Vector[InstalledPlugin]): Unit =
    active = ActivePlugins.from(plugins)
    installedPlugins = plugins
    val keys = root.getScene.getAccelerators
    pluginKeys.foreach(keys.remove)
    // The chosen set of shortcuts wins over a plugin that asks for the same keys.
    val mine =
      AppMenu.shortcuts(menus.flatMap(_._2)).map((_, keys) => PluginShortcut.normal(KeyCombination.valueOf(keys))).toSet
    pluginKeys = active.commands.flatMap(command =>
      command.keys.filterNot(keys => mine(PluginShortcut.normal(keys))).map { combination =>
        keys.put(combination, () => runPluginCommand(command))
        combination
      }
    )
    val menu = codeArea.getContextMenu.getItems
    menu.removeAll(pluginEntries*)
    val entries = active.in("editor-menu").map(command => Ui.item(command.title)(runPluginCommand(command)))
    pluginEntries = if entries.isEmpty then Vector.empty else SeparatorMenuItem() +: entries
    menu.addAll(pluginEntries*)
    pluginTools.getChildren.setAll(pluginButtons("toolbar", 4)*)
    pluginTools.setManaged(!pluginTools.getChildren.isEmpty)
    pluginChips.getChildren.setAll(active.in("ai-panel").map { command =>
      val chip = button(command.title, "chip-button", () => runPluginCommand(command))
      chip.setMnemonicParsing(false)
      chip.setMinWidth(0)
      chip.setMaxWidth(260)
      chip.setTooltip(Tooltip(command.hint))
      chip
    }*)
    pluginChips.setManaged(!pluginChips.getChildren.isEmpty)
    refreshCommandResults()
    refreshMenu()
    refreshNavigation()
    if state.theme.get().startsWith(ActivePlugins.themePrefix) && !active.themes.exists(_.key == state.theme.get()) then
      state.theme.set("aivrelon")
    else appearance.apply()
    settings.refreshThemes()
    syncScripts()

  /** The first commands as buttons, the rest behind one more button. */
  private[forge] def pluginButtons(place: String, limit: Int): Vector[Button] =
    val found = active.in(place)
    val shown = if found.size > limit then found.take(limit - 1) else found
    val buttons = shown.map { command =>
      val b = navButton(command.hint, "more", false, () => runPluginCommand(command))
      b.setAccessibleText(command.title)
      b.setGraphic(pluginMark(command.icon, command.title))
      b
    }
    val rest = found.drop(shown.size)
    if rest.isEmpty then buttons
    else
      val more: Button = navButton("More plugin commands", "more", false, () => ())
      val menu = ContextMenu(rest.map(command => Ui.item(command.title)(runPluginCommand(command)))*)
      more.setOnAction(_ => menu.show(more, javafx.geometry.Side.BOTTOM, 0, 4))
      buttons :+ more

  private[forge] def pluginMark(icon: Option[Path], title: String): javafx.scene.Node =
    val image = icon.flatMap(path =>
      Try(scala.util.Using.resource(Files.newInputStream(path))(
        javafx.scene.image.Image(_, 40, 40, true, true)
      )).toOption
    ).filterNot(_.isError)
    image match
      case Some(picture) =>
        val view = javafx.scene.image.ImageView(picture)
        view.setFitWidth(20)
        view.setFitHeight(20)
        view.setPreserveRatio(true)
        view
      case None => label(
          title.split("\\s+").filter(_.nonEmpty).take(2).map(word =>
            word.substring(0, word.offsetByCodePoints(0, 1))
          ).mkString.toUpperCase,
          "plugin-mark"
        )

  private[forge] def refreshCommandResults(): Unit =
    val found = active.find(search.getText).take(6)
    commandResults.getChildren.setAll((if found.isEmpty then Vector.empty
                                       else
                                         label("Commands", "field-label") +: found.map { command =>
                                           val b = button(command.title, "related-file", () => runFound(command))
                                           b.setMnemonicParsing(false)
                                           b.setMinWidth(0)
                                           b.setMaxWidth(Double.MaxValue)
                                           b.setTooltip(Tooltip(command.hint))
                                           b
                                         }
    )*)
    val own = Vector("My Setup" -> (() => setup.detailed()), "Presets" -> (() => setup.presets())).filter((title, _) =>
      search.getText.trim.length > 2 && title.toLowerCase.contains(search.getText.trim.toLowerCase)
    )
    own.foreach((title, open) =>
      commandResults.getChildren.add(button(title + "…", "related-file", () => { search.clear(); open() }))
    )
    commandResults.setManaged(found.nonEmpty || own.nonEmpty)
    showSymbols()

  private[forge] def runFound(command: ActiveCommand): Unit =
    search.clear()
    codeArea.requestFocus()
    runPluginCommand(command)

  private[forge] def runPluginCommand(command: ActiveCommand): Unit =
    val file = currentFile
    val opened = openedFiles.contains(file)
    val context = PluginContext(
      selection = Option(codeArea.getSelectedText).getOrElse(""),
      file = Option.when(opened)(file.name),
      path = project.filter(_ => opened).map(_.root.resolve(file.name)),
      saved = !project.exists(_.dirty(file)),
      editable = opened && codeArea.isEditable,
      language = file.language.title,
      project = project.map(_.root),
      aiOn = state.aiEnabled.get() && state.mode != PerformanceMode.Notepad,
      aiReadsCode = state.aiCodeAccess.get()
    )
    val action = command.command.action
    PluginCall.blocked(action, context) match
      case Some(reason) => setStatus(command.title + ": " + reason)
      case None         => pluginAnswers(command, PluginCall.questions(action)).foreach { answers =>
          PluginCall.fill(action, context, answers) match
            case PluginCall.Script =>
              if !scripts.command(command.plugin.id, command.command.id) &&
                !modules.command(command.plugin.id, command.command.id)
              then
                setStatus(command.title +
                  (if state.mode == PerformanceMode.Notepad then ": plugins rest in the Notepad profile"
                   else ": the plugin is not running"))
            case PluginCall.Insert(text) =>
              if currentFile == file then
                codeArea.replaceSelection(text.replace("\r\n", "\n"))
                codeArea.requestFollowCaret()
                codeArea.requestFocus()
                setStatus(command.title + " · done")
            case PluginCall.Run(program, directory) =>
              runs.runPlugin(command.plugin.name + " · " + command.title, directory, program)
            case PluginCall.Ask(text) =>
              showAi()
              refreshNavigation()
              val draft = selectedCode
              // The AI gets the selected part instead of the whole file.
              if context.aiReadsCode && context.selection.nonEmpty then selectedCode = Some(context.selection)
              sendPrompt(text, typed = false)
              selectedCode = draft
        }

  private[forge] def pluginAnswers(command: ActiveCommand, questions: Vector[String]): Option[Map[String, String]] =
    if questions.isEmpty then Some(Map.empty)
    else
      val inputs = questions.map(_ -> TextField())
      val ok = ButtonType("Continue", ButtonBar.ButtonData.OK_DONE)
      val dialog = ui.dialog(
        command.plugin.name,
        command.title,
        VBox(12, inputs.map((question, input) => Ui.field(question, input))*),
        420,
        null,
        ButtonType.CANCEL,
        ok
      )
      dialog.setOnShown(_ => inputs.head._2.requestFocus())
      Option.when(dialog.showAndWait().orElse(ButtonType.CANCEL) == ok)(inputs.map((question, input) =>
        question -> input.getText
      ).toMap)

  private[forge] def constructorModules(): ScrollPane =
    val languages = VBox(8)
    Language.values.foreach(language =>
      val check = CheckBox()
      check.setAccessibleText(language.title)
      check.setSelected(state.languageEnabled(language))
      check.setOnAction(_ =>
        state.languages(language).set(check.isSelected)
        refreshFileTree()
      )
      val row = moduleRow(language.title, Abilities.of(language), check, language.color)
      compact(row)
      row.setUserData((language.title + " " + Abilities.of(language)).toLowerCase)
      row.managedProperty().bind(row.visibleProperty())
      languages.getChildren.add(row)
    )
    val filter = TextField()
    filter.setPromptText("Find a language, for example java or debug")
    filter.setAccessibleText("Find a language")
    filter.textProperty().addListener((_, _, text) =>
      val words = text.toLowerCase.split("\\s+").filter(_.nonEmpty)
      languages.getChildren.forEach(row => row.setVisible(words.forall(row.getUserData.toString.contains)))
    )
    val integrations = VBox(
      8,
      moduleRow(
        "Database",
        "Demo tables · SQL console · AI context",
        SettingsPages.linkedCheck(state.databaseEnabled, ""),
        "#68d5db"
      ),
      moduleRow(
        "Docker",
        "Containers · logs · lifecycle controls",
        SettingsPages.linkedCheck(state.dockerEnabled, ""),
        "#72a7ff"
      ),
      moduleRow(
        "AI Assistant",
        "Codex · Kimi · Claude · voice",
        SettingsPages.linkedCheck(state.aiEnabled, ""),
        "#c6f45d"
      )
    )
    page(
      sectionHeader("Languages", "Enable only what you need"),
      filter,
      languages,
      sectionHeader("Integrations", "Every module is independent"),
      integrations
    )

  private[forge] def numberField(property: javafx.beans.property.SimpleIntegerProperty, title: String): TextField =
    val field = TextField(property.get().toString)
    field.setAccessibleText(title)
    field.setMaxWidth(84)
    field.setAlignment(Pos.CENTER_RIGHT)
    field.setTextFormatter(TextFormatter[String]((change: TextFormatter.Change) =>
      if change.getControlNewText.matches("\\d{0,4}") then change else null
    ))
    field.textProperty().addListener((_, _, text) => text.toIntOption.filter(_ > 0).foreach(property.set))
    // An empty field or a zero goes back to the number that is in use.
    field.focusedProperty().addListener((_, _, focused) => if !focused then field.setText(property.get().toString))
    field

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
