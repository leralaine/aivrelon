package forge

import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.collections.FXCollections
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.{HBox, VBox}
import javafx.stage.Popup
import javafx.util.Duration
import org.fxmisc.richtext.{CodeArea, LineNumberFactory}
import java.util.Collection as Styles
import java.util.concurrent.CompletableFuture
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The code area of the main window. It knows when text comes from the clipboard. */
final class EditorArea extends CodeArea:
  private var inside = false
  def pasting: Boolean = inside

  /** With several cursors the text goes to each of them. */
  var pasted: String => Boolean = _ => false
  override def paste(): Unit =
    val text = javafx.scene.input.Clipboard.getSystemClipboard.getString
    if text == null || !pasted(text) then pasteHere()
  private def pasteHere(): Unit =
    inside = true
    try super.paste()
    finally inside = false

/** Imports in the editor: added while typing, folded when a file opens, and the commands of the Code menu. */
final class EditorImports(area: EditorArea, state: IdeState, ide: EditorImports.Ide):
  private def file: SourceFile = ide.file
  private def language: Language = file.language
  private def awake: Boolean = state.mode != PerformanceMode.Notepad && state.languageEnabled(language)
  private def limits: StarLimits = StarLimits(state.starClasses.get(), state.starStatics.get())

  /** This class changes the text itself right now. */
  private var busy = false

  // Folding

  private var folded = Option.empty[ImportBlock]
  private var foldedFrom = 0
  private var foldedUntil = 0

  /** The text changed above or inside of the folded lines, so their place has to be found again. */
  private var stale = false
  private var errors = Set.empty[Int]

  /** Files whose imports were opened by hand. They stay open as long as the file is open. */
  private val opened = mutable.Set.empty[String]
  def isFolded: Boolean = folded.nonEmpty

  private def caretInside(block: ImportBlock): Boolean =
    val at = area.getCurrentParagraph
    at > block.first && at <= block.last || at == block.first && area.getCaretColumn > 0
  private def fold(): Unit =
    stale = false
    folded = Imports.block(language, area.getText).filter(found =>
      found.lines > 1 && found.last < area.getParagraphs.size && !(found.first to found.last).exists(errors)
    )
    folded.foreach { found =>
      foldedFrom = area.getAbsolutePosition(found.first, 0)
      foldedUntil = area.getAbsolutePosition(found.last, area.getParagraphLength(found.last))
    }
    paint()

  /** Opens the imports. `keep` remembers it until the file is closed. */
  def open(keep: Boolean = true): Unit = if folded.nonEmpty then
    if keep then opened += file.name
    folded = None
    stale = false
    paint()
  def toggle(): Unit =
    if folded.nonEmpty then open()
    else
      opened -= file.name
      Imports.block(language, area.getText) match
        case Some(found) if found.lines > 1 =>
          if caretInside(found) then area.moveTo(found.first, 0)
          fold()
          if folded.isEmpty then ide.status("There is an error in the imports, so they stay open")
        case _ => ide.status("There is nothing to fold")

  /** Opens the imports when this line, counted from 0, is one of them. */
  def reveal(line: Int): Unit =
    blocks.filter((first, last) => line > first && line <= last).keys.toVector.foreach(openBlock)
    if folded.exists(block => line >= block.first && line <= block.last) then open()

  /** `lines` with an error, counted from 0; `notes`: the words of the problems of a line and whether all of them are
    * only warnings, for the mark beside its number.
    */
  def showErrors(lines: Set[Int], notes: Map[Int, (String, Boolean)] = Map.empty): Unit =
    // Asked at every key: with nothing marked before and now there is no line to look at.
    if lines.isEmpty && errors.isEmpty && notes.isEmpty && problemMarks.isEmpty && folded.isEmpty && blocks.isEmpty &&
      stands.isEmpty
    then return
    val changed = (problemMarks.keySet ++ notes.keySet).filter(line => problemMarks.get(line) != notes.get(line))
    errors = lines
    problemMarks = notes
    blocks = blocks.filterNot((first, last) => (first to last).exists(errors))
    if folded.exists(block => (block.first to block.last).exists(errors)) then open(keep = false) else paint()
    changed.filter(_ < area.getParagraphs.size).foreach(area.recreateParagraphGraphic)

  /** The marks beside the numbers of lines with problems: an error is not told by colour alone (aivrelon-137). */
  private var problemMarks = Map.empty[Int, (String, Boolean)]
  private def problemMark(line: Int): Label =
    val mark = Label()
    mark.getStyleClass.setAll("problem-mark")
    problemMarks.get(line).foreach { (words, warning) =>
      mark.setText(if warning then "▲" else "●")
      if warning then mark.getStyleClass.add("warning")
      mark.setTooltip(Tooltip(words))
      mark.setAccessibleText((if warning then "Warning: " else "Error: ") + words)
    }
    mark

  // Other blocks of code

  /** Folded blocks: the line that stays visible and the last hidden one. */
  private var blocks = Map.empty[Int, Int]

  /** What could be folded, for the marks beside the numbers. */
  private var foldable = Map.empty[Int, Int]
  private def hidden(line: Int): Boolean = blocks.exists((first, last) => line > first && line <= last)
  private val measure = PauseTransition(Duration.millis(250))
  measure.setOnFinished(_ => look(area.getText, file))
  private def look(text: String, item: SourceFile): Unit =
    if state.mode == PerformanceMode.Notepad then marks(Map.empty)
    else
      CompletableFuture.supplyAsync(() => Folds.of(item.name, item.language, text)).thenAccept(found =>
        Platform.runLater(() =>
          if (item eq file) && area.getText == text then marks(found)
        )
      )
  private def marks(found: Map[Int, Int]): Unit =
    val before = foldable
    foldable = found
    (before.keySet ++ found.keySet).filter(line =>
      before.contains(line) != found.contains(line) && line < area.getParagraphs.size
    ).foreach(area.recreateParagraphGraphic)
  private def foldBlock(first: Int, last: Int): Unit =
    if folded.exists(block => first <= block.last && last >= block.first) then open()
    if (first to last).exists(errors) then ide.status("There is an error in this block, so it stays open")
    else
      val at = area.getCurrentParagraph
      if at > first && at <= last then area.moveTo(first, area.getParagraphLength(first))
      blocks += first -> last
      paint()
  private def openBlock(first: Int): Unit =
    blocks -= first
    paint()
  def openBlocks(): Unit = if blocks.nonEmpty then
    blocks = Map.empty
    paint()

  /** The block that starts in the line of the cursor, or the smallest one around it. */
  def toggleBlock(): Unit =
    val at = area.getCurrentParagraph
    foldable = Folds.of(file.name, language, area.getText)
    if blocks.contains(at) then openBlock(at)
    else
      foldable.get(
        at
      ).map(at -> _).orElse(foldable.filter((first, last) => first < at && last + 1 >= at).maxByOption(_._1)) match
        case Some((first, last)) => foldBlock(first, last)
        case None                => ide.status("There is no block to fold here")

  // Breakpoints

  /** Lines where the debugger stops, by file. They move with the text. */
  val breakpoints = mutable.Map.empty[String, Set[Int]]
  private def points: Set[Int] = breakpoints.getOrElse(file.name, Set.empty)

  /** Conditions of breakpoints, by file and line. */
  val conditions = mutable.Map.empty[String, Map[Int, String]]
  private def texts: Map[Int, String] = conditions.getOrElse(file.name, Map.empty)

  /** A condition is asked for and set; a line without a breakpoint gets one. */
  def editCondition(line: Int): Unit = if ide.canStop then
    ide.askCondition(line, texts.getOrElse(line, "")).map(_.trim).foreach { text =>
      conditions(file.name) = if text.isEmpty then texts - line else texts.updated(line, text)
      ide.condition(line, Option(text).filter(_.nonEmpty))
      if !points(line) then toggleBreakpoint(line)
      area.recreateParagraphGraphic(line)
    }
  else ide.status("Breakpoints work in Java, Kotlin, Python, JavaScript and TypeScript")
  def toggleBreakpoint(line: Int): Unit = if ide.canStop then
    val on = !points(line)
    breakpoints(file.name) = if on then points + line else points - line
    if !on && texts.contains(line) then
      conditions(file.name) = texts - line
      ide.condition(line, None)
    area.recreateParagraphGraphic(line)
    ide.breakpoint(line, on)
  else ide.status("Breakpoints work in Java, Kotlin, Python, JavaScript and TypeScript")
  private var stands = Option.empty[Int]

  /** The line where the program stands now. */
  def stand(line: Option[Int]): Unit = if stands != line then
    stands = line
    paint()

  private var head = -1
  private def paint(): Unit =
    val count = area.getParagraphs.size
    var line = 0
    val redraw = mutable.Set.empty[Int]
    while line < count do
      val styles = Vector.newBuilder[String]
      if errors(line) then styles += "has-error"
      if stands.contains(line) then styles += "debug-line"
      if hidden(line) then styles += "collapse"
      else if blocks.contains(line) then styles += "block-folded"
      folded.foreach { block =>
        if line == block.first then styles += "imports-folded"
        else if line > block.first && line <= block.last then styles += "collapse"
      }
      val wanted: Styles[String] = styles.result().distinct.asJava
      val present = area.getParagraph(line).getParagraphStyle
      if present.size != wanted.size || !present.containsAll(wanted) then
        area.setParagraphStyle(line, wanted)
        if present.contains("block-folded") != wanted.contains("block-folded") then redraw += line
      line += 1
    val now = folded.fold(-1)(_.first)
    (redraw.toVector ++ Vector(head, now)).distinct.filter(index => index >= 0 && index < count).foreach(
      area.recreateParagraphGraphic
    )
    head = now

  private val numbers = LineNumberFactory.get(area)

  /** The mark of a problem, the number of a line, and in front of folded imports the button that opens them. */
  def graphic(line: Int): Node =
    val row = HBox(problemMark(line), numbered(line))
    row.setAlignment(Pos.CENTER_LEFT)
    row

  private def numbered(line: Int): Node =
    val number = numbers.apply(line)
    number.setStyle("")
    if points(line) then number.getStyleClass.add("breakpoint")
    texts.get(line).foreach { text =>
      number.getStyleClass.add("conditional")
      number match
        case drawn: Label => drawn.setTooltip(javafx.scene.control.Tooltip("Stops when " + text))
        case _            =>
    }
    number.setOnContextMenuRequested(event =>
      event.consume()
      editCondition(line)
    )
    number.setOnMouseClicked(event =>
      if event.getButton == javafx.scene.input.MouseButton.PRIMARY && !event.isConsumed then toggleBreakpoint(line)
    )
    folded.filter(_.first == line) match
      case None =>
        number match
          case plain: Label =>
            plain.getGraphic match
              case mark: Label =>
                val closed = blocks.contains(line)
                mark.setText(if closed then "›" else if foldable.contains(line) then "⌄" else "")
                mark.getStyleClass.setAll("fold-mark")
                mark.setOnMouseClicked(event =>
                  event.consume()
                  if closed then openBlock(line) else foldable.get(line).foreach(foldBlock(line, _))
                )
              case _ =>
          case _ =>
        number
      case Some(block) =>
        number match
          // The area has its own small mark here. Its place stays, so that the numbers stand in one column.
          case plain: Label =>
            plain.getGraphic match
              case mark: Label =>
                mark.setText("")
                mark.setOnMouseClicked(null)
              case _ =>
          case _ =>
        val word = area.getText(line).trim.takeWhile(char => char.isLetter || char == '#')
        val button = Button((if word.isEmpty then "import" else word) + " …")
        button.getStyleClass.setAll("fold-chip")
        button.setFocusTraversable(false)
        button.setTooltip(Tooltip(s"${block.lines} lines. Click to open"))
        button.setAccessibleText(s"Imports, ${block.lines} lines, folded")
        button.setOnAction(_ => open())
        val row = HBox(number, button)
        row.setAlignment(Pos.CENTER_LEFT)
        row

  /** A file has just been put into the editor. */
  def fileShown(): Unit =
    pending = Set.empty
    hideQuestion()
    folded = None
    blocks = Map.empty
    foldable = Map.empty
    stands = None
    look(area.getText, file)
    errors = Set.empty
    // Redraws the line where the file before had its folded imports.
    paint()
    learnShown()
    shown = Some(file)
    if state.foldImports.get() && awake && !opened(file.name) then fold()
  def fileClosed(name: String): Unit =
    opened -= name
    refused -= name
  def leaveProject(): Unit =
    breakpoints.clear()
    conditions.clear()
    opened.clear()
    refused.clear()

  // Classes of the project

  private var shown = Option.empty[SourceFile]

  /** What every file declares and imports, with the family of languages that sees it. The libraries of a build and what
    * every file sees have names that no file has, starting with `/`.
    */
  @volatile private var found = Map.empty[String, (ClassSpace, ClassIndex.Found)]
  private case class Ready(from: Map[String, ClassIndex.Found], indexes: Map[Language, ClassIndex])
  @volatile private var ready = Ready(Map.empty, Map.empty)
  private def index(language: Language): ClassIndex =
    val now = space(language).flatMap(spaces.get).getOrElse(Map.empty)
    val before = ready
    if (before.from eq now) && before.indexes.contains(language) then before.indexes(language)
    else
      val made = ClassIndex.standard(language) ++
        ClassIndex.Found(now.valuesIterator.flatMap(_.classes).toSet, now.valuesIterator.flatMap(_.imported).toSet)
      ready = Ready(now, (if before.from eq now then before.indexes else Map.empty) + (language -> made))
      made

  /** C# and Java may live in one folder and do not know each other. */
  private var split =
    (Map.empty[String, (ClassSpace, ClassIndex.Found)], Map.empty[ClassSpace, Map[String, ClassIndex.Found]])
  private def spaces =
    if !(split._1 eq found) then
      split = (found, found.groupMap(_._2._1)((name, item) => name -> item._2).view.mapValues(_.toMap).toMap)
    split._2
  private def learnShown(): Unit =
    shown.filter(item => item.code.nonEmpty).foreach { item =>
      space(item.language).foreach { at =>
        val known = ClassIndex.scan(item.language, item.code)
        if !found.get(item.name).contains(at -> known) then found = found.updated(item.name, at -> known)
      }
    }
  private def space(language: Language): Option[ClassSpace] = LanguageSupport.of(language).importing.classes
  private def hasClasses(language: Language): Boolean = space(language).nonEmpty
  private var reading = 0
  private def libraries(at: ClassSpace) = s"/libraries/$at"

  /** Reads what the files of the project declare and import, without holding up the window. */
  def readProject(project: Option[Project]): Unit =
    reading += 1
    val ticket = reading
    found = Map.empty
    shown = None
    project.foreach { open =>
      val files = open.files.flatMap(item => space(item.language).map(item -> _))
      // The libraries are read on the side: a big class path takes longer than the sources.
      ClassSpace.values.filter(_.libraries).foreach(at =>
        CompletableFuture.supplyAsync(() => LibraryClasses.of(open.root))
          .thenAccept(names =>
            Platform.runLater(() =>
              if ticket == reading then
                found = found.updated(libraries(at), at -> ClassIndex.Found(names, Set.empty))
            )
          )
      )
      // A build file that cannot be read is left out.
      val builds = open.files.map(item => item.name -> (() => Try(open.peek(item)).toOption))
      CompletableFuture.supplyAsync(() =>
        files.flatMap((item, at) =>
          Try(item.name -> (at -> ClassIndex.scan(item.language, open.peek(item)))).toOption
        ).toMap ++
          // What every file of a language sees without a line of its own.
          LanguageSupport.all.flatMap(one =>
            one.importing.classes.zip(one.importing.everywhere(builds)).map((at, seen) =>
              s"/${one.language}" -> (at -> seen)
            )
          )
      )
        .thenAccept(read => Platform.runLater(() => if ticket == reading then found = read ++ found))
    }

  // While typing

  private var pending = Set.empty[String]

  /** Names that were brought back by Undo or where the question was closed. */
  private val refused = mutable.Map.empty[String, Set[String]]
  private def refuse(names: Iterable[String]): Unit =
    refused(file.name) = refused.getOrElse(file.name, Set.empty) ++ names
  private val pause = PauseTransition(Duration.millis(300))
  pause.setOnFinished(_ => look())

  // Imports of a name that was erased

  /** By file: the imported classes that the code used when it was last looked at. Only those can become unused. */
  private val wereUsed = mutable.Map.empty[String, Set[String]]

  /** By file and short name: what was removed, so that the same class comes back with the name. */
  private val dropped = mutable.Map.empty[(String, String), String]
  private val tidying = PauseTransition(Duration.millis(1200))
  tidying.setOnFinished(_ => dropUnused())
  private def dropUnused(): Unit =
    if ide.filling then tidying.playFromStart()
    else if !ide.loading && state.autoImports.get() && awake && area.getLength <= Project.plainFrom then
      val (text, name) = (area.getText, file.name)
      val now = Imports.inUse(language, text)
      // An import that the person wrote and has not used yet was never in the set, so it stays.
      val gone = wereUsed.getOrElse(name, Set.empty).diff(now)
      wereUsed(name) = now
      val after = Imports.drop(text, gone)
      if after != text then
        gone.foreach(path => dropped(name -> path.split('.').last) = path)
        edit(after)
        ide.status("Removed the unused import " + gone.toVector.sorted.mkString(", "))

  area.plainTextChanges().subscribe { change =>
    if ide.loading then
      tidying.stop()
      // A very large file is left as it is: reading all its imports would hold the window.
      if area.getLength <= Project.plainFrom then wereUsed(file.name) = Imports.inUse(language, area.getText)
      else wereUsed.remove(file.name)
    else if !area.getUndoManager.isPerformingAction then tidying.playFromStart()
    if ide.loading then
      folded = None
      blocks = Map.empty
    else follow(change.getPosition, change.getRemoved, change.getInserted)
    if ide.loading then ()
    else if folded.nonEmpty && !busy && change.getPosition <= foldedUntil then
      if change.getPosition + change.getRemoved.length >= foldedFrom then open()
      else
        stale = true
        Platform.runLater(() => settle())
    if !busy && !ide.loading && state.autoImports.get() && awake then
      if area.getUndoManager.isPerformingAction then
        val names = change.getRemoved.linesIterator.flatMap(Imports.parse).map(_.name).toVector ++
          "\\w+".r.findAllIn(change.getRemoved).filter(_ =>
            change.getRemoved.contains("import") || change.getRemoved.contains("using ") ||
              change.getRemoved.contains("#include")
          )
        if names.nonEmpty then refuse(names)
      else
        val names =
          if area.pasting then "\\w+".r.findAllIn(change.getInserted).toSet
          else if change.getInserted.length == 1 && !word(change.getInserted.head) then
            Set(area.getText(
              (change.getPosition - 80).max(0),
              change.getPosition
            ).reverseIterator.takeWhile(word).mkString.reverse).filter(_.nonEmpty)
          else Set.empty
        val wanted = names.filter(name =>
          (!hasClasses(language) || name.head.isUpper) && !refused.getOrElse(file.name, Set.empty)(name)
        )
        if wanted.nonEmpty then
          pending ++= wanted
          pause.playFromStart()
  }

  /** Folded blocks move with the lines above them and open when their text changes. */
  private def follow(at: Int, removed: String, inserted: String): Unit =
    measure.playFromStart()
    if points.nonEmpty && removed.contains('\n') != inserted.contains('\n') then
      val line =
        area.offsetToPosition(at.min(area.getLength), org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      val start = at == area.getAbsolutePosition(line, 0)
      val (gone, come) = (removed.count(_ == '\n'), inserted.count(_ == '\n'))
      val before = points
      def moved(point: Int): Option[Int] = if point < line || point == line && !start then Some(point)
      else if point < line + gone then None else Some(point + come - gone)
      if texts.nonEmpty then conditions(file.name) = texts.flatMap((point, text) => moved(point).map(_ -> text))
      breakpoints(file.name) = points.flatMap(moved)
      if before != points then
        Platform.runLater(() =>
          (before ++ points).filter(_ < area.getParagraphs.size).foreach(area.recreateParagraphGraphic)
        )
    if blocks.nonEmpty then
      val line =
        area.offsetToPosition(at.min(area.getLength), org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      val (gone, come) = (removed.count(_ == '\n'), inserted.count(_ == '\n'))
      val before = blocks
      blocks = blocks.flatMap { (first, last) =>
        if line > last then Some(first -> last)
        else if line + gone < first || line + gone == first && gone + come == 0 then
          Some((first + come - gone) -> (last + come - gone))
        else None
      }
      if before.size != blocks.size then Platform.runLater(() => paint())

  /** Writes the end tag when > finishes a start tag. */
  area.addEventHandler(
    javafx.scene.input.KeyEvent.KEY_TYPED,
    event =>
      if event.getCharacter == ">" && !event.isShortcutDown && awake then
        val at = area.getCaretPosition
        WebKind.of(file.name).flatMap(WebCode.closing(_, area.getText, at)).foreach { tag =>
          area.insertText(at, tag)
          area.moveTo(at)
        }
  )
  // At once: the area may already be on its way to show the cursor, and it cannot show a folded line.
  area.caretPositionProperty().addListener((_, _, _) =>
    if !busy && !ide.loading && hidden(area.getCurrentParagraph) then reveal(area.getCurrentParagraph)
    if !busy && !stale && !ide.loading && folded.exists(caretInside) then open()
  )
  area.currentParagraphProperty().addListener((_, before, now) => if before != now && !busy then hideQuestion())
  private def word(char: Char): Boolean = char.isLetterOrDigit || char == '_'

  private def settle(): Unit = if folded.nonEmpty && stale && !ide.loading then
    fold()
    if folded.exists(caretInside) then open()

  private def look(): Unit = if pending.nonEmpty then
    if ide.filling then pause.playFromStart()
    else if exactly(pending) then pending = Set.empty
    else
      val (names, text, kind) = (pending, area.getText, language)
      val limits = this.limits
      val before = dropped.collect { case ((name, short), path) if name == file.name => short -> path }.toMap
      CompletableFuture.supplyAsync { () =>
        val classes = index(kind)
        // A class that was just removed as unused comes back without a question.
        val missing = Imports.missing(kind, text, classes, names).map(item =>
          before.get(item.name).filter(item.choices.contains).fold(item)(path => item.copy(choices = Vector(path)))
        )
        val (sure, open) = missing.partition(Imports.sure(kind, text, _, classes))
        (
          sure,
          open.filter(_.choices.size > 1),
          sure.foldLeft(text)((code, item) => Imports.put(kind, code, item.choices.head, limits))
        )
      }.thenAccept((sure, open, after) =>
        Platform.runLater { () =>
          if area.getText != text || pending != names then { if pending.nonEmpty then pause.playFromStart() }
          else
            pending = Set.empty
            if sure.nonEmpty then
              edit(after)
              ide.status("Imported " + sure.map(_.choices.head.stripPrefix("import ")).distinct.mkString(", "))
            open.lastOption.foreach(ask(_, () => ()))
        }
      )

  private var asking = 0

  /** Leaves the question to the program that knows the language. */
  private def exactly(names: Set[String]): Boolean =
    val text = area.getText
    asking += 1
    val mine = asking
    val answer = ide.exact(text, names)
    answer.foreach(_.thenAccept(found =>
      Platform.runLater(() =>
        if mine == asking && found.nonEmpty then
          // More was typed meanwhile: these names are looked at again.
          if area.getText != text then
            pending ++= names
            pause.playFromStart()
          else
            val (sure, open) = found.partition(_._2.size == 1)
            sure.headOption.foreach { (_, fixes) =>
              bringIn(fixes.head)
              // The next one is looked up in the new text.
              if sure.size > 1 then
                pending ++= sure.tail.map(_._1)
                pause.playFromStart()
            }
            if sure.isEmpty then open.lastOption.foreach(askExact(_, () => ()))
      )
    ))
    answer.nonEmpty
  private def bringIn(fix: ServerFix): Unit =
    edit(TextEdit(area.getText, fix.edits.values.head))
    ide.status("Imported " + CodeHelp.choice(fix.title))
  private def askExact(item: (String, Vector[ServerFix]), next: () => Unit): Unit =
    val text = area.getText
    choose(s"Which ${item._1}?", item._2.map(fix => CodeHelp.choice(fix.title)), () => refuse(Vector(item._1))) {
      index =>
        if area.getText == text then bringIn(item._2(index))
        next()
    }

  /** Changes the text around the cursor: it stays where it is, and so do the folded imports. */
  def edit(after: String): Unit =
    val before = area.getText
    if before != after then
      val (anchor, caret) = (area.getAnchor, area.getCaretPosition)
      val limit = before.length.min(after.length)
      var start = 0
      while start < limit && before(start) == after(start) do start += 1
      var tail = 0
      while tail < limit - start && before(before.length - 1 - tail) == after(after.length - 1 - tail) do tail += 1
      def moved(at: Int) = if at <= start && at < before.length - tail then at
      else if at >= before.length - tail then at + after.length - before.length else start
      val again = folded.nonEmpty
      busy = true
      try
        area.getUndoManager.preventMerge()
        area.replaceText(start, before.length - tail, after.substring(start, after.length - tail))
        area.getUndoManager.preventMerge()
        area.selectRange(moved(anchor), moved(caret))
        if again then fold()
      finally busy = false

  // A question with several answers

  private var question = Option.empty[(Popup, () => Unit)]
  private def hideQuestion(): Unit =
    question.foreach(_._1.hide())
    question = None

  /** Moves the keyboard to the question. False when there is none. */
  def answer(): Boolean =
    val asked = question.nonEmpty
    question.foreach(_._2())
    asked
  private def ask(item: Imports.Missing, next: () => Unit): Unit =
    choose(s"Which ${item.name}?", item.choices, () => refuse(Vector(item.name))) { index =>
      val path = item.choices(index)
      edit(Imports.put(language, area.getText, path, limits))
      ide.status("Imported " + path)
      next()
    }

  /** A small list under the cursor. The keyboard comes to it with `answer`. */
  def choose(
    question: String,
    choices: Vector[String],
    refused: () => Unit = () => (),
    now: Boolean = false
  )(pick: Int => Unit): Unit =
    hideQuestion()
    val list = ListView[String](FXCollections.observableArrayList(choices*))
    list.getStyleClass.add("import-choices")
    list.setFocusTraversable(false)
    list.setPrefSize(360, 26 * choices.size.min(8) + 8)
    // A list that was asked for takes the keyboard at once; one that offers itself waits for Alt+Enter.
    val title = Label(if now then question else question + s"   ${if PlatformTools.mac then "⌥⏎" else "Alt+Enter"}")
    title.getStyleClass.add("import-question")
    val box = VBox(6, title, list)
    box.getStyleClass.add("completion-popup")
    ide.dress(box)
    val popup = Popup()
    popup.getContent.add(box)
    popup.setAutoHide(true)
    def take(): Unit = Some(list.getSelectionModel.getSelectedIndex).filter(_ >= 0).foreach { index =>
      hideQuestion()
      area.requestFocus()
      pick(index)
    }
    list.setOnMouseClicked(_ => take())
    list.setOnKeyPressed(event =>
      if event.getCode == KeyCode.ENTER then
        take()
        event.consume()
      else if event.getCode == KeyCode.ESCAPE then
        refused()
        hideQuestion()
        area.requestFocus()
        event.consume()
    )
    popup.setOnHidden(_ => if this.question.exists(_._1 eq popup) then this.question = None)
    this.question = Some(popup ->
      (() =>
        list.setFocusTraversable(true)
        list.requestFocus()
        list.getSelectionModel.select(0)
      ))
    val at = area.getCaretBounds
    if at.isPresent then popup.show(area, at.get.getMinX, at.get.getMaxY + 6)
    else
      val bounds = area.localToScreen(area.getBoundsInLocal)
      popup.show(area, bounds.getMinX + 90, bounds.getMinY + 60)
    if now then answer()
  area.addEventFilter(
    javafx.scene.input.KeyEvent.KEY_PRESSED,
    event =>
      if event.getCode == KeyCode.ESCAPE then hideQuestion()
  )

  // Commands

  /** Asks for the class under the cursor or in its line. False when nothing there needs an import. */
  def askAtCaret(otherwise: () => Unit = () => ()): Boolean =
    val text = area.getText
    val at = area.getCaretPosition
    val name = text.take(at).reverseIterator.takeWhile(word).mkString.reverse + text.drop(at).takeWhile(word)
    val line = "\\w+".r.findAllIn(area.getText(area.getCurrentParagraph)).toSet
    val exact = ide.exact(text, line)
    exact.foreach(_.thenAccept(found =>
      Platform.runLater(() =>
        if area.getText == text then
          val before = area.getText(area.getCurrentParagraph).take(area.getCaretColumn)
          found.find(_._1 == name).orElse(found.sortBy(item => -before.lastIndexOf(item._1)).headOption) match
            case Some((_, Vector(only))) => bringIn(only)
            case Some(item)              =>
              askExact(item, () => ())
              answer()
            case None => otherwise()
      )
    ))
    if exact.nonEmpty then return true
    val missing = Imports.missing(language, text, index(language), line)
    // The name closest to the cursor, looking back first.
    val before = area.getText(area.getCurrentParagraph).take(area.getCaretColumn)
    missing.find(_.name == name).orElse(missing.sortBy(item => -before.lastIndexOf(item.name)).headOption) match
      case Some(item) if item.choices.size == 1 =>
        edit(Imports.put(language, text, item.choices.head, limits))
        ide.status("Imported " + item.choices.head)
        true
      case Some(item) =>
        ask(item, () => ())
        answer()
      case None => false
  def organize(): Unit = if !tidied(false, "Imports are in order") then
    command(Imports.organize(language, _, limits), "Imports are in order")
  def removeUnused(): Unit =
    if !tidied(true, "Unused imports removed") then command(Imports.removeUnused(language, _), "Unused imports removed")

  /** The program's edits name lines of the text it was given, so another text gets none of them. */
  private def tidied(removeOnly: Boolean, done: String): Boolean =
    val text = area.getText
    ide.tidy(removeOnly)(edits =>
      if area.getText == text then command(TextEdit(_, edits), done)
      else ide.status("The text changed meanwhile, try again")
    )
  def expandStars(): Unit =
    val (after, unknown) = Imports.expand(language, area.getText, index(language))
    val same = after == area.getText
    edit(after)
    ide.status(if unknown.nonEmpty then "aivrelon does not know the classes of " + unknown.mkString(", ")
    else if same then "There are no star imports" else "Every used class has its own line now")
  def addMissing(): Unit =
    val text = area.getText
    val exact = ide.exact(text, _ => true)
    exact.foreach(_.thenAccept(found =>
      Platform.runLater(() =>
        if area.getText == text then
          val (one, several) = found.partition(_._2.size == 1)
          if found.isEmpty then ide.status("Nothing is missing")
          else if one.nonEmpty then
            bringIn(one.head._2.head)
            if found.size > 1 then addMissing()
          else
            askExact(several.head, () => if several.size > 1 then addMissing())
            answer()
      )
    ))
    if exact.isEmpty then addKnown(text)
  private def addKnown(text: String): Unit =
    val classes = index(language)
    val (one, several) = Imports.missing(language, text, classes).partition(_.choices.size == 1)
    edit(one.foldLeft(text)((code, item) => Imports.put(language, code, item.choices.head, limits)))
    ide.status(if one.isEmpty && several.isEmpty then "Nothing is missing"
    else if one.isEmpty then "Choose what you mean" else "Added " + one.map(_.name).mkString(", "))
    def rest(items: Vector[Imports.Missing]): Unit = items.headOption.foreach { item =>
      ask(item, () => rest(items.tail))
      answer()
    }
    rest(several)
  private def command(change: String => String, done: String): Unit =
    val after = change(area.getText)
    if after == area.getText then ide.status("Nothing to change")
    else
      edit(after)
      ide.status(done + ", Undo brings them back")

  /** Classes for the list of Complete Code. Their import comes with them. */
  def completions(prefix: String): Vector[Completion] =
    if !hasClasses(language) || prefix.length < 2 || !prefix.head.isLetter || prefix.contains('.') then Vector.empty
    else
      val known = index(language)
      val own = found.iterator.filter((name, item) => !name.startsWith("/") && space(language).contains(item._1))
        .flatMap(_._2._2.classes).map(path =>
          path.substring(path.lastIndexOf('.') + 1)
        ).toSet
      known.matching(prefix, 40, own).map((name, path) =>
        Completion(name, name, path.stripSuffix("." + name), path = Some(path))
      )
  def bring(path: String): Unit =
    val text = area.getText
    if Imports.missing(language, text, index(language), _ == path.split('.').last).exists(_.choices.contains(path)) then
      edit(Imports.put(language, text, path, limits))

object EditorImports:
  trait Ide:
    def file: SourceFile

    /** The editor is being filled with another file. */
    def loading: Boolean

    /** The fields of a snippet are being filled in. */
    def filling: Boolean
    def status(text: String): Unit

    /** Whether a debugger can stop in this file. */
    def canStop: Boolean = false
    def breakpoint(line: Int, on: Boolean): Unit = ()
    def condition(line: Int, text: Option[String]): Unit = ()

    /** Asks for the condition of a line; None when the user changes nothing. A condition goes away with its breakpoint.
      */
    def askCondition(line: Int, now: String): Option[String] = None

    /** A program that knows the language exactly and says what brings the unknown names. None when there is none. */
    def exact(text: String, only: String => Boolean): Option[CompletableFuture[Vector[(String, Vector[ServerFix])]]] =
      None

    /** False when no program does it. */
    def tidy(removeOnly: Boolean)(done: Vector[TextEdit] => Unit): Boolean = false

    /** Gives a small window the look of the theme. */
    def dress(box: javafx.scene.Parent): Unit
