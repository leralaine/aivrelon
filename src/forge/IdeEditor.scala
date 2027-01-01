package forge
import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, KeyEvent}
import javafx.scene.layout.*
import javafx.util.Duration
import org.fxmisc.richtext.CodeArea
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The editor, its outline, colours and problems. A part of the main window. */
private[forge] trait IdeEditor:
  app: ForgeIde =>

  private[forge] def createEditor(): VBox =
    editorTabs.getStyleClass.add("editor-tabs")
    editorTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS)
    breadcrumb.getStyleClass.add("breadcrumb")
    predictionLabel.getStyleClass.add("prediction")
    predictionLabel.setVisible(false)
    val predictionBar = HBox(10, breadcrumb, spacerHBox(), predictionLabel)
    // The way to the file stays above the code; a suggestion of the next edit stands beside it.
    predictionBar.visibleProperty().bind(breadcrumb.textProperty().isNotEmpty.or(predictionLabel.visibleProperty()))
    predictionBar.managedProperty().bind(predictionBar.visibleProperty())
    predictionBar.setAlignment(Pos.CENTER_LEFT)
    predictionBar.getStyleClass.add("prediction-bar")
    codeArea.getStyleClass.add("code-area")
    drawGutter()
    codeArea.textProperty().addListener((_, _, _) => if annotating then annotatePause.playFromStart())
    annotatePause.setOnFinished(_ => annotate())
    val scroller = new org.fxmisc.flowless.VirtualizedScrollPane[CodeArea](codeArea)
    notice.getStyleClass.add("editor-notice")
    notice.setAlignment(Pos.CENTER_LEFT)
    notice.setVisible(false)
    notice.setManaged(false)
    findBar.query.textProperty.addListener((_, _, now) => if now.nonEmpty && !findBar.lineMode then searched = now)
    val editorShell = VBox(notice, predictionBar, findBar.pane, scroller)
    editorShell.getStyleClass.add("editor-shell")
    VBox.setVgrow(scroller, Priority.ALWAYS)
    hintLabel.getStyleClass.add("line-hint")
    hintLabel.setManaged(false)
    hintLabel.setVisible(false)
    hintLayer.setMouseTransparent(true)
    editorArea.getChildren.setAll(editorShell, hintLayer)
    codeArea.currentParagraphProperty().addListener((_, _, _) => refreshHint())
    codeArea.textProperty().addListener((_, _, _) => refreshHint())
    codeArea.estimatedScrollYProperty().addListener((_, _, _) => refreshHint())
    codeArea.estimatedScrollXProperty().addListener((_, _, _) => refreshHint())
    hintPause.setOnFinished(_ => showHint())
    val box = VBox(editorTabs, editorArea)
    VBox.setVgrow(editorArea, Priority.ALWAYS)
    box.getStyleClass.add("editor-workspace")
    box

  private[forge] def configureEditor(): Unit =
    codeArea.pasted = cursors.paste
    // The cross of a tab is 8 by 9 points, and in the window the skin kept its button that small whatever size was
    // asked for (a test window gave 24, the real one did not). So the row of tabs takes a press in the square of 24
    // around a cross itself and closes that tab (aivrelon-137).
    def closeAt(event: javafx.scene.input.MouseEvent): Option[Tab] =
      if event.getButton != javafx.scene.input.MouseButton.PRIMARY then None
      else
        editorTabs.lookupAll(".tab-close-button").asScala.iterator
          .filter(close => close.isVisible && close.getScene != null)
          .find { close =>
            val box = close.localToScene(close.getLayoutBounds)
            (event.getSceneX - box.getCenterX).abs <= 12 && (event.getSceneY - box.getCenterY).abs <= 12
          }
          .flatMap(close =>
            Iterator.iterate(close.getParent)(_.getParent).takeWhile(_ != null)
              .flatMap(node => Option(node.getProperties.get(classOf[Tab])).collect { case tab: Tab => tab })
              .nextOption()
          )
          .filter(_.isClosable)
    editorTabs.addEventFilter(
      javafx.scene.input.MouseEvent.MOUSE_PRESSED,
      event => if closeAt(event).nonEmpty then event.consume()
    )
    editorTabs.addEventFilter(
      javafx.scene.input.MouseEvent.MOUSE_RELEASED,
      event =>
        closeAt(event).foreach { tab =>
          event.consume()
          closeTab(tab)
        }
    )
    editorTabs.getSelectionModel.selectedItemProperty().addListener((_, _, tab) =>
      if !switching && tab != null && tab.getUserData != currentFile then
        openFile(tab.getUserData.asInstanceOf[SourceFile])
    )
    codeArea.caretPositionProperty().addListener((_, _, _) => updateCursor())
    changePause.setOnFinished(_ => pluginEvent("changed", changedBy))
    selectionPause.setOnFinished(_ => pluginEvent("selection"))
    codeArea.selectedTextProperty().addListener((_, _, _) =>
      if !updatingEditor && pluginWants("selection") then selectionPause.playFromStart()
    )
    codeArea.textProperty().addListener((_, _, text) =>
      textVersion += 1
      if !updatingEditor then
        // A plugin does not hear about its own edit, otherwise it could answer itself forever.
        changedBy = editingPlugin
        if pluginWants("changed") then changePause.playFromStart()
      if !updatingEditor then currentFile.code = text
      if !updatingEditor && coverage.nonEmpty && coverageHere != coverageDrawn then drawGutter()
      if side.exists(_._1.file.contains(currentFile)) then sidePause.playFromStart()
      if !updatingEditor && project.nonEmpty then markTabs()
      if !updatingEditor then
        generation += 1
        updatePrediction()
        scheduleHighlight()
        scheduleDiagnostics()
    )
    codeArea.caretPositionProperty().addListener((_, _, _) => updatePrediction())
    codeArea.plainTextChanges().subscribe(change =>
      if !updatingEditor then Platform.runLater(() => completeWhileTyping(change.getInserted))
    )
    codeArea.plainTextChanges().subscribe(change =>
      if !fillingSnippet && snippet.exists(session =>
          !session.changed(change.getPosition, change.getRemoved.length, change.getInserted.length)
        )
      then snippet = None
    )
    codeArea.addEventFilter(
      KeyEvent.KEY_PRESSED,
      event =>
        val lines = menus.flatMap(_._2).collect {
          case MenuEntry.Sub(_, entries) => entries; case entry => Vector(entry)
        }.flatten
          .collect {
            // Go to Line too: on a Mac its key did not reach the menu from the editor (aivrelon-137).
            case item @ MenuEntry.Item(title, _, _, _, _)
                if title.endsWith("Line") || title.startsWith("Move Line") || title == "Go to Line…" =>
              item
          }
        if Keymap.run(lines, event, menuKeys.allows, true) then event.consume()
    )
    codeArea.addEventFilter(
      KeyEvent.KEY_PRESSED,
      event =>
        snippet.foreach { session =>
          if event.getCode == KeyCode.TAB && !event.isShortcutDown && !event.isAltDown then
            nextField(session, forward = !event.isShiftDown)
            event.consume()
          else if event.getCode == KeyCode.ESCAPE then snippet = None
        }
    )
    // Tab follows .editorconfig. Without it the key does what it always did.
    codeArea.addEventFilter(
      KeyEvent.KEY_PRESSED,
      event =>
        if event.getCode == KeyCode.TAB && !event.isConsumed && !event.isShortcutDown && !event.isAltDown &&
          !event.isControlDown && predicted.isEmpty && !completionList.showing && codeArea.isEditable
        then
          project.flatMap(_.paths.get(currentFile)).flatMap(EditorConfig.of(_).indent).foreach { unit =>
            if oneLineSelection.isEmpty && codeArea.getSelectedText.contains('\n') || event.isShiftDown then
              onLines((code, from, to) => Some(LineEdit.indent(code, from, to, unit, back = event.isShiftDown)))
            else codeArea.replaceSelection(unit)
            event.consume()
          }
    )
    codeArea.addEventFilter(
      KeyEvent.KEY_PRESSED,
      event =>
        if event.getCode == KeyCode.ENTER && !event.isConsumed && !event.isShiftDown && !event.isShortcutDown &&
          !event.isAltDown && !event.isControlDown && !completionList.showing && !cursors.active && codeArea.isEditable
        then
          val selection = codeArea.getSelection
          val unit = project.flatMap(_.paths.get(currentFile)).flatMap(EditorConfig.of(_).indent).getOrElse("    ")
          val (inserted, caret) = LineEdit.newline(
            editorText,
            selection.getStart,
            selection.getEnd,
            unit,
            // Where blocks fold by indent, a line that ends with `:` opens one.
            LanguageSupport.of(currentFile.language).folding == Folding.Indent
          )
          codeArea.replaceText(selection.getStart, selection.getEnd, inserted)
          codeArea.moveTo(selection.getStart + caret)
          codeArea.requestFollowCaret()
          event.consume()
    )
    if PlatformTools.mac then
      codeArea.addEventFilter(
        KeyEvent.KEY_PRESSED,
        event =>
          if !event.isControlDown then
            import org.fxmisc.richtext.NavigationActions.SelectionPolicy
            val policy = if event.isShiftDown then SelectionPolicy.ADJUST else SelectionPolicy.CLEAR
            val move: Option[() => Unit] = event.getCode match
              case KeyCode.LEFT if event.isShortcutDown && !event.isAltDown  => Some(() => codeArea.lineStart(policy))
              case KeyCode.RIGHT if event.isShortcutDown && !event.isAltDown => Some(() => codeArea.lineEnd(policy))
              case KeyCode.UP if event.isShortcutDown && !event.isAltDown    => Some(() => codeArea.start(policy))
              case KeyCode.DOWN if event.isShortcutDown && !event.isAltDown  => Some(() => codeArea.end(policy))
              case KeyCode.LEFT if event.isAltDown && !event.isShortcutDown  =>
                Some(() => codeArea.wordBreaksBackwards(2, policy))
              case KeyCode.RIGHT if event.isAltDown && !event.isShortcutDown =>
                Some(() => codeArea.wordBreaksForwards(2, policy))
              case _ => None
            move.foreach { run =>
              completionList.hide()
              run()
              codeArea.requestFollowCaret()
              event.consume()
            }
      )
    codeArea.addEventHandler(
      KeyEvent.KEY_PRESSED,
      event =>
        if event.getCode == KeyCode.SPACE && event.isControlDown then
          showCompletions()
          event.consume()
        else if event.getCode == KeyCode.TAB && predicted.nonEmpty then
          codeArea.insertText(codeArea.getCaretPosition, predicted.get)
          predicted = None
          predictionLabel.setVisible(false)
          event.consume()
        else if event.getCode == KeyCode.ESCAPE then
          completionPause.stop()
          completionList.refused = codeArea.getCaretPosition -
            codeArea.getText(0, codeArea.getCaretPosition).reverseIterator.takeWhile(wordPart).length
          predicted = None
          predictionLabel.setVisible(false)
    )
    val menu = ContextMenu()
    val runEntry = MenuItem()
    val runSeparator = SeparatorMenuItem()
    runEntry.setOnAction(_ => launcher.current())
    menu.setOnShowing(_ =>
      val running = LanguageSupport.of(currentFile.language).running
      val enabled = state.languageEnabled(currentFile.language) &&
        (running.runnable(currentFile) || running.byBuild(None, launcher.models))
      runEntry.setText("▶  Run " + currentFile.name)
      runEntry.setVisible(enabled)
      runSeparator.setVisible(enabled)
    )
    menu.getItems.addAll(runEntry, runSeparator)
    val sendSelection = MenuItem("Ask AI about selection")
    sendSelection.setOnAction(_ => sendSelectionToAi())
    val autoImport = MenuItem("Add Missing Imports")
    autoImport.setOnAction(_ => imports.addMissing())
    val organize = MenuItem("Organize Imports")
    organize.setOnAction(_ => imports.organize())
    val removeUnused = MenuItem("Remove Unused Imports")
    removeUnused.setOnAction(_ => imports.removeUnused())
    val quickFix = MenuItem("Quick Fix")
    quickFix.setOnAction(_ => applyQuickFix())
    val breakpoint = MenuItem("Toggle breakpoint on current line")
    breakpoint.setOnAction(_ => debuggers.toggleBreakpoint())
    val condition = MenuItem("Breakpoint condition...")
    condition.setOnAction(_ => if project.nonEmpty then imports.editCondition(codeArea.getCurrentParagraph))
    menu.getItems.addAll(
      sendSelection,
      SeparatorMenuItem(),
      autoImport,
      organize,
      removeUnused,
      SeparatorMenuItem(),
      quickFix,
      breakpoint,
      condition
    )
    codeArea.setContextMenu(menu)

  /** No colours, checks or hints: in the Notepad profile, and for a file too large for them. */
  private[forge] def plain: Boolean = state.mode == PerformanceMode.Notepad || codeArea.getLength > Project.plainFrom

  private[forge] def openFile(requested: SourceFile): Unit =
    // The project's own one for this file: an equal copy, left from before a reload, has no text and would show an empty editor.
    val file = project.flatMap(p => p.paths.get(requested).flatMap(path => p.at(path).toOption)).getOrElse(requested)
    // Too large for the editor: shown read only, line by line from the disk.
    val large = project.flatMap(_.paths.get(file)).filter(LargeFile.wanted)
    if large.nonEmpty then
      LargeFile.show(large.get, file.name, ui)
      selectCurrent()
      return
    try project.foreach(_.load(file))
    catch
      case e: Exception =>
        setStatus("Cannot open " + file.name + " · " + e.getMessage)
        selectCurrent()
        return
    if file == currentFile && openedFiles.contains(file) then return
    codeArea.setEditable(true)
    currentFile = file
    openedFiles += file
    places.opened(file.name)
    val tab = editorTabs.getTabs.asScala.find(_.getUserData == file).getOrElse {
      val created = Tab(shortName(file))
      created.setUserData(file)
      created.setTooltip(Tooltip(file.name))
      created.setOnCloseRequest(e =>
        if !confirmChanges(Vector(file).filter(f => project.exists(_.dirty(f)))) then e.consume()
      )
      created.setGraphic(FileIcons(file.name))
      created.setOnClosed(_ =>
        if side.exists(_._1.file.contains(file)) then closeSide()
        openedFiles -= file
        rememberSession()
        imports.fileClosed(file.name)
        project.flatMap(_.paths.get(file)).foreach(help.closed)
        project.foreach(_.release(file))
        editorTabs.getTabs.forEach(t => t.setClosable(editorTabs.getTabs.size > 1))
      )
      editorTabs.getTabs.add(created)
      editorTabs.getTabs.forEach(t => t.setClosable(editorTabs.getTabs.size > 1))
      created
    }
    editorTabs.getSelectionModel.select(tab)
    rememberSession()
    selectCurrent()
    generation += 1
    updatingEditor = true
    snippet = None
    codeArea.replaceText(file.code)
    updatingEditor = false
    codeArea.moveTo(0)
    imports.fileShown()
    if coverage.nonEmpty || coverageDrawn.nonEmpty then drawGutter()
    codeArea.requestFollowCaret()
    codeArea.getUndoManager.forgetHistory()
    language.setText(file.language.title)
    showFormat(file)
    updateCursor()
    updateRelated()
    breadcrumb.setText((projectName +: file.name.split('/').toVector).mkString("  ›  "))
    hideStartPage()
    selectedCode = None
    exactProblems = None
    lintProblems = Vector.empty
    problemUnderlines = Vector.empty
    scheduleHighlight()
    scheduleDiagnostics()
    showNotice()
    setStatus("Opened " + file.name)
    changePause.stop()
    pluginEvent("opened")

  /** What the outline shows now; the list is made again only when this changes. */
  private[forge] var outlined = Vector.empty[(String, Int)]
  private[forge] val outlinePause = javafx.animation.PauseTransition(Duration.millis(250))
  private[forge] def refreshOutline(): Unit =
    // Another file at once, typing after a pause.
    if currentFile != outlineOf then
      outlinePause.stop()
      readOutline()
    else outlinePause.playFromStart()
  private[forge] var outlineOf: SourceFile | Null = null
  private[forge] def readOutline(): Unit =
    val opened = currentFile
    if opened != outlineOf then
      outlineOf = opened
      showOutline(Vector.empty)
    if plain then showOutline(Vector.empty)
    else
      val (text, ticket) = (editorText, generation)
      InBackground(Outline.of(opened.name, text)) { found =>
        // An answer about an older text is dropped: the newer one is on its way.
        if ticket == generation && currentFile == opened then showOutline(found.getOrElse(Vector.empty))
      }
  private[forge] def showOutline(found: Vector[(String, Int)]): Unit =
    if found != outlined then
      outlined = found
      outline.getChildren.clear()
      found.foreach { case (name, index) =>
        val jump = button(
          name,
          "related-file",
          () =>
            codeArea.moveTo(index, 0)
            codeArea.requestFollowCaret()
            codeArea.requestFocus()
        )
        jump.setGraphic(label("ƒ", "symbol"))
        outline.getChildren.add(jump)
      }
    outlineToggle.setVisible(found.nonEmpty)
    outlineToggle.setManaged(found.nonEmpty)

  private[forge] def updateCursor(): Unit =
    cursor.setText(s"Ln ${codeArea.getCurrentParagraph + 1}, Col ${codeArea.getCaretColumn + 1}")

  private[forge] def updateRelated(): Unit =
    related.getChildren.clear()
    related.getChildren.add(label("Project files", "row-title"))
    files.filter(f => f != currentFile && state.languageEnabled(f.language)).take(3).foreach(f =>
      val item = button(shortName(f), "related-file", () => openFile(f))
      item.setGraphic(FileIcons(f.name))
      related.getChildren.add(item)
    )

  private[forge] lazy val imports: EditorImports = EditorImports(
    codeArea,
    state,
    new EditorImports.Ide:
      def file: SourceFile = currentFile
      def loading: Boolean = updatingEditor
      def filling: Boolean = snippet.nonEmpty
      def status(text: String): Unit = setStatus(text)
      override def canStop: Boolean = debuggers.debuggable(currentFile)
      override def breakpoint(line: Int, on: Boolean): Unit =
        project.flatMap(_.paths.get(currentFile)).foreach(debugger.point(_, line, on))
      override def condition(line: Int, text: Option[String]): Unit =
        project.flatMap(_.paths.get(currentFile)).foreach(debugger.condition(_, line, text))
      override def askCondition(line: Int, now: String): Option[String] =
        val hint = LanguageSupport.of(currentFile.language).debugging.fold("any expression, like count > 3")(
          _.conditionHint
        )
        ui.prompt(s"Stop at line ${line + 1} only when…", hint, "Set", now)
      override def exact(text: String, only: String => Boolean) = help.missing(text, only)
      override def tidy(removeOnly: Boolean)(done: Vector[TextEdit] => Unit): Boolean = help.organize(removeOnly)(done)
      def dress(box: javafx.scene.Parent): Unit =
        box.getStylesheets.setAll(root.getScene.getStylesheets)
        box.setStyle(appearance.tokens)
  )

  /** The text of the editor, put together once for a change: `getText` builds it anew from every line each time. */
  private[forge] def editorText: String = codeArea.textProperty().getValue

  private var coloured = false
  private lazy val colouring = Tasks.Latest(urgent = true)
  private lazy val checking = Tasks.Latest(urgent = true)
  private[forge] def scheduleHighlight(): Unit =
    val ticket = generation
    if plain then
      // Only what was coloured needs clearing: doing it anyway goes through the whole file at every key.
      if coloured then codeArea.clearStyle(0, codeArea.getLength)
      coloured = false
    else
      val (text, name, kind) = (editorText, currentFile.name, currentFile.language)
      val found = analyzerProblems.filter(_.file.contains(name))
      // The names are looked through beside the window, with the colours. A text that is already older is not coloured.
      val rules = moduleSyntax.get(name.split('.').last.toLowerCase)
      val marks = problemUnderlines ++ findMarks.map((from, to) => (from, to, "find-match"))
      colouring { _ =>
        val spans = SyntaxHighlighter.spans(name, kind, text, rules)
        Naming.marked(
          Naming.overlay(
            spans,
            Naming.withAnalyzer(Naming.hits(text, kind, name).map(hit => (hit.from, hit.to)), text, found),
            text.length
          ),
          marks,
          text.length
        )
      } { made =>
        made.foreach { spans =>
          if ticket == generation then
            coloured = true
            // Only the part that got other colours is given to the editor: the rest is not laid out again.
            if spans.length == codeArea.getLength then
              SyntaxHighlighter.changed(codeArea.getStyleSpans(0, spans.length), spans)
                .foreach((from, to) => codeArea.setStyleSpans(from, spans.subView(from, to)))
            else codeArea.setStyleSpans(0, spans)
        }
      }

  private[forge] def scheduleDiagnostics(): Unit =
    refreshOutline()
    if !plain then help.changed()
    lintPause.playFromStart()
    val ticket = generation
    val text = editorText
    val (name, kind) = (currentFile.name, currentFile.language)
    if plain then
      checking.cancel()
      plainProblems = Vector.empty
      showProblems()
    else
      checking(_ =>
        // Whether its code help is unpacked walks folders, so it is asked here, once a language.
        val unpacked = LanguageSupport.of(kind).diagnostics.download.filter(_ => !helpKnown(kind)).map(help =>
          kind -> help.installed(JvmHelp.home)
        )
        (CheckerState.look(name, kind, text), unpacked)
      ) { found =>
        if ticket == generation then
          found.foreach { case ((problems, checker), unpacked) =>
            unpacked.foreach(helpHere += _)
            plainProblems = problems
            plainChecker = checker
            showProblems()
          }
      }

  /** What aivrelon sees by itself: brackets and quotes. */
  private[forge] var plainProblems = Vector.empty[Diagnostic]

  /** The places of the problems of the open file, underlined over the colours of the code: an error is not told by the
    * colour of its line alone (aivrelon-137).
    */
  private[forge] var problemUnderlines = Vector.empty[(Int, Int, String)]

  /** Who found `plainProblems`: the parser of the compiler ("javac"), "aivrelon" where only brackets and quotes are
    * looked at.
    */
  private[forge] var plainChecker = "aivrelon"

  /** Who looks at the file in front now. */
  private[forge] def checkerSeen: CheckerState.Seen =
    val language = currentFile.language
    val downloaded = LanguageSupport.of(language).diagnostics.download.nonEmpty
    CheckerState.Seen(
      language,
      plainChecker,
      server = exactProblems.nonEmpty,
      // Until it is known, nothing is said about it.
      installed = downloaded && helpHere.getOrElse(language, true),
      later = helpLater(language),
      notepad = state.mode == PerformanceMode.Notepad,
      large = plain && state.mode != PerformanceMode.Notepad
    )

  /** What the program of the language says. It knows more, so then the others are not needed. */
  private[forge] var exactProblems = Option.empty[Vector[ServerProblem]]
  private[forge] var lintProblems = Vector.empty[Diagnostic]
  private[forge] var linting = Option.empty[ToolRun]
  private[forge] val lintPause = javafx.animation.PauseTransition(Duration.millis(900))

  /** The analyzer looks at the open file while it is written, where its language asks for that; the other files of the
    * same reader tell it what the names are.
    */
  private lazy val analyzing = Tasks.Latest(urgent = true)

  /** What the last look saw: the same texts give the same answer, so they are not read and parsed again. */
  private var analyzed = Option.empty[(Any, Vector[Diagnostic])]
  private[forge] def analyzeOpenFile(): Unit =
    val opened = currentFile
    val reader = LanguageSupport.of(opened.language).diagnostics
    def same(file: SourceFile) = LanguageSupport.of(file.language).diagnostics.analyzer == reader.analyzer
    if !plain && project.nonEmpty && reader.live && state.languageEnabled(opened.language) then
      val text = editorText
      val others = files.filter(file => file != opened && (same(file) || OpenInView.isSettings(file.name)))
      // A very large project is read only when Analyze Code is asked for.
      if others.size <= 1500 then
        // What is in memory is taken here; the rest is read from the disk beside the window.
        val known = others.map(file => file -> project.flatMap(_.loaded(file)))
        val open = project
        val paths = open.map(_.paths).getOrElse(Map.empty)
        val last = analyzed
        analyzing { _ =>
          // A file that is not held in memory counts as the same while its time and size are.
          val key = (
            opened.name,
            text,
            known.map((file, code) => (file.name, code.getOrElse(paths.get(file).fold("")(ProjectIndex.stamp))))
          )
          last.filter(_._1 == key).getOrElse {
            val sources = Analyzer.Source(opened.name, opened.language, text) +: known.map((file, code) =>
              Analyzer.Source(
                file.name,
                file.language,
                code.getOrElse(open.flatMap(found => Try(found.peek(file)).toOption).getOrElse(""))
              )
            )
            (key, Analyzer.find(sources).filter(_.file.contains(opened.name)))
          }
        } { made =>
          made.foreach(found => analyzed = Some(found))
          val found = made.map(_._2)
          if currentFile == opened && editorText == text then
            val now = analyzerProblems.filterNot(_.file.contains(opened.name)) ++ found.getOrElse(Vector.empty)
            if now != analyzerProblems then
              analyzerProblems = now
              showProblems()
              scheduleHighlight()
        }

  /** The linter of the open file's language looks at the open text. Nothing is written to the disk. */
  private[forge] def lint(): Unit =
    val file = project.flatMap(_.paths.get(currentFile))
    if !plain && file.nonEmpty then
      LanguageSupport.of(currentFile.language).diagnostics.linter.foreach {
        case Linter.Ruff   => ruff(file.get)
        case Linter.Eslint => eslint(file.get)
      }

  /** Ruff of the project checks. */
  private def ruff(file: Path): Unit = if project.nonEmpty && PythonHelp.tool("ruff").nonEmpty then
    val (text, opened, root) = (editorText, currentFile, project.get.root)
    InBackground(PythonHelp.lint(root, file, text)) { found =>
      // An answer about an older text is dropped: the newer one is on its way.
      if currentFile == opened && editorText == text then
        lintProblems = found.getOrElse(Vector.empty)
        showProblems()
    }

  /** ESLint of the file's Node.js package, when the project is trusted. */
  private def eslint(file: Path): Unit =
    val node = NodeProject.of(nodes, file).filter(found =>
      Checks.linted(found.folder) && project.exists(open => trust.trusted(open.root))
    )
    node.flatMap(_.tool("eslint", "eslint")).foreach { program =>
      if linting.nonEmpty then lintPause.playFromStart()
      else
        val (text, opened) = (editorText, currentFile)
        Try(ToolRun(
          Vector(
            "node",
            program.toString,
            "--stdin",
            "--stdin-filename",
            file.toString,
            "--format",
            "json",
            "--no-warn-ignored"
          ),
          node.get.folder,
          Some(text),
          minutes = 1
        )).foreach { tool =>
          linting = Some(tool)
          InBackground(Checks.eslint(node.get.folder, tool.result().output)) { found =>
            linting = None
            if currentFile == opened then
              if editorText != text then lintPause.playFromStart()
              else
                lintProblems = found.getOrElse(Vector.empty).map(_.copy(file = None))
                showProblems()
          }
        }
    }
  private[forge] def showProblems(): Unit =
    diagnostics = exactProblems match
      case Some(found) if state.mode != PerformanceMode.Notepad =>
        found.sortBy(item => (item.severity, item.from.line)).map(item =>
          Diagnostic(
            item.from.line + 1,
            item.from.column + 1,
            item.message,
            "",
            None,
            Vector(if item.source == "ts" then "TS" else item.source, item.code).filter(_.nonEmpty).mkString(" "),
            item.severity > 1
          )
        )
      case _ => plainProblems
    // A fresh look at the open file replaces what the check of the whole project said about it.
    val elsewhere = (projectProblems ++ buildProblems).filter(item =>
      !item.file.contains(currentFile.name) || exactProblems.isEmpty
    ).distinctBy(item => (item.file, item.line, item.message))
    val here = if state.mode == PerformanceMode.Notepad then diagnostics
    else if exactProblems.nonEmpty then
      LanguageSupport.of(currentFile.language).diagnostics.merged(diagnostics, lintProblems)
    else diagnostics ++ lintProblems
    diagnostics = here
    // What the program of the language says about an unused name is not said twice.
    val named = if exactProblems.isEmpty then Set.empty[Int]
    else
      here.filter(found => found.message.contains("never used") || found.message.contains("not used")).map(_.line).toSet
    val fresh = analyzerProblems.filterNot(found =>
      found.file.contains(currentFile.name) && named(found.line) &&
        Inspections.of(found).exists(_.id.startsWith("unused"))
    )
    val shown = inspections.apply(here ++ elsewhere ++ fresh)
    def many(count: Int, one: String) = s"$count $one${if count == 1 then "" else "s"}"
    val errors = shown.count(!_.warning)
    diagnosticSummary.setText(if shown.isEmpty then "✓    No issues detected"
    else
      "⚠    " + Vector(
        Option.when(errors > 0)(many(errors, "error")),
        Option.when(shown.size > errors)(many(shown.size - errors, "warning"))
      ).flatten.mkString(", "))
    if problemsList.getItems.asScala.toVector != shown then problemsList.getItems.setAll(shown*)
    val seen = checkerSeen
    problemsEmpty.setText(CheckerState.empty(seen))
    CheckerState.notice(seen).foreach(checkerWords.setText)
    checkerNotice.setVisible(CheckerState.notice(seen).nonEmpty)
    showFixable()
    val text = editorText
    val underlines = diagnostics.flatMap(item =>
      ProblemText.range(text, item.line, item.column).map((from, to) =>
        (from, to, if item.warning then "warning-underline" else "error-underline")
      )
    ).distinct
    if underlines != problemUnderlines then
      problemUnderlines = underlines
      scheduleHighlight()
    imports.showErrors(
      diagnostics.filterNot(_.warning).map(_.line - 1).toSet,
      diagnostics.groupBy(_.line - 1).view.mapValues(found =>
        found.map(_.message).distinct.mkString("\n") -> found.forall(_.warning)
      ).toMap
    )
