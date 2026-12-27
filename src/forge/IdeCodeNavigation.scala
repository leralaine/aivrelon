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

/** Going to declarations and uses, hints about the code and the symbols of the project. A part of the main window. */
private[forge] trait IdeCodeNavigation:
  app: ForgeIde =>

  private[forge] def showPlace(place: ServerPlace): Unit =
    if !bridge.openAt(place.file, Some(place.at.line + 1)) then setStatus("This place is outside of the project: " + place.file)
    else
      val row = place.at.line.min(codeArea.getParagraphs.size - 1)
      codeArea.moveTo(row, place.at.column.min(codeArea.getParagraphLength(row)))
      codeArea.requestFocus()
  private[forge] def noHelp(): Unit =
    if help.question.nonEmpty then setStatus("Turn on code help for this project first")
    else if !offerJvmHelp(currentFile.language) then setStatus("No program for this language knows the project")

  private[forge] var installingHelp = Set.empty[Language]
  /** True when the person was asked about the program for Java or Kotlin that is not there yet. */
  private[forge] def offerJvmHelp(language: Language): Boolean =
    (language == Language.Java || language == Language.Kotlin) && !JvmHelp.installed(language) && {
      val wanted = if language == Language.Java then JvmHelp.javaServer else JvmHelp.kotlin()
      if installingHelp(language) then setStatus(wanted.title + " is on its way")
      else
        val install = ButtonType("Download", ButtonBar.ButtonData.OK_DONE)
        val later = ButtonType("Not now", ButtonBar.ButtonData.CANCEL_CLOSE)
        val terms = if language == Language.Java then "It comes from download.eclipse.org under the Eclipse Public License."
          else "It comes from download.jetbrains.com. It is an alpha version, a part of it is closed source, and it takes about 1.1 GB on disk. No statistics are sent."
        if ui.choose(wanted.title + " is not installed", "Mistakes before the program runs, methods of objects, Go to Definition and Rename by meaning.\n" +
          s"$terms\nThe download is ${wanted.megabytes} MB, into ${JvmHelp.home}.", Vector(install, later)) == install then installJvmHelp(language, wanted)
      true
    }
  private[forge] def installJvmHelp(language: Language, wanted: JvmHelp.Package): Unit =
    installingHelp += language
    InBackground(JvmHelp.install(wanted, text => Platform.runLater(() => setStatus(text)))) { done =>
      installingHelp -= language
      done.failed.foreach(error => ui.error("Cannot install " + wanted.title, InBackground.message(error)))
      if done.isSuccess then
        help.restart()
        setStatus(wanted.title + " is installed. It reads the project now, the first time takes a while")
    }
  private[forge] def goToDefinition(): Unit = if currentFile.language == Language.Html then goToTag() else if !help.definition(codeArea.getCaretPosition)(found => found.distinct match
      case Vector() => setStatus("Nothing to go to from here")
      case Vector(one) => showPlace(one)
      case many => choosePlace("Where to?", many)) then noHelp()
  /** From a tag of an Angular page to the class that draws it. */
  private[forge] def goToTag(): Unit =
    val (text, at) = (codeArea.getText, codeArea.getCaretPosition)
    def part(char: Char) = char.isLetterOrDigit || char == '-'
    val tag = text.take(at).reverseIterator.takeWhile(part).mkString.reverse + text.drop(at).takeWhile(part)
    if !tag.contains('-') then setStatus("Put the cursor on the tag of a component")
    else project.foreach { open =>
      val sources = open.files.filter(_.language == Language.TypeScript)
      InBackground(sources.find(file => RelatedFiles.selector(tag, Try(open.peek(file)).getOrElse("")))) { found =>
        found.toOption.flatten.fold(setStatus(s"No component with the tag $tag in this project"))(openFile)
      }
    }
  private[forge] def findUses(): Unit = if !help.references(codeArea.getCaretPosition)(found => found.distinct match
      case Vector() => setStatus("No uses found")
      case many => choosePlace(s"${many.size} use${if many.size == 1 then "" else "s"}", many)) then noHelp()
  private[forge] def choosePlace(title: String, places: Vector[ServerPlace]): Unit =
    val base = project.map(_.root)
    imports.choose(title, places.map(place => base.filter(place.file.startsWith).fold(place.file.toString)(_.relativize(place.file).toString) + "  :" + (place.at.line + 1)))(index => showPlace(places(index)))
    imports.answer()
  private[forge] def showDescription(): Unit = if !help.describe(codeArea.getCaretPosition)(text =>
      if text.isEmpty then setStatus("Nothing is known about this place")
      else
        val words = label(text.take(3000), "wrap")
        words.setMaxWidth(520)
        words.setStyle("-fx-font-family: '" + (if PlatformTools.mac then "Menlo" else if PlatformTools.windows then "Consolas" else "Monospaced") + "'; -fx-font-size: 12px;")
        val box = VBox(words)
        box.getStyleClass.addAll("completion-popup", "description")
        box.getStylesheets.setAll(root.getScene.getStylesheets)
        box.setStyle(themeTokens)
        val popup = Popup()
        popup.getContent.add(box)
        popup.setAutoHide(true)
        popup.setHideOnEscape(true)
        val at = codeArea.getCaretBounds
        if at.isPresent then popup.show(codeArea, at.get.getMinX, at.get.getMaxY + 6)) then noHelp()

  /** A line above the code that offers something once. */
  private[forge] val notice = HBox(8)
  private[forge] def showNotice(): Unit =
    val asked = help.question
    notice.setVisible(asked.nonEmpty)
    notice.setManaged(asked.nonEmpty)
    asked.foreach { title =>
      val text = label(if currentFile.language == Language.CSharp then s"Exact hints and errors come from $title. It loads this project, and code of the project may run."
        else if currentFile.language == Language.Java || currentFile.language == Language.Kotlin then s"Exact hints and errors come from the $title. It reads the build of this project, and code of the build may run."
        else s"Exact hints and errors come from $title. It is a part of this project and runs on your computer.", "small wrap")
      HBox.setHgrow(text, Priority.ALWAYS)
      text.setMaxWidth(Double.MaxValue)
      def answer(yes: Boolean): Unit = project.foreach { open =>
        trust.set(open.root, yes)
        showNotice()
        if yes then help.changed()
      }
      notice.getChildren.setAll(text, button("Not now", "", () => answer(false)), button("Turn on", "primary-button", () => answer(true)))
    }

  private[forge] val hintLabel = Label()
  private[forge] val hintPause = javafx.animation.PauseTransition(Duration.millis(400))
  private[forge] def refreshHint(): Unit =
    hintLabel.setVisible(false)
    hintPause.playFromStart()
  /** Names of parameters and types of the current line, after its end. */
  private[forge] def showHint(): Unit =
    val (row, text) = (codeArea.getCurrentParagraph, codeArea.getText)
    if lineHints && row < codeArea.getParagraphs.size && codeArea.getParagraphLength(row) > 0 then help.hints(row) { found =>
      if codeArea.getText == text && codeArea.getCurrentParagraph == row then
        val words = LineHints.text(codeArea.getParagraph(row).getText, found.filter(_._1.line == row).map((at, hint) => at.column -> hint))
        val end = codeArea.getAbsolutePosition(row, codeArea.getParagraphLength(row))
        val bounds = codeArea.getCharacterBoundsOnScreen(end - 1, end)
        if words.nonEmpty && bounds.isPresent then
          val last = hintLayer.screenToLocal(bounds.get)
          if last != null && last.getMaxX + 40 < hintLayer.getWidth then
            hintLabel.setText(words)
            hintLabel.applyCss()
            hintLabel.resizeRelocate(last.getMaxX + 24, last.getMinY, hintLabel.prefWidth(-1).min(hintLayer.getWidth - last.getMaxX - 32), last.getHeight)
            hintLabel.setVisible(true)
    }
  private[forge] def toggleLineHints(): Unit =
    lineHints = !lineHints
    preferences.putBoolean("lineHints", lineHints)
    refreshHint()
    setStatus(if lineHints then "Line hints are on" else "Line hints are off")

  private[forge] def refactorThis(): Unit =
    val (text, selection) = (codeArea.getText, codeArea.getSelection)
    if !help.refactors(selection.getStart, selection.getEnd) { found =>
      if codeArea.getText == text then
        if found.isEmpty then setStatus("Nothing to rewrite here: select an expression or put the cursor on a name")
        else
          imports.choose("Refactor", found.map(_.title))(index => help.perform(found(index)) {
            case Some(edits) if codeArea.getText == text =>
              imports.edit(TextEdit(text, edits))
              setStatus(found(index).title)
            case _ => setStatus("This change could not be made")
          })
          imports.answer()
    } then noHelp()
  private[forge] def showCallers(): Unit = if !help.callers(codeArea.getCaretPosition)(showNamed("Called by", "Nothing calls it, or the cursor is not on a function", _)) then noHelp()
  private[forge] def showRelatives(): Unit = if !help.relatives(codeArea.getCaretPosition)(showNamed("Classes above and below", "No classes of this project above or below", _)) then noHelp()
  private[forge] def showNamed(title: String, none: String, found: Vector[(String, ServerPlace)]): Unit =
    if found.isEmpty then setStatus(none)
    else
      val base = project.map(_.root)
      imports.choose(title, found.map((name, place) => name + "  ·  " + base.filter(place.file.startsWith).fold(place.file.toString)(_.relativize(place.file).toString) + ":" + (place.at.line + 1)))(index => showPlace(found(index)._2))
      imports.answer()

  /** Every class and method of the project, read beside the window; a file is parsed again only when it changed. */
  private[forge] val symbolIndex = SymbolIndex()
  private[forge] var symbols = Vector.empty[JavaCode.Symbol]
  private[forge] var symbolsOf = Option.empty[(Project, Long)]
  private[forge] var readingSymbols = false
  private[forge] def readSymbols(): Unit = project.foreach { open =>
    val fresh = symbolsOf.exists((known, at) => (known eq open) && System.nanoTime() - at < 15_000_000_000L)
    if !fresh && !readingSymbols then
      readingSymbols = true
      if !symbolsOf.exists(_._1 eq open) then symbols = Vector.empty
      val held = files.map(file => (file, open.loaded(file), open.paths.get(file)))
      InBackground(symbolIndex.read(held, open.peek)) { found =>
        readingSymbols = false
        if project.contains(open) then
          symbols = found.getOrElse(Vector.empty)
          symbolsOf = Some(open -> System.nanoTime())
          refreshCommandResults()
      }
  }
  private[forge] def matchingSymbols: Vector[JavaCode.Symbol] =
    val wanted = search.getText.trim.toLowerCase
    if wanted.length < 2 then Vector.empty
    else
      def rank(name: String) = if name == wanted then 0 else if name.startsWith(wanted) then 1 else 2
      symbols.filter(_.name.toLowerCase.contains(wanted)).sortBy(symbol => (rank(symbol.name.toLowerCase), symbol.label)).take(10)
  private[forge] def openSymbol(symbol: JavaCode.Symbol): Unit =
    search.clear()
    files.find(_.name == symbol.file).foreach { file =>
      openFile(file)
      if currentFile == file then
        val row = symbol.line.min(codeArea.getParagraphs.size - 1).max(0)
        imports.reveal(row)
        codeArea.moveTo(row, codeArea.getParagraph(row).getText.indexOf(symbol.name).max(0))
        codeArea.showParagraphAtCenter(row)
        codeArea.requestFocus()
    }
  private[forge] def showSymbols(): Unit =
    if search.getText.trim.length >= 2 then readSymbols()
    val found = matchingSymbols
    if found.nonEmpty then
      commandResults.getChildren.add(label("Symbols", "field-label"))
      found.foreach { symbol =>
        val b = button(s"${symbol.label}  ·  ${symbol.file}", "related-file", () => openSymbol(symbol))
        b.setMnemonicParsing(false)
        b.setMinWidth(0)
        b.setMaxWidth(Double.MaxValue)
        commandResults.getChildren.add(b)
      }
      commandResults.setManaged(true)
