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

/** Renaming, changing signatures, reformatting. A part of the main window. */
private[forge] trait IdeRefactoring:
  app: ForgeIde =>

  /** Writes new texts into files of the project that are not in front. */
  private[forge] def rewrite(changes: Vector[(SourceFile, String)]): Unit = project.foreach(open => changes.foreach { (file, text) =>
    val wasOpen = openedFiles.contains(file)
    open.load(file)
    file.code = text
    open.save(file)
    if !wasOpen then open.release(file)
    open.paths.get(file).foreach(help.closed)
  })

  /** What is declared by this name and where the name stands, so the person sees it before deciding. */
  private[forge] def renameContext(word: String): String =
    val here = Analyzer.Source(currentFile.name, currentFile.language, codeArea.getText)
    val declared = if here.language == Language.Java then JavaCode.symbols(Vector(here)).filter(_.name == word).map(symbol => symbol.label + "  ·  line " + (symbol.line + 1)) else Vector.empty
    val pattern = ("(?<![\\w$])" + java.util.regex.Pattern.quote(word) + "(?![\\w$])").r
    val places = files.take(1000).map(file => file.name -> pattern.findAllIn(Analyzer.blank(if file == currentFile then here.text else textOf(file))).size).filter(_._2 > 0)
    val total = places.map(_._2).sum
    (declared.take(3) :+ s"The name stands $total time${if total == 1 then "" else "s"} in ${places.size} file${if places.size == 1 then "" else "s"}:") .mkString("\n") +
      "\n" + places.take(8).map((name, count) => s"  $name ($count)").mkString("\n") + (if places.size > 8 then s"\n  and ${places.size - 8} more" else "")
  /** The program of the language finds every place, also in other files. */
  private[forge] def renameEverywhere(word: String): Unit =
    val (file, text, at) = (currentFile, codeArea.getText, codeArea.getCaretPosition)
    ui.prompt(s"Rename $word", word, "Rename", word, renameContext(word)).filter(_ != word).foreach { name =>
      if !TextTools.isName(name) then setStatus(s"\"$name\" cannot be a name")
      else help.rename(at, name) {
        case Left(reason) => setStatus(reason)
        case Right(_) if currentFile != file || codeArea.getText != text => setStatus("The text changed meanwhile. Try again")
        case Right(edits) => project.foreach { open =>
          val places = open.paths.map(_.swap)
          val (known, unknown) = edits.toVector.partition((path, _) => places.contains(path))
          val others = known.filter((path, _) => places(path) != file)
          if unknown.nonEmpty then ui.error("Cannot rename " + word, "It is also used outside of this project: " + unknown.head._1)
          else if others.isEmpty || ui.confirm(s"Rename $word in ${known.size} files?", others.map((path, _) => places(path).name).sorted.take(12).mkString("\n") + (if others.size > 12 then s"\nand ${others.size - 12} more" else "") + "\n\nThese files are saved at once.", "Rename") then
            try
              others.foreach { (path, changes) =>
                val other = places(path)
                val opened = openedFiles.contains(other)
                open.load(other)
                other.code = TextEdit(other.code, changes)
                open.save(other)
                if !opened then open.release(other)
                help.closed(path)
              }
              known.find((path, _) => places(path) == file).foreach((_, changes) => imports.edit(TextEdit(text, changes)))
              markTabs()
              if others.nonEmpty then vcs.refresh()
              setStatus(s"Renamed in ${known.size} file${if known.size == 1 then "" else "s"}")
            catch case error: Exception => ui.error("Cannot rename in every file", Problems.text(error))
        }
      }
    }
  private[forge] def changed(result: (String, Int), what: String): Unit =
    if result._2 > 0 then replaceEditorText(result._1)
    codeArea.requestFocus()
    setStatus(if result._2 == 0 then "Nothing to change" else s"$what ${result._2} place${if result._2 == 1 then "" else "s"}, Undo brings them back")
  /** Names, indents, line breaks and imports of the open file; a rename also changes the other files. */
  private[forge] def reformat(): Unit =
    val (opened, text) = (currentFile, codeArea.getText)
    val others = if project.isEmpty then Vector.empty else files.filter(file => file != opened && (file.language == Language.Java || file.language == Language.Kotlin))
    Reformat(Analyzer.Source(opened.name, opened.language, text), others.map(file => Analyzer.Source(file.name, file.language, textOf(file)))) match
      case Left(problem) => setStatus(problem)
      case Right(result) =>
        val changedOthers = others.filter(file => result.others.contains(file.name))
        if result.text == text && changedOthers.isEmpty then setStatus(if result.kept.isEmpty then "The code already follows the conventions" else "Left as it is: " + result.kept.head)
        else if changedOthers.isEmpty || ui.confirm(s"Rename in ${changedOthers.size + 1} files?",
            result.renamed.map(_ + " → " + _).mkString("\n") + "\n\nAlso changed and saved at once:\n" + changedOthers.map(_.name).sorted.take(12).mkString("\n"), "Reformat") then
          try
            rewrite(changedOthers.map(other => other -> result.others(other.name)))
            imports.edit(result.text)
            markTabs()
            if changedOthers.nonEmpty then vcs.refresh()
            val names = if result.renamed.isEmpty then "" else s", renamed ${result.renamed.size}"
            val left = result.kept.headOption.fold("")(". Left as it is: " + _)
            setStatus(s"Reformatted$names$left")
          catch case error: Exception => ui.error("Cannot reformat every file", Problems.text(error))
  private[forge] def commentLines(): Unit =
    val mark = TextTools.commentMark(currentFile.name, currentFile.language)
    val pair = TextTools.commentPair(currentFile.name)
    if mark.isEmpty && pair.isEmpty then setStatus("This kind of file has no line comments")
    else
      val selection = codeArea.getSelection
      val lines = codeArea.getText.split("\n", -1).toVector
      val first = codeArea.offsetToPosition(selection.getStart, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      // A selection that ends at the start of a line does not mean that line.
      val last = codeArea.offsetToPosition((selection.getEnd - (if selection.getLength > 0 then 1 else 0)).max(selection.getStart), org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      replaceEditorText((lines.take(first) ++ mark.fold(TextTools.toggleComment(lines.slice(first, last + 1), pair.get))(TextTools.toggleComment(lines.slice(first, last + 1), _)) ++ lines.drop(last + 1)).mkString("\n"))
      if selection.getLength > 0 then codeArea.selectRange(first, 0, last, codeArea.getParagraphLength(last))

  /** Only the part that differs is replaced, so the cursor stays and one Undo brings everything back. */
  private[forge] def replaceEditorText(after: String): Unit =
    val before = codeArea.getText
    if before != after then
      val start = before.lazyZip(after).takeWhile(_ == _).size
      val end = before.drop(start).reverseIterator.zip(after.drop(start).reverseIterator).takeWhile(_ == _).size
      codeArea.getUndoManager.preventMerge()
      codeArea.replaceText(start, before.length - end, after.substring(start, after.length - end))
      codeArea.getUndoManager.preventMerge()
