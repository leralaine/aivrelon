package forge
import javafx.application.Platform
import javafx.scene.{control => jfxc}
import javafx.scene.control.*
import javafx.scene.input.KeyEvent
import javafx.scene.layout.*
import javafx.stage.Stage
import java.nio.file.Files
import scala.jdk.CollectionConverters.*

/** The menus and their commands on the text. A part of the main window. */
private[forge] trait IdeMenus:
  app: ForgeIde =>

  // Menu at the top of the screen

  private[forge] lazy val menuBar = AppMenu.bar()
  private[forge] def refreshMenu(): Unit = if PlatformTools.mac then
    menuBar.getMenus.setAll(AppMenu.build(menus, () => otherWindow.isEmpty, menuKeys, work => Platform.runLater(work))*)
  private[forge] lazy val menuKeys: KeyGate =
    // In the terminal Ctrl+R, Ctrl+D and the F keys belong to the shell. On a Mac the keys with ⌘ stay with the menu.
    val gate = KeyGate(
      () => focusedText.nonEmpty,
      work => Platform.runLater(work),
      event => terminalView.isFocused && !(PlatformTools.mac && event.isMetaDown)
    )
    def watch(window: javafx.stage.Window): Unit =
      window.addEventFilter(KeyEvent.KEY_PRESSED, event => if event.getTarget != null then gate.pressed(event))
    javafx.stage.Window.getWindows.forEach(watch(_))
    javafx.stage.Window.getWindows.addListener(
      (change: javafx.collections.ListChangeListener.Change[? <: javafx.stage.Window]) =>
        while change.next() do change.getAddedSubList.forEach(watch(_))
    )
    gate

  /** A window of aivrelon in front of the main one: settings, a dialog or a question. */
  // Only a window in front: one that merely stays open beside must not take Undo, Copy and Close from the editor.
  private[forge] def otherWindow: Option[Stage] =
    javafx.stage.Window.getWindows.asScala.collect {
      case stage: Stage if stage.isShowing && stage.isFocused && (stage ne root.getScene.getWindow) => stage
    }.lastOption

  private[forge] def keymap: Keymap = Keymap.of(state.keymap.get())

  /** The menus with the keys of the chosen set. */
  private[forge] def menus: Vector[(String, Vector[MenuEntry])] =
    Keymap.withOwn(
      keymap.apply(usualMenus, PlatformTools.mac),
      Keymap.own(Settings.keysOwn(preferences)),
      PlatformTools.mac
    )

  /** Commands on the lines at the cursor. */
  private[forge] def onLines(change: (String, Int, Int) => Option[LineEdit.Change]): Unit = inEditor {
    val selection = codeArea.getSelection
    change(editorText, selection.getStart, selection.getEnd).foreach { edit =>
      codeArea.replaceText(edit.start, edit.end, edit.text)
      codeArea.selectRange(edit.from, edit.to)
      codeArea.requestFollowCaret()
    }
  }
  private[forge] def usualMenus: Vector[(String, Vector[MenuEntry])] =
    import AppMenu.{anywhere, item, typing}
    import MenuEntry.{Line, Sub}
    def console(tab: String) = item(tab)(showConsole(tab))
    def nothing(text: String) = Vector(item(text)(()))
    val folders =
      recent.entries.filter(Files.isDirectory(_)).map(dir =>
        item(Option(dir.getFileName).fold("/")(_.toString) + "  —  " +
          dir.toString.replace(sys.props("user.home"), "~"))(openProject(dir))
      )
    val pluginItems = active.commands.map(command => item(command.title)(runPluginCommand(command)))
    Vector(
      "File" -> Vector(
        item("New File…", "Shortcut+N")(newFile()),
        item("New Project…")(createProject()),
        item("Open Project…", "Shortcut+O")(chooseProject()),
        Sub(
          "Open Recent",
          if folders.isEmpty then nothing("No Recent Folders")
          else folders ++ Vector(Line, item("Clear Menu") { recent.clear(); refreshMenu() })
        ),
        item("Clone Repository…")(vcs.cloneDialog()),
        Line,
        item("Save", "Shortcut+S")(saveCurrent()),
        item("Save All", "Shortcut+Alt+S")(saveAll()),
        item("Reload Folder")(if project.isEmpty then setStatus("Open a project folder first")
        else project.foreach(p => openProject(p.root, true))),
        item("Local History…")(showHistory()),
        Line,
        anywhere("Close", "Shortcut+W")(closeFront()),
        Line,
        item("Settings…", "Shortcut+Comma")(openConstructor()),
        item("My Setup…")(setup.detailed()),
        item("Presets…")(setup.presets()),
        item("Packs…")(packs.show())
      ),
      "Edit" -> Vector(
        typing("Undo", "Shortcut+Z")(editFocused(_.undo(), _.undo(), otherwise = true)),
        typing("Redo", "Shortcut+Shift+Z")(editFocused(_.redo(), _.redo(), otherwise = true)),
        Line,
        typing("Cut", "Shortcut+X")(if fileTree.isFocused then treeMenu.cut() else editFocused(_.cut(), _.cut())),
        typing("Copy", "Shortcut+C")(if fileTree.isFocused then treeMenu.copy()
        else if terminalView.isFocused then terminalView.copy() else editFocused(_.copy(), _.copy())),
        typing("Paste", "Shortcut+V")(if fileTree.isFocused then treeMenu.paste()
        else if terminalView.isFocused then terminalView.paste() else editFocused(_.paste(), _.paste())),
        typing("Select All", "Shortcut+A")(if terminalView.isFocused then terminalView.selectAll()
        else editFocused(_.selectAll(), _.selectAll())),
        Line,
        item("Find…", "Shortcut+F")(findInFile()),
        item("Find Next", "Shortcut+G")(findAgain(forward = true)),
        item("Find Previous", "Shortcut+Shift+G")(findAgain(forward = false)),
        item("Replace…", "Shortcut+R")(replaceInFile()),
        Line,
        item("Find in Files…", "Shortcut+Shift+F")(findInFiles()),
        item("Add Next Occurrence", "Shortcut+Alt+N")(inEditor(cursors.nextOccurrence())),
        item("Add Cursor Above", "Shortcut+Alt+Up")(inEditor(cursors.addLine(up = true))),
        item("Add Cursor Below", "Shortcut+Alt+Down")(inEditor(cursors.addLine(up = false))),
        item("Duplicate Line", "Shortcut+D")(onLines((code, from, to) => Some(LineEdit.duplicate(code, from, to)))),
        item("Delete Line", "Shortcut+Shift+K")(onLines((code, from, to) => Some(LineEdit.delete(code, from, to)))),
        item("Move Line Up", "Alt+Up")(onLines(LineEdit.move(_, _, _, up = true))),
        item("Move Line Down", "Alt+Down")(onLines(LineEdit.move(_, _, _, up = false)))
      ),
      "View" -> Vector(
        item("Start Page")(showStartPage()),
        item("Project", "Shortcut+1")(showSide("project")),
        item("Source Control", "Shortcut+2")(showSide("vcs")),
        item("Database")(if state.databaseEnabled.get() then showSide("database")
        else setStatus("Turn on Database in Settings → Modules")),
        item("Docker")(if state.dockerEnabled.get() then showSide("docker")
        else setStatus("Turn on Docker in Settings → Modules")),
        Line,
        item("AI Assistant", "Shortcut+3")(if !state.aiEnabled.get() || state.mode == PerformanceMode.Notepad then
          showAi()
        else toggleAi()),
        item("Console", "Shortcut+4")(bottomTabs.setVisible(!bottomTabs.isVisible)),
        Sub("Console Tab", consoleTabs.map(tab => console(tab.getText))),
        Line,
        Sub(
          "Theme",
          (Vector(
            "aivrelon",
            "System",
            "Prism",
            "Prism Light",
            "Graphite",
            "Light",
            "Ocean",
            "Rose",
            "Forest",
            "Contrast"
          ).map(name => name -> name) ++ active.themes.map(t => t.title -> t.key))
            .map((title, key) => item(title)(state.theme.set(key)))
        ),
        item("Lighter Theme")(appearance.changeDarkness(-10)),
        item("Darker Theme")(appearance.changeDarkness(10)),
        Sub(
          "Profile",
          PerformanceMode.values.toVector.map(mode => item(mode.title)(state.performance.set(mode.title)))
        ),
        Line,
        item("Split Editor", "Shortcut+Back Slash")(toggleSplit()),
        item("Line Hints")(toggleLineHints()),
        Line,
        item("Larger Text", "Shortcut+Equals")(resizeText(1)),
        item("Smaller Text", "Shortcut+Minus")(resizeText(-1)),
        item("Normal Text Size", "Shortcut+0")(state.fontSize.set("13")),
        Line,
        item("Full Screen", "Ctrl+Shortcut+F") {
          val stage = root.getScene.getWindow.asInstanceOf[Stage]; stage.setFullScreen(!stage.isFullScreen)
        }
      ),
      "Navigate" -> Vector(
        item("Search Files and Commands…", "Shortcut+K")(focusSearch()),
        item("Go to Line…", "Shortcut+L")(goToLine()),
        item("Go to Definition", "F12")(inEditor(goToDefinition())),
        item("Find Uses", "Shift+F12")(inEditor(findUses())),
        item("Who Calls This")(inEditor(showCallers())),
        item("Class Hierarchy")(inEditor(showRelatives())),
        item("Go to Related File", "Shortcut+Shift+R")(inEditor(openRelated())),
        item("About This Name", "F1")(inEditor(showDescription())),
        Line,
        item("Next File", "Shortcut+Alt+Right")(switchTab(1)),
        item("Previous File", "Shortcut+Alt+Left")(switchTab(-1)),
        Line,
        item("Next Problem", "F2")(nextProblem()),
        Line,
        item("Recent Files…", "Shortcut+E")(openRecent()),
        item("Toggle Bookmark", "Shortcut+Shift+M")(inEditor(toggleBookmark())),
        item("Bookmarks…", "Shortcut+Shift+J")(showBookmarks())
      ),
      "Code" ->
        (Vector(
          // Ctrl+Space stays with the editor: macOS may use it to switch the keyboard.
          item("Complete Code")(inEditor(showCompletions())),
          item("Quick Fix", "Alt+Enter")(inEditor(applyQuickFix())),
          item("Reformat Code", "Ctrl+Shortcut+L")(inEditor(reformat())),
          Line,
          item("Comment Lines", "Shortcut+Slash")(inEditor(commentLines())),
          Line,
          item("Organize Imports", "Shortcut+Alt+O")(inEditor(imports.organize())),
          item("Add Missing Imports")(inEditor(imports.addMissing())),
          item("Remove Unused Imports")(inEditor(imports.removeUnused())),
          item("Expand Star Imports")(inEditor(imports.expandStars())),
          item("Fold or Open Imports", "Shortcut+Period")(inEditor(imports.toggle())),
          item("Fold or Open Block", "Shortcut+Shift+Period")(inEditor(imports.toggleBlock())),
          item("Open All Blocks")(inEditor(imports.openBlocks())),
          Line,
          item("Analyze Code")(analysis.now())
        ) ++ LanguageSupport.all.filter(_.diagnostics.compilerCheck.nonEmpty).map(one =>
          item(s"Check ${one.language.title} Project")(analysis.check(one.language))
        ) ++ Vector(
          item("Inspections…")(showInspections()),
          item("Find Duplicates…")(findDuplicates())
        ) ++ LanguageSupport.all.flatMap(_.diagnostics.projectChecks).map(checks =>
          item(s"Install ${checks.name} Checks")(analysis.install(checks))
        ) ++ Vector(
          Line,
          item("Ask AI About Selection")(sendSelectionToAi())
        )),
      "Refactor" -> Vector(
        item("Rename…", "Shift+F6")(if fileTree.isFocused then treeMenu.rename() else inEditor(renameInFile())),
        item("Refactor This…")(inEditor(refactorThis())),
        item("Safe Delete Method")(inEditor(safeDelete())),
        item("Change Signature…")(inEditor(changeSignature())),
        item("Ask AI to Refactor Selection") {
          sendSelectionToAi()
          if selectedCode.nonEmpty then
            aiInput.setText(
              "Refactor the selected code: make it simpler and clearer without changing what it does. Explain the changes."
            )
        }
      ),
      "Build" ->
        (Vector(
          item("Build Project", "Shortcut+B")(buildWith(BuildTask.Build)),
          item("Run Tests")(buildWith(BuildTask.Test)),
          item("Clean")(buildWith(BuildTask.Clean)),
          Line,
          item("Stop Build") {
            if activeBuild.isEmpty then setStatus("No build is running")
            activeBuild.foreach(_.cancel())
            activeBuild = None
          },
          item("Build Settings")(showSide("build"))
        ) ++
          (if project.exists(open => SelfBuild.isAivrelon(open.root)) then
             Vector(Line, item("Build and Restart aivrelon…")(buildAndRestart()))
           else Vector.empty[MenuEntry])),
      "Run" -> Vector(
        item("Run", "Ctrl+R")(runs.run(launcher.current())),
        item("Send HTTP Request", "Shortcut+Enter")(sendHttpRequest()),
        item("Run Another Program…")(launcher.withMain(ask = true)),
        item("Edit Services…")(runs.edit()),
        item("Show Running Services")(showRuns()),
        Line,
        item("Run Tests", "Shortcut+Alt+T")(runTests(None, None)),
        item("Run Tests of This File")(runTests(None, project.flatMap(_.paths.get(currentFile)))),
        item("Run Tests with Coverage")(runTests(None, None, coverage = true)),
        Line,
        item("Run Scala Worksheet")(launcher.worksheet()),
        item("Debug", "Ctrl+D")(debuggers.start()),
        item("Debug in Browser…")(launcher.inBrowser()),
        item("Pause or Resume Debugging")(debuggers.pauseOrResume()),
        item("Step Over", "F8")(debuggers.step()),
        item("Step Into", "F7")(debugger.step(_.into())),
        item("Step Out", "Shift+F8")(debugger.step(_.out())),
        item("Stop Debugging")(debuggers.stop()),
        item("Toggle Breakpoint", "Shortcut+F8")(inEditor(debuggers.toggleBreakpoint())),
        item("Breakpoint Condition…", "Shortcut+Shift+F8")(inEditor(if project.nonEmpty then
          imports.editCondition(codeArea.getCurrentParagraph)))
      ),
      "Tools" ->
        (Vector(
          item("Proposed Changes…")(showProposals()),
          item("Feature Passport…")(showPassport()),
          item("Flight Recorder…")(showFlight()),
          item("Agents and Battle…")(showBattle()),
          item("Live Backend Map…")(showTraces()),
          item("Workflows…")(showWorkflows()),
          item("Issue to Pull Request…")(showPipeline()),
          item("Swarm…")(showSwarm()),
          item("Project Recipes…")(showRecipes()),
          Line
        ) ++ LanguageSupport.all.flatMap(one => one.diagnostics.download.map(one.language -> _)).map((language, help) =>
          item(s"Install ${help.title}…")(if !offerHelp(language) then
            setStatus(s"${help.name} code help is installed"))
        ) ++ Vector(
          Sub("Plugin Commands", if pluginItems.isEmpty then nothing("No Plugin Commands") else pluginItems),
          item("Plugins…")(openConstructor("Plugins")),
          Line,
          item("AI Setup…")(openConstructor("AI Setup")),
          item("AI Access…")(openConstructor("AI Access")),
          item("Local AI…")(localSettings(root.getScene.getWindow)),
          item("Check AI Programs") { showAi(); checkCliVersions() }
        )),
      "Git" -> Vector(
        item("Commit…")(vcs.writeCommit()),
        item("Amend Last Commit")(vcs.amendNow()),
        item("Resolve Conflicts…")(vcs.resolveNow()),
        Line,
        item("Pull")(vcs.pullNow()),
        item("Pull with Rebase")(vcs.pullRebaseNow()),
        item("Push")(vcs.pushNow()),
        item("Fetch")(vcs.fetchNow()),
        Line,
        item("New Branch…")(vcs.startBranch()),
        item("Cherry-Pick…")(vcs.cherryPickNow()),
        item("Stash Changes")(vcs.stashNow()),
        item("Unstash Latest Changes")(vcs.unstashNow()),
        item("Pull Requests")(showConsole("Pull requests")),
        item("Git Log")(showConsole("Git")),
        item("Annotate Lines")(toggleAnnotations()),
        Line,
        item("Clone Repository…")(vcs.cloneDialog())
      ),
      "Window" -> Vector(
        item("Editor Focus", "Shortcut+Shift+F12")(toggleEditorFocus()),
        Line,
        anywhere("Minimize", "Shortcut+M")(root.getScene.getWindow.asInstanceOf[Stage].setIconified(true)),
        anywhere("Zoom") {
          val stage = root.getScene.getWindow.asInstanceOf[Stage]; stage.setMaximized(!stage.isMaximized)
        }
      ),
      "Help" -> Vector(
        item("Keyboard Shortcuts")(showShortcuts()),
        item("About aivrelon")(showAbout())
      )
    )

  /** Runs an editor command in the place of the cursor: the code, the AI request, the search or a field of another
    * window. With `otherwise` it reaches the code when the cursor is in no text at all.
    */
  private[forge] def editFocused(
    field: TextInputControl => Unit,
    code: org.fxmisc.richtext.GenericStyledArea[?, ?, ?] => Unit,
    otherwise: Boolean = false
  ): Unit =
    focusedText match
      case Some(input: TextInputControl)                              => field(input)
      case Some(area: org.fxmisc.richtext.GenericStyledArea[?, ?, ?]) => code(area)
      case _ => if otherwise && otherWindow.isEmpty && codeArea.isEditable then code(codeArea)
  private[forge] def focusedText: Option[javafx.scene.Node] =
    Option(otherWindow.map(_.getScene).getOrElse(root.getScene).getFocusOwner).collect {
      case input: TextInputControl                              => input
      case area: org.fxmisc.richtext.GenericStyledArea[?, ?, ?] => area
      case box: ComboBox[?] if box.isEditable                   => box.getEditor
      case shell: TerminalView                                  => shell
    }

  /** Commands like Duplicate Line change the text without typing: they wait too while files are changed on disk. */
  private[forge] def inEditor(work: => Unit): Unit =
    if editorLocked then setStatus("Wait: files are being changed on disk")
    else if codeArea.isEditable && openedFiles.contains(currentFile) then work
    else setStatus("Open a file first")

  private[forge] def focusSearch(): Unit =
    search.requestFocus()
    search.selectAll()
  private[forge] def saveCurrent(): Unit =
    if project.nonEmpty && !editorTabs.getTabs.isEmpty then saveFile(currentFile, asked = true)
    else setStatus("Open a project folder to save files")
  private[forge] def saveAll(): Unit = project match
    case None       => setStatus("Open a project folder to save files")
    case Some(open) =>
      val changed = open.modified
      if changed.forall(saveFile(_, asked = true)) then
        setStatus(if changed.isEmpty then "Everything is saved"
        else s"Saved ${changed.size} file${if changed.size == 1 then "" else "s"}")
