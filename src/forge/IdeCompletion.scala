package forge
import javafx.util.Duration
import java.nio.file.Path

/** Completion, snippets and quick fixes. A part of the main window. */
private[forge] trait IdeCompletion:
  app: ForgeIde =>

  private[forge] def updatePrediction(): Unit =
    // Only the line of the cursor matters, and it is asked for at every move.
    predicted = if plain then None else CompletionEngine.predict(currentFile.language, lineBeforeCaret)
    predictionLabel.setText(predicted.map(text => "TAB  " + text.replace("\n", "↵").take(46)).getOrElse(""))
    predictionLabel.setVisible(predicted.nonEmpty)

  private def lineBeforeCaret: String =
    codeArea.getParagraph(codeArea.getCurrentParagraph).getText.take(codeArea.getCaretColumn)

  private[forge] lazy val completionList = CompletionList(
    codeArea,
    box => {
      box.getStylesheets.setAll(root.getScene.getStylesheets)
      box.setStyle(themeTokens)
    },
    insertCompletion
  )
  private[forge] def wordPart(char: Char): Boolean = char.isLetterOrDigit || char == '_' || char == '$'

  /** `typed` is true when nobody asked and the list came by itself. */
  private[forge] var spring = Option.empty[(Path, Vector[SpringSettings.Setting])]
  private[forge] var springReading = Option.empty[Path]
  private[forge] def springFile: Boolean = project.nonEmpty && SpringSettings.isFile(currentFile.name)

  /** Settings of Spring are read from its jars once for a project, away from the window. */
  private[forge] def completeSpring(typed: Boolean): Unit = project.foreach { open =>
    spring.filter(_._1 == open.root) match
      case Some((_, settings)) =>
        SpringSettings.complete(settings, currentFile.name, editorText, codeArea.getCaretPosition) match
          case Some((from, words)) if words.nonEmpty =>
            completionList.show(words, from, char => char.isLetterOrDigit || "_.-[]".contains(char))
          case _ =>
            completionList.hide()
            if !typed then
              setStatus(if settings.isEmpty then
                "No Spring Boot settings found. Build the project once, so that its libraries are downloaded"
              else "Nothing to suggest here")
      case None if !springReading.contains(open.root) =>
        springReading = Some(open.root)
        InBackground(SpringSettings.of(open.root)) { found =>
          springReading = None
          if project.exists(_.root == open.root) then
            spring = Some(open.root -> found.getOrElse(Vector.empty))
            if springFile then completeSpring(typed)
        }
      case None => ()
  }

  private[forge] def showCompletions(typed: Boolean = false): Unit = if codeArea.isEditable then
    if springFile then completeSpring(typed)
    else
      val text = editorText
      val caret = codeArea.getCaretPosition
      val word = text.substring(0, caret).reverseIterator.takeWhile(wordPart).mkString.reverse
      val member = caret > word.length && text(caret - word.length - 1) == '.'
      val whole = text.substring(0, caret).reverseIterator.takeWhile(ch => wordPart(ch) || ch == '.').mkString.reverse
      val known = if member then CompletionEngine.completions(currentFile.language, whole).filter(_.label.contains('.'))
      else
        active.completions(currentFile.language, word) ++ webSnippets(word) ++
          Preset.pieces(state.kits.get(), currentFile.language, word) ++
          CompletionEngine.completions(currentFile.language, word) ++ {
            val names = CompletionEngine.words(text, word, caret)
            val classes = imports.completions(word)
            names.filterNot(name => classes.exists(_.label == name.label)) ++ classes
          }
      val asked = help.complete(text, caret) { found =>
        if editorText == text && codeArea.getCaretPosition == caret then
          // Ready pieces of code stand above words only when their whole name is typed.
          val exact = found.map(item =>
            Completion(
              item.label,
              item.insert,
              Vector(item.kind, item.detail).filter(_.nonEmpty).mkString("  "),
              exact = Some(item)
            )
          )
          val (first, rest) = known.partition(_.label == word)
          // Closed with Esc while the language program was still thinking.
          if !typed || completionList.refused != caret - word.length then
            offer(
              if member then exact else first ++ exact.filterNot(item => first.exists(_.label == item.label)) ++ rest,
              caret - word.length
            )
      }
      // Without a program that knows the language, the list is made of what aivrelon knows itself.
      if !asked then
        offer(known.distinctBy(c => (c.label, c.path)), caret - (if member then whole.length else word.length))

  /** Pieces for the libraries of the project. */
  private[forge] def webSnippets(word: String): Vector[Completion] =
    if currentFile.language != Language.JavaScript && currentFile.language != Language.TypeScript then Vector.empty
    else
      project.flatMap(_.paths.get(currentFile)).flatMap(NodeProject.of(nodes, _)).toVector.flatMap(node =>
        WebSnippets.of(node.libraries, node.tests, currentFile.name)
      ).filter(item =>
        item.label.toLowerCase.startsWith(word.toLowerCase) ||
          CompletionEngine.rank(item.label, word).contains(CompletionEngine.guess)
      )
  private[forge] def offer(words: Vector[Completion], from: Int): Unit =
    if words.isEmpty then completionList.hide() else completionList.show(words, from)
  private[forge] val completionPause = javafx.animation.PauseTransition(Duration.millis(90))

  /** Opens the list while typing, where a program knows the language. */
  private[forge] def completeWhileTyping(inserted: String): Unit =
    val coded = currentFile.language != Language.Text && currentFile.language != Language.Json
    if state.autoComplete.get() && inserted.length == 1 && snippet.isEmpty && !cursors.active && !plain &&
      (help.active || coded || springFile)
    then
      val before = lineBeforeCaret
      val word = before.reverseIterator.takeWhile(wordPart).mkString
      val start = codeArea.getCaretPosition - word.length
      if start != completionList.refused then completionList.refused = -1
      // A dot needs a program that knows the type before it.
      val wanted = inserted == "." && (help.active || springFile) ||
        word.length >= 2 && !word.last.isDigit && start != completionList.refused
      if !completionList.showing && wanted && !CompletionEngine.inText(currentFile.language, before) &&
        !CompletionEngine.naming(before.dropRight(word.length))
      then completionPause.playFromStart()

  private[forge] def insertCompletion(completion: Completion, from: Int): Unit =
    val end = codeArea.getCaretPosition
    val text = editorText
    completion.exact match
      case Some(item) =>
        val file = currentFile
        help.extra(text, end, item) { edits =>
          // Typing below the imports is fine. Another file or other lines above them are not.
          if edits.nonEmpty && (currentFile eq file) && TextEdit.sameAbove(text, editorText, edits) then
            imports.edit(TextEdit(editorText, edits))
        }
        val start = item.replaces.map(place => TextEdit.offset(text, place._1)).filter(at =>
          at <= end && end - at < 200
        ).getOrElse(from)
        codeArea.replaceText(start, end, item.insert)
      case None if completion.fields.nonEmpty || completion.insert.contains("$END$") =>
        insertSnippet(from, end, completion)
      case None => codeArea.replaceText(from, end, completion.insert)
    completion.path.foreach(imports.bring)
    codeArea.requestFocus()
    setStatus("Completion: " + completion.label)

  /** The fields of the snippet that is being filled in. */
  private[forge] var snippet = Option.empty[SnippetSession]
  private[forge] var fillingSnippet = false
  private[forge] def insertSnippet(start: Int, end: Int, completion: Completion): Unit =
    val line = editorText.substring(0, start).reverseIterator.takeWhile(_ != '\n').mkString.reverse
    val ready = SnippetText(completion.insert, completion.fields, line.takeWhile(_.isWhitespace))
    fillSnippet(codeArea.replaceText(start, end, ready.text))
    val session = SnippetSession(start, ready, completion.fields.map(_.name))
    snippet = Some(session)
    showField(session)
  private[forge] def fillSnippet(work: => Unit): Unit =
    fillingSnippet = true
    try work
    finally fillingSnippet = false
  private[forge] def showField(session: SnippetSession): Unit =
    session.current match
      case Some(place) => codeArea.selectRange(place.start, place.end)
      case None        =>
        snippet = None
        codeArea.moveTo(session.finish.min(codeArea.getLength))
    codeArea.requestFollowCaret()

  /** Leaves a field: its text goes to every place with the same name. */
  private[forge] def nextField(session: SnippetSession, forward: Boolean): Unit =
    session.current.foreach { place =>
      val text = codeArea.getText(place.start, place.end)
      session.mirrors.foreach { mirror =>
        if codeArea.getText(mirror.start, mirror.end) != text then
          fillSnippet(codeArea.replaceText(mirror.start, mirror.end, text))
        session.mirrored(mirror, text.length)
      }
    }
    session.move(forward)
    showField(session)

  private[forge] def applyQuickFix(): Unit =
    if !imports.answer() && !imports.askAtCaret(() => fixProblem()) then fixProblem()

  /** The fixes of the language's program, made only in the text they were offered for. */
  private def offered(problem: ServerProblem): Boolean =
    val text = editorText
    def late() = setStatus("The text changed meanwhile, try again")
    help.fixes(problem) { fixes =>
      if editorText != text then late()
      else if fixes.isEmpty then setStatus("There is no ready fix for this problem")
      else
        imports.choose("Fix", fixes.map(_.title)) { index =>
          if editorText != text then late()
          else
            imports.edit(TextEdit(text, fixes(index).edits.values.head))
            setStatus(fixes(index).title)
        }
        imports.answer()
    }
  private[forge] def fixProblem(): Unit =
    val line = codeArea.getCurrentParagraph
    val exact = exactProblems.toVector.flatten.filter(_.from.line == line).minByOption(item =>
      (item.from.column - codeArea.getCaretColumn).abs
    )
    val mended =
      lintProblems.find(item => item.line - 1 == line && item.fixedCode.nonEmpty && !PythonHelp.repeats(item.source))
    if mended.nonEmpty then
      codeArea.replaceText(mended.get.fixedCode.get)
      appendLog("FIX", s"Line ${mended.get.line}: ${mended.get.suggestion}")
      setStatus(mended.get.suggestion)
    else if exact.nonEmpty && offered(exact.get) then ()
    // Only the line of the caret: a fix somewhere else in the file would change what the person does not look at.
    else
      diagnostics.find(item => item.fixedCode.nonEmpty && item.line - 1 == line) match
        case Some(diagnostic) => mend(diagnostic)
        case None             =>
          setStatus(
            if diagnostics.exists(_.line - 1 == line) then "There is no ready fix for this problem"
            else "No problem on this line"
          )

  private def mend(diagnostic: Diagnostic): Unit =
    codeArea.replaceText(diagnostic.fixedCode.get)
    appendLog("FIX", s"Line ${diagnostic.line}: ${diagnostic.suggestion}")
    setStatus(s"Fixed line ${diagnostic.line}: ${diagnostic.suggestion}")

  /** Whether the Problems tab can fix this row: it has a ready fix, or the language's program knows the problem. */
  private[forge] def fixable(item: Diagnostic): Boolean =
    item.fixedCode.nonEmpty && (item.file.isEmpty || item.file.contains(currentFile.name)) ||
      item.file.forall(_ == currentFile.name) && exactProblems.exists(_.exists(_.from.line == item.line - 1))

  /** The button of the Problems tab says what it will fix, and is off when there is nothing to fix. */
  private[forge] def showFixable(): Unit =
    val chosen = Option(problemsList.getSelectionModel.getSelectedItem)
    // A row without a fix says so; "Fix line 16" on a button that was off read as a promise (aivrelon-137, in the window).
    problemsFix.setText(chosen.fold("Quick Fix")(item =>
      if fixable(item) then s"Fix line ${item.line}" else s"No fix for line ${item.line}"
    ))
    problemsFix.setDisable(problemsList.getItems.isEmpty || chosen.exists(!fixable(_)))

  /** Quick Fix of the Problems tab: the selected row, or the line of the caret when no row is selected. */
  private[forge] def fixSelected(): Unit =
    Option(problemsList.getSelectionModel.getSelectedItem) match
      case None       => applyQuickFix()
      case Some(item) =>
        openProblem(item)
        val exact = exactProblems.toVector.flatten.filter(_.from.line == item.line - 1).minByOption(found =>
          (found.from.column - (item.column - 1)).abs
        )
        if !fixable(item) then setStatus("There is no ready fix for this problem")
        else if item.fixedCode.nonEmpty then mend(item)
        else if exact.nonEmpty && offered(exact.get) then ()
        else setStatus("There is no ready fix for this problem")

  private[forge] def openProblem(item: Diagnostic): Unit =
    val here = item.file.forall { name =>
      files.find(_.name == name).foreach(openFile)
      currentFile.name == name
    }
    if here then
      val row = (item.line - 1).max(0).min(codeArea.getParagraphs.size - 1)
      imports.reveal(row)
      codeArea.moveTo(row, (item.column - 1).max(0).min(codeArea.getParagraphLength(row)))
      codeArea.requestFollowCaret()
      codeArea.requestFocus()
