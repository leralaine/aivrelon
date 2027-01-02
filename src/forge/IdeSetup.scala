package forge
import javafx.collections.FXCollections
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import scala.jdk.CollectionConverters.*

/** My setup and its sections. A part of the main window. */
private[forge] trait IdeSetup:
  app: ForgeIde =>

  // My setup: the first start, presets and every setting in simple words

  private[forge] lazy val setup: SetupWindow = SetupWindow(
    ui,
    new SetupWindow.Ide:
      def current: Setup = state.setup
      private def settle(next: Setup, words: String): Unit =
        state.setup = next
        if !sideShown(sideMode) then showSide("project")
        savePreferences()
        setStatus(words)
      def take(next: Setup): Unit =
        Settings.setupBefore(preferences) = state.setup.json
        // A preset leaves AI as it is, so its Undo does too.
        Settings.aiBefore.remove(preferences)
        settle(next, "Your setup is ready. Undo is in Settings → My Setup")
      def before: Option[Setup] = Setup.read(Settings.setupBefore(preferences))
      def undo(): Unit = before.foreach { old =>
        Settings.setupBefore.remove(preferences)
        // Packs may have turned AI on or off; that comes back too.
        Settings.aiBefore(preferences) match
          case "yes" => state.aiEnabled.set(true)
          case "no"  => state.aiEnabled.set(false)
          case _     => ()
        Settings.aiBefore.remove(preferences)
        settle(old, "The setup is as it was before")
      }
      def aiOn: Boolean = state.aiEnabled.get()
      def sections: Vector[SetupSection] = setupSections
      def watched: Vector[javafx.beans.value.ObservableValue[?]] = state.languages.values.toVector ++
        Vector(
          state.gitPanel,
          state.databaseEnabled,
          state.dockerEnabled,
          state.buildPanel,
          state.consoleAtStart,
          state.tabs,
          state.performance,
          state.aiEnabled
        )
      def browse(url: String): Unit = getHostServices.showDocument(url)
  )
  // Packs: the first start and Settings → Packs…

  private[forge] lazy val packs: PackWindow = PackWindow(
    ui,
    new PackWindow.Ide:
      def current: Setup = state.setup
      def aiOn: Boolean = state.aiEnabled.get()
      def saved: Option[Set[String]] =
        Option(Settings.packs(preferences)).filter(_.nonEmpty).map(text =>
          if text == "-" then Set.empty else Packs.ids(text)
        )
      def use(ids: Set[String]): Unit =
        Settings.setupBefore(preferences) = state.setup.json
        Settings.aiBefore(preferences) = if state.aiEnabled.get() then "yes" else "no"
        state.setup = Packs.setup(ids, state.setup)
        state.aiEnabled.set(ids("ai"))
        // "-" keeps the choice of no pack apart from no choice at all.
        Settings.packs(preferences) = if ids.isEmpty then "-" else Packs.text(ids)
        if !sideShown(sideMode) then showSide("project")
        savePreferences()
        setStatus(
          if ids.isEmpty then "The editor alone. Packs come from Settings → Packs…"
          else
            "Packs: " + Packs.all.filter(pack => ids(pack.id)).map(_.title).mkString(", ") +
              ". Undo: File → Presets… → Undo last preset"
        )
      def seen(): Unit = Settings.setupAsked(preferences) = "yes"
      def browse(url: String): Unit = getHostServices.showDocument(url)
      def openTerminal(commands: Vector[String]): Either[String, Unit] =
        AiSetup.openTerminal(commands.mkString("\n"), "Done. Close this window and press Check again in aivrelon.")
      def say(line: String): Unit = appendTerminal(line)
      def presets(): Unit = setup.presets()
      def detailed(): Unit = setup.detailed()
      def bring(imported: Imported, parts: Set[ImportPart]): String = bringFrom(imported, parts)
  )

  /** Takes what another editor has: its keys, its theme, its text size and habits, its recent projects. */
  private[forge] def bringFrom(imported: Imported, parts: Set[ImportPart]): String =
    val done = Vector.newBuilder[String]
    if parts(ImportPart.Keys) then
      imported.keymap.foreach { keys =>
        Settings.keysOwn(preferences) = Keymap.ownText(imported.keys)
        state.keymap.set(keys.title)
        // The menus are made again with the keys of one's own, also when the set stays the same.
        showPlugins(installedPlugins)
        done +=
          s"the ${keys.title} keys" + (if imported.keys.isEmpty then "" else s" with ${imported.keys.size} of your own")
      }
    if parts(ImportPart.Theme) then
      imported.theme.foreach {
        case Left(own) =>
          state.theme.set(own)
          done += "the theme " + own
        case Right(theme) =>
          appearance.custom = Some(theme)
          state.theme.set("Custom")
          applyAppearance()
          done += "the theme " + theme.name
      }
    if parts(ImportPart.Settings) then
      imported.fontSize.foreach(size => state.fontSize.set(size.toString))
      imported.autoComplete.foreach(state.autoComplete.set)
      imported.autoImports.foreach(state.autoImports.set)
      if imported.fontSize.nonEmpty || imported.autoComplete.nonEmpty || imported.autoImports.nonEmpty then
        done += "the settings"
    if parts(ImportPart.Recent) && imported.recent.nonEmpty then
      // The most recent last, so that it ends up first.
      imported.recent.reverseIterator.foreach(recent.touch)
      done += s"${imported.recent.size} recent projects"
    savePreferences()
    val said = done.result()
    val text =
      if said.isEmpty then "Nothing was brought." else s"From ${imported.from}: ${said.mkString(", ")}."
    setStatus(text)
    text

  private[forge] def sideShown(mode: String): Boolean = mode match
    case "vcs"      => state.gitPanel.get()
    case "database" => state.databaseEnabled.get()
    case "docker"   => state.dockerEnabled.get()
    case "build"    => state.buildPanel.get()
    case _          => true

  private[forge] def setupSections: Vector[SetupSection] =
    def check(property: javafx.beans.property.SimpleBooleanProperty) = () => linkedCheck(property, "")
    def tab(name: String) = () =>
      val box = CheckBox()
      box.setSelected(state.tabs.get()(name))
      box.setOnAction(_ => state.tabs.set(if box.isSelected then state.tabs.get() + name else state.tabs.get() - name))
      box
    def action(title: String)(work: => Unit) = () => button(title, "", () => work)
    def choice[A](values: Vector[A], now: A)(take: A => Unit)(title: A => String): ComboBox[A] =
      val box = ComboBox[A](FXCollections.observableArrayList(values*))
      box.setConverter(new javafx.util.StringConverter[A]:
        override def toString(item: A): String = if item == null then "" else title(item)
        override def fromString(text: String): A = box.getValue)
      box.setValue(now)
      box.setOnAction(_ => take(box.getValue))
      box
    def directionCard(direction: Direction): javafx.scene.Node =
      val boxes = direction.languages.map { language =>
        val box = linkedCheck(state.languages(language), language.title)
        // The same language stands in several directions, so every box follows the one setting.
        state.languages(language).addListener(javafx.beans.value.WeakChangeListener[java.lang.Boolean]({
          val follow: javafx.beans.value.ChangeListener[java.lang.Boolean] = (_, _, on) => box.setSelected(on)
          box.getProperties.put("follow", follow)
          follow
        }))
        val line = HBox(2, box)
        line.setAlignment(Pos.CENTER_LEFT)
        Ecosystem.all.get(language).foreach { kit =>
          val more = button("Tools…", "link-button", () => setup.tools(kit))
          more.setAccessibleText("Tools for " + language.title)
          line.getChildren.add(more)
        }
        line
      }
      val card =
        VBox(6, label(direction.title, "row-title"), label(direction.hint, "muted small wrap"), FlowPane(14, 4, boxes*))
      card.getStyleClass.add("card")
      card
    val languages = Direction.all.map(direction =>
      SetupEntry(
        direction.title,
        direction.hint,
        () => directionCard(direction),
        whole = true,
        words = "language " +
          direction.languages.map(language => language.title + " " + language.extension).mkString(" ")
      )
    )
    val tabHints = Map(
      "Terminal" -> "A shell in the folder of the project",
      "Output" -> "Messages of builds, downloads and aivrelon",
      "Debug" -> "Stop at a line and look at the values",
      "Problems" -> "Mistakes in the code",
      "Logs" -> "What aivrelon and plugins do",
      "Metrics" -> "How much memory aivrelon takes",
      "JVM" -> "A look into a running Java or Kotlin program",
      "Services" -> "Programs you started",
      "Tests" -> "Tests of the project and how much of the code they run",
      "Git" -> "History and output of Git",
      "Pull requests" -> "Changes that wait for a review"
    )
    def permission(
      title: String,
      hint: String,
      property: javafx.beans.property.SimpleBooleanProperty,
      rare: Boolean = false
    ) = SetupEntry(title, hint, check(property), rare, "ai access privacy")
    Vector(
      SetupSection(
        "Languages",
        "project",
        "What do you make? Tick the languages, and Tools… brings what they need",
        languages :+
          SetupEntry(
            "Not sure?",
            "A preset picks languages and tools for a kind of work",
            action("Presets…") { Option(otherWindow).flatten.foreach(_.close()); setup.presets() }
          ) :+
          SetupEntry(
            "Packs",
            "Editor only, with Git, terminal and AI, or everything; and the tools they need on this computer",
            action("Packs…") { Option(otherWindow).flatten.foreach(_.close()); packs.show() },
            words = "packs tools download install python java node jdk"
          )
      ),
      SetupSection(
        "Look",
        "settings",
        "How should it look?",
        Vector(
          SetupEntry("Theme", "Light, dark or colourful", () => themeChoice(), words = "dark light colour color"),
          SetupEntry("Accent", "The colour of buttons and marks", () => accentChoice(), words = "colour color"),
          SetupEntry("Size of the text", "In menus and panels", () => sizeChoice(), words = "font interface"),
          SetupEntry(
            SettingsPages.railNames,
            "The names next to the icons, for tools you do not know yet",
            check(state.railNames),
            words = "rail sidebar labels names icons"
          ),
          SetupEntry("Darkness", "", () => level(state.darkness, "Light", "Dark", "Darkness"), rare = true),
          SetupEntry(
            "Theme strength",
            "",
            () => level(state.strength, "Muted", "Vivid", "Theme strength"),
            rare = true
          ),
          SetupEntry("Liquid Glass", "", () => level(state.glass, "Flat", "Glass", "Liquid Glass"), rare = true),
          SetupEntry(
            "Icon colour",
            "",
            () => level(state.iconVivid, "Muted", "Vivid", "Icon colour"),
            rare = true,
            words = "app dock"
          ),
          SetupEntry(
            "Icon depth",
            "",
            () => level(state.iconDepth, "Flat", "Deep", "Icon depth"),
            rare = true,
            words = "app dock"
          ),
          SetupEntry("The app icon follows the theme", "", check(state.iconMatchesTheme), rare = true, words = "dock")
        )
      ),
      SetupSection(
        "Editor",
        "more",
        "How much should the editor help?",
        Vector(
          SetupEntry(
            "Keyboard shortcuts",
            "The keys you are used to",
            () =>
              choice(
                Keymap.values.toVector,
                Keymap.of(state.keymap.get())
              ) { set =>
                // A set chosen here replaces the keys brought from another editor.
                Settings.keysOwn.remove(preferences)
                state.keymap.set(set.title)
                showPlugins(installedPlugins)
              }(_.title),
            words = "keys hotkeys vscode vs code jetbrains intellij keymap"
          ),
          SetupEntry(
            "Check for mistakes before Run",
            "Leaks and lazy loading of Hibernate. Likely places, not all of them",
            check(state.analyzeBeforeRun),
            words = "analyzer memory leak lazy hibernate"
          ),
          SetupEntry(
            "Show hints while typing",
            "Otherwise the list opens with Ctrl+Space only",
            check(state.autoComplete),
            words = "completion suggestions"
          ),
          SetupEntry(
            "Add imports while typing",
            "Only when one class fits. Otherwise aivrelon asks",
            check(state.autoImports)
          ),
          SetupEntry("Fold imports when a file opens", "One line instead of many", check(state.foldImports)),
          SetupEntry(
            "How much runs",
            "Notepad is the lightest, Full IDE shows everything",
            () =>
              choice(PerformanceMode.values.toVector, state.mode)(mode => state.performance.set(mode.title))(_.title),
            words = "profile performance speed"
          ),
          SetupEntry(
            "Star instead of many imports",
            "From this many classes of one package",
            () => numberField(state.starClasses, "Star instead of many imports"),
            rare = true
          ),
          SetupEntry(
            "Star instead of many static imports",
            "From this many names of one class",
            () => numberField(state.starStatics, "Star instead of many static imports"),
            rare = true
          )
        )
      ),
      SetupSection(
        "Panels",
        "project",
        "What do you want to see around the code?",
        Vector(
          SetupEntry("Source control", "Changes, commits and branches", check(state.gitPanel), words = "git side"),
          SetupEntry("Database", "Tables and questions to them", check(state.databaseEnabled), words = "sql side"),
          SetupEntry("Docker", "Containers and their logs", check(state.dockerEnabled), words = "side"),
          SetupEntry("Build", "Maven, Gradle, CMake, Cargo, Python and .NET", check(state.buildPanel), words = "side"),
          SetupEntry(
            "Console below the code",
            "Open at the start. The button at the top opens and closes it at any time",
            check(state.consoleAtStart),
            words = "terminal"
          )
        ) ++
          Setup.tabs.map(name => SetupEntry(name + " tab", tabHints(name), tab(name), rare = true, words = "console"))
      ),
      SetupSection(
        "Plugins",
        "more",
        "Would you like to add something?",
        Vector(SetupEntry(
          "Plugins",
          "",
          () => plugins.build(() => otherWindow.orNull),
          whole = true,
          words = "extensions add install"
        ))
      ),
      SetupSection(
        "AI",
        "ai",
        "Do you want help from an AI?",
        Vector(
          SetupEntry(
            "AI assistant",
            "A panel on the right where you can ask",
            check(state.aiEnabled),
            words = "chat claude chatgpt kimi"
          ),
          SetupEntry(
            "Who answers",
            "The program of the AI must be on this computer",
            () => {
              val box = ComboBox[String](choices); box.disableProperty().bind(sendButton.disableProperty());
              box.setValue(state.provider.get()); box.valueProperty().bindBidirectional(state.provider); box
            },
            words = "claude chatgpt kimi local provider"
          ),
          permission("The AI may see your code", "The open file goes along with your question", state.aiCodeAccess),
          SetupEntry(
            "Install and sign in",
            "Claude, Codex or Kimi",
            action("AI Setup…")(openConstructor("AI Setup")),
            words = "claude chatgpt codex kimi login"
          ),
          SetupEntry(
            "What the AI may do",
            "Commands and changes that need your yes",
            action("Permissions…")(access.settings(otherWindow.orNull)),
            words = "access"
          ),
          permission("The AI may see the terminal", "The last lines of it", state.aiTerminalAccess, rare = true),
          permission("The AI may see the debugger", "Its state and messages", state.aiDebugAccess, rare = true),
          permission("The AI may see the tables", "Of the Database panel", state.aiDatabaseAccess, rare = true),
          SetupEntry(
            "AI on this computer",
            "Works without the internet",
            action("Local AI…")(localSettings(otherWindow.orNull)),
            rare = true,
            words = "ollama local"
          )
        )
      ),
      SetupSection(
        "Git and accounts",
        "vcs",
        "Where does your code live?",
        HostKind.values.toVector.map(kind =>
          SetupEntry(
            kind.title,
            vcs.accounts.session(kind.domain).fold(s"To send code there and answer ${kind.pullName}s")("You are " +
              _.login),
            () =>
              val box = StackPane()
              def show(): Unit = box.getChildren.setAll(if vcs.accounts.session(kind.domain).nonEmpty then
                label("Signed in", "accent-text")
              else button("Sign in…", "", () => vcs.accounts.signIn(kind.domain)(_ => show())))
              show()
              box
            ,
            words = "account login"
          )
        ) ++ Vector(
          SetupEntry(
            "Bring a project from a server",
            "",
            action("Clone…")(vcs.cloneDialog()),
            words = "clone download repository"
          ),
          SetupEntry(
            "Another server",
            "GitLab or GitHub of a company",
            action("Sign in…")(vcs.accounts.signIn("")(_ => ())),
            rare = true,
            words = "account login"
          )
        )
      ),
      SetupSection(
        "Databases and Docker",
        "database",
        "Does your program need a database or containers?",
        Vector(
          SetupEntry(
            "Database panel",
            "Tables and questions to them. Sample tables for now",
            check(state.databaseEnabled),
            words = "sql"
          ),
          SetupEntry(
            "Docker panel",
            if Need.docker.found() then "Docker is on this computer" else "Docker was not found on this computer",
            check(state.dockerEnabled),
            words = "containers"
          )
        )
      ),
      SetupSection(
        "Build and run",
        "build",
        "How do your projects start?",
        Vector(
          SetupEntry("Build panel", "Build, run and test with one press", check(state.buildPanel)),
          SetupEntry(
            "Usual tool",
            "An open project decides for itself when it can",
            () =>
              choice(BuildTool.values.toVector, state.tool.get().getOrElse(BuildTool.Maven))(tool =>
                state.tool.set(Some(tool))
              )(_.displayName),
            words = "maven gradle cmake cargo python dotnet"
          ),
          SetupEntry(
            "New projects start with",
            "Chosen first in the window for a new project",
            () =>
              choice(
                Starter.all,
                state.starter.get().flatMap(title => Starter.all.find(_.title == title)).getOrElse(Starter.all.head)
              )(starter => state.starter.set(Some(starter.title)))(_.title),
            words = "template"
          ),
          SetupEntry(
            "Your own services",
            "Several programs that start together",
            action("Services…")(runs.edit()),
            words = "launch"
          ),
          SetupEntry(
            "Framework of Python",
            "For the Run button of the Build panel",
            () =>
              choice(PythonFramework.values.toVector, state.framework.get().getOrElse(PythonFramework.FastAPI))(
                framework => state.framework.set(Some(framework))
              )(_.title),
            rare = true,
            words = "django flask fastapi"
          )
        ) ++
          Preset.kits.toVector.sortBy(_._2.title).map((id, kit) =>
            SetupEntry(
              kit.title + " code pieces",
              kit.pieces.map(_.label).mkString(", "),
              () =>
                val box = CheckBox()
                box.setSelected(state.kits.get().contains(id))
                box.setOnAction(_ =>
                  state.kits.set(state.kits.get().filter(_ != id) ++ Option.when(box.isSelected)(id))
                )
                box
              ,
              rare = true,
              words = "snippets templates " + kit.language.title
            )
          )
      ),
      SetupSection(
        "Keys",
        "terminal",
        "Keys worth knowing",
        menus.flatMap((title, entries) =>
          AppMenu.shortcuts(entries).map((name, keys) =>
            SetupEntry(
              name,
              title,
              () => label(AppMenu.shown(keys), "muted"),
              rare = !Set(
                "Open Project…",
                "Save",
                "Run",
                "Find…",
                "Search Files",
                "AI Assistant",
                "Console",
                "Commit…",
                "Settings…"
              ).contains(name),
              words = "shortcut keyboard"
            )
          )
        ).toVector
      )
    )

  private[forge] def openConstructor(chosen: String = ""): Unit =
    // Prism: the sections are a list beside the page, with a search that finds a section by any setting it holds.
    val sections = Vector(
      ("Modules", "The parts of aivrelon that are loaded", constructorModules()),
      ("Editor", "Typing, indents, completion and checks", constructorEditor()),
      ("Performance", "Speed and memory", constructorPerformance()),
      ("Appearance", "Theme, glass, size and the colours of code", constructorAppearance()),
      ("AI Setup", "The assistants and local models that answer", constructorAiSetup()),
      ("AI Access", "What an assistant may read, change and run", constructorPermissions()),
      ("Updates", "New versions of aivrelon", constructorUpdates()),
      ("Plugins", "Installed plugins and the catalog", page(plugins.build(() => settingsStage)))
    ) ++ Option.when(PlatformTools.mac)(("Downloads", "What aivrelon fetched, and where", constructorDownloads()))
    def words(node: javafx.scene.Node): Vector[String] =
      (node match
        case labeled: Labeled => Vector(labeled.getText)
        case _                => Vector.empty
      ) ++
        (node match
          case scroll: ScrollPane          => Option(scroll.getContent).toVector.flatMap(words)
          case parent: javafx.scene.Parent => parent.getChildrenUnmodifiable.asScala.toVector.flatMap(words)
          case _                           => Vector.empty)
    val found = sections.map((name, about, content) =>
      name -> (name +: about +: words(content)).filter(_ != null).mkString("\n").toLowerCase
    ).toMap
    val title = label("", "settings-title")
    val about = label("", "muted")
    val content = StackPane()
    VBox.setVgrow(content, Priority.ALWAYS)
    val names = ListView[String](FXCollections.observableArrayList(sections.map(_._1)*))
    names.getStyleClass.add("settings-sections")
    names.setAccessibleText("Sections of the settings")
    VBox.setVgrow(names, Priority.ALWAYS)
    names.getSelectionModel.selectedItemProperty.addListener((_, _, name) =>
      sections.find(_._1 == name).foreach { (name, line, page) =>
        title.setText(name)
        about.setText(line)
        content.getChildren.setAll(page)
      }
    )
    val find = TextField()
    find.setPromptText("Find setting")
    find.setAccessibleText("Find setting")
    find.getStyleClass.add("settings-find")
    find.textProperty.addListener((_, _, typed) =>
      val wanted = typed.trim.toLowerCase
      val shown = sections.map(_._1).filter(name => wanted.isEmpty || found(name).contains(wanted))
      val before = names.getSelectionModel.getSelectedItem
      names.getItems.setAll(shown*)
      names.getSelectionModel.select(if shown.contains(before) then before else shown.headOption.orNull)
    )
    // Down from the search goes into the list, as in a menu.
    find.setOnKeyPressed(event =>
      if event.getCode == javafx.scene.input.KeyCode.DOWN then
        names.requestFocus()
        event.consume()
    )
    names.getSelectionModel.select(sections.find(_._1 == chosen).fold(0)(sections.indexOf))
    val navigation = VBox(8, find, names)
    navigation.getStyleClass.add("settings-navigation")
    navigation.setPrefWidth(210)
    val heading = VBox(2, title, about)
    heading.getStyleClass.add("settings-heading")
    val sheet = VBox(heading, content)
    sheet.getStyleClass.add("settings-sheet")
    val body = BorderPane()
    val close = button("Done", "primary-button", () => settingsStage.close())
    val mine = button(
      "My setup…",
      "link-button",
      () =>
        settingsStage.close()
        setup.detailed()
    )
    val presets = button(
      "Presets…",
      "link-button",
      () =>
        settingsStage.close()
        setup.presets()
    )
    val packed = button(
      "Packs…",
      "link-button",
      () =>
        settingsStage.close()
        packs.show()
    )
    val footer =
      HBox(
        8,
        label("Changes apply instantly and are saved locally", "muted small"),
        spacerHBox(),
        packed,
        presets,
        mine,
        close
      )
    footer.setAlignment(Pos.CENTER_LEFT)
    footer.getStyleClass.add("window-footer")
    body.setLeft(navigation)
    body.setCenter(sheet)
    body.setBottom(footer)
    body.getStyleClass.addAll("flush", "settings-window")
    settingsStage = ui.window("Settings", body, 980, 700, root.getScene.getWindow)
    settingsStage.show()

  private[forge] def page(nodes: javafx.scene.Node*): ScrollPane =
    val content = VBox(nodes*)
    content.getStyleClass.add("page")
    val scroll = ScrollPane(content)
    scroll.setFitToWidth(true)
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    scroll
