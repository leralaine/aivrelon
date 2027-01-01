package forge
import java.nio.file.Path
import scala.util.Try

/** Renaming, changing signatures, reformatting. A part of the main window. */
private[forge] trait IdeRefactoring:
  app: ForgeIde =>

  /** Writes new texts into files of the project that are not in front. Each comes with the text the new one was made
    * from: when one of them has another by now, nothing is written. When one cannot be written, the others get their
    * old text back.
    */
  private[forge] def rewrite(changes: Vector[(SourceFile, String, String)]): Unit = project.foreach { open =>
    val wasOpen = changes.map(_._1).filter(openedFiles.contains).toSet
    var written = Vector.empty[(SourceFile, String)]
    try
      changes.foreach { (file, before, _) =>
        open.load(file)
        open.unchanged(file)
        require(file.code == before, "File changed in the meantime: " + file.name)
      }
      changes.foreach { (file, before, after) =>
        file.code = after
        try open.save(file)
        catch
          case error: Exception =>
            file.code = before
            throw error
        written :+= file -> before
      }
    catch
      case error: Exception =>
        written.foreach((file, before) => Try { file.code = before; open.save(file) })
        throw error
    finally
      changes.foreach { (file, _, _) =>
        if !wasOpen(file) then open.release(file)
        open.paths.get(file).foreach(help.closed)
      }
  }

  /** What is declared by this name and where the name stands, so the person sees it before deciding. */
  private[forge] def renameContext(word: String)(done: String => Unit): Unit =
    val (opened, text) = (currentFile, editorText)
    val here = Analyzer.Source(opened.name, opened.language, text)
    val (some, texts) = (files.take(1000), textsBeside)
    contexts(_ => context(word, opened, here, some, texts)) { found =>
      if currentFile == opened && editorText == text then done(found.getOrElse(""))
      else setStatus("The text changed meanwhile. Try again")
    }
  private lazy val contexts = Tasks.Latest()
  private def context(
    word: String,
    opened: SourceFile,
    here: Analyzer.Source,
    some: Vector[SourceFile],
    texts: SourceFile => String
  ): String =
    val declared = LanguageSupport.of(here.language).refactoring.symbols.fold(Vector.empty[String])(reader =>
      reader.read(Vector(here)).filter(_.name == word).map(symbol => symbol.label + "  ·  line " + (symbol.line + 1))
    )
    val pattern = ("(?<![\\w$])" + java.util.regex.Pattern.quote(word) + "(?![\\w$])").r
    val places = some.map(file =>
      file.name -> pattern.findAllIn(Analyzer.blank(if file == opened then here.text else texts(file))).size
    ).filter(_._2 > 0)
    val total = places.map(_._2).sum
    (declared.take(3) :+ s"The name stands $total time${if total == 1 then "" else "s"} in ${places.size} file${
        if places.size == 1 then "" else "s"
      }:").mkString("\n") +
      "\n" + places.take(8).map((name, count) => s"  $name ($count)").mkString("\n") +
      (if places.size > 8 then s"\n  and ${places.size - 8} more" else "")

  /** The program of the language finds every place, also in other files. */
  private[forge] def renameEverywhere(word: String): Unit =
    val (file, text, at) = (currentFile, editorText, codeArea.getCaretPosition)
    renameContext(word)(context =>
      ui.prompt(s"Rename $word", word, "Rename", word, context).filter(_ != word).foreach { name =>
        if !TextTools.isName(name) then setStatus(s"\"$name\" cannot be a name")
        else
          help.rename(at, name) {
            case Left(reason)                                          => setStatus(reason)
            case Right(_) if currentFile != file || editorText != text =>
              setStatus("The text changed meanwhile. Try again")
            case Right(edits) => project.foreach { open =>
                val places = open.paths.map(_.swap)
                val (known, unknown) = edits.toVector.partition((path, _) => places.contains(path))
                val others = known.filter((path, _) => places(path) != file)
                if unknown.nonEmpty then
                  ui.error("Cannot rename " + word, "It is also used outside of this project: " + unknown.head._1)
                else
                  // Read before the question, so a change made while it is open is noticed.
                  val texts = others.map { (path, changes) =>
                    val before = textOf(places(path))
                    (places(path), before, TextEdit(before, changes))
                  }
                  if others.isEmpty || ui.confirm(
                      s"Rename $word in ${known.size} files?",
                      others.map((path, _) => places(path).name).sorted.take(12).mkString("\n") +
                        (if others.size > 12 then s"\nand ${others.size - 12} more" else "") +
                        "\n\nThese files are saved at once.",
                      "Rename"
                    )
                  then
                    try
                      rewrite(texts)
                      known.find((path, _) => places(path) == file).foreach((_, changes) =>
                        imports.edit(TextEdit(text, changes))
                      )
                      markTabs()
                      if others.nonEmpty then vcs.refresh()
                      setStatus(s"Renamed in ${known.size} file${if known.size == 1 then "" else "s"}")
                    catch case error: Exception => ui.error("Cannot rename in every file", Problems.text(error))
              }
          }
      }
    )
  private[forge] def changed(result: (String, Int), what: String): Unit =
    if result._2 > 0 then replaceEditorText(result._1)
    codeArea.requestFocus()
    setStatus(if result._2 == 0 then "Nothing to change"
    else s"$what ${result._2} place${if result._2 == 1 then "" else "s"}, Undo brings them back")

  /** Names, indents, line breaks and imports of the open file; a rename also changes the other files. */
  private[forge] def reformat(): Unit =
    val (opened, text) = (currentFile, editorText)
    val others = if project.isEmpty then Vector.empty
    else files.filter(file => file != opened && LanguageSupport.related(opened.language, file.language))
    val read = others.map(file => file -> textOf(file)).toMap
    Reformat(
      Analyzer.Source(opened.name, opened.language, text),
      others.map(file => Analyzer.Source(file.name, file.language, read(file)))
    ) match
      case Left(problem) => setStatus(problem)
      case Right(result) =>
        val changedOthers = others.filter(file => result.others.contains(file.name))
        if result.text == text && changedOthers.isEmpty then
          setStatus(if result.kept.isEmpty then "The code already follows the conventions"
          else "Left as it is: " + result.kept.head)
        else if changedOthers.isEmpty || ui.confirm(
            s"Rename in ${changedOthers.size + 1} files?",
            result.renamed.map(_ + " → " + _).mkString("\n") + "\n\nAlso changed and saved at once:\n" +
              changedOthers.map(_.name).sorted.take(12).mkString("\n"),
            "Reformat"
          )
        then
          try
            rewrite(changedOthers.map(other => (other, read(other), result.others(other.name))))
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
      val lines = editorText.split("\n", -1).toVector
      val first =
        codeArea.offsetToPosition(selection.getStart, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor
      // A selection that ends at the start of a line does not mean that line.
      val last = codeArea.offsetToPosition(
        (selection.getEnd - (if selection.getLength > 0 then 1 else 0)).max(selection.getStart),
        org.fxmisc.richtext.model.TwoDimensional.Bias.Forward
      ).getMajor
      replaceEditorText((lines.take(first) ++ mark.fold(TextTools.toggleComment(
        lines.slice(first, last + 1),
        pair.get
      ))(TextTools.toggleComment(lines.slice(first, last + 1), _)) ++ lines.drop(last + 1)).mkString("\n"))
      if selection.getLength > 0 then codeArea.selectRange(first, 0, last, codeArea.getParagraphLength(last))

  /** Only the part that differs is replaced, so the cursor stays and one Undo brings everything back. */
  private[forge] def replaceEditorText(after: String): Unit =
    val before = editorText
    if before != after then
      val start = before.lazyZip(after).takeWhile(_ == _).size
      val end = before.drop(start).reverseIterator.zip(after.drop(start).reverseIterator).takeWhile(_ == _).size
      codeArea.getUndoManager.preventMerge()
      codeArea.replaceText(start, before.length - end, after.substring(start, after.length - end))
      codeArea.getUndoManager.preventMerge()
