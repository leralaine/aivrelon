package forge
import javafx.application.Platform
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try
import scala.util.chaining.*

/** The file tree, new files, tabs, find and replace. A part of the main window. */
private[forge] trait IdeFiles:
  app: ForgeIde =>

  private[forge] lazy val treeMenu: TreeMenu = TreeMenu(
    ui,
    fileTree,
    new TreeMenu.Ide:
      def root: Option[Path] = project.map(_.root)
      def demoFolder: Path =
        val home = Path.of(sys.props("user.home"))
        home.resolve(TreeFiles.freeName(home, "aivrelon-demo", isFolder = true))
      def saveDemo(): Option[Path] =
        val folder = demoFolder
        try
          Files.createDirectories(folder.resolve("src"))
          DemoData.files.foreach(file => Files.writeString(folder.resolve("src").resolve(file.name), file.code))
          switchProject(Some(Project.scan(folder)), settled = true)
          project.map(_.root)
        catch
          case error: Exception =>
            ui.error("Cannot save the demo project", InBackground.message(error))
            None
      def extensions: Set[String] = files.map(file => TreeFiles.extension(file.name)).toSet
      def settle(): Boolean = bridge.settleEdits()
      def lock(on: Boolean): Unit =
        editorLocked = on
        codeArea.setDisable(on)
        fileTree.setDisable(on)
      def refresh(moved: String => String, show: Option[String], open: Boolean): Unit =
        val wasOpen = project.fold(Set.empty[String])(_ =>
          editorTabs.getTabs.asScala.map(tab => moved(tab.getUserData.asInstanceOf[SourceFile].name)).toSet
        )
        reloadProject(
          () =>
            show.foreach { name =>
              if open then
                project.foreach(found =>
                  found.at(found.root.resolve(name)) match
                    case Right(file) =>
                      openFile(file)
                      codeArea.requestFocus()
                    case Left(_) => ()
                )
              // A file that stays closed, or a folder, is only chosen in the tree.
              if !open || !wasOpen(name) && currentFile.name != name then chooseInTree(name)
            },
          moved
        )
      def quietly(work: => Unit): Unit =
        val before = selectingFile
        selectingFile = true
        try work
        finally selectingFile = before
      def outside(work: => Unit): Unit =
        try work
        catch case error: Exception => ui.error("This did not work", InBackground.message(error))
      def status(text: String): Unit = setStatus(text)
  )

  /** Chooses a file or folder of the tree on disk, opening the folders above it. */
  private[forge] def chooseInTree(name: String): Unit =
    if search.getText.isEmpty then
      var item = fileTree.getRoot
      val parts = name.split('/')
      parts.foreach { part =>
        if item != null then
          item.setExpanded(true)
          item = item.getChildren.asScala.find(_.getValue == part).orNull
      }
      if item != null then
        selectingFile = true
        try
          fileTree.getSelectionModel.select(item)
          fileTree.scrollTo((fileTree.getRow(item) - 3).max(0))
        finally selectingFile = false

  private[forge] def newFile(): Unit = treeMenu.newFile()
  private[forge] def newFile(name: String, text: String): Unit = project.foreach { open =>
    Project.create(open.root, name) match
      case Left(reason) => ui.error("Cannot create this file", reason)
      case Right(path)  =>
        if text.nonEmpty then Files.writeString(open.root.resolve(path), text)
        reloadProject(() =>
          files.find(_.name == path) match
            case Some(file) =>
              openFile(file)
              codeArea.requestFocus()
            case None => setStatus(path + " was created, but aivrelon does not show this kind of file")
        )
  }

  /** Closes the window in front, or the open file when only the main window is there. */
  private[forge] def closeFront(): Unit = otherWindow match
    case Some(stage) =>
      val event = javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)
      javafx.event.Event.fireEvent(stage, event)
      if !event.isConsumed && stage.isShowing then stage.close()
    case None => Option(editorTabs.getSelectionModel.getSelectedItem).foreach { tab =>
        if editorTabs.getTabs.size < 2 then setStatus("The last file stays open")
        else
          val event = javafx.event.Event(Tab.TAB_CLOSE_REQUEST_EVENT)
          Option(tab.getOnCloseRequest).foreach(_.handle(event))
          if !event.isConsumed then
            editorTabs.getTabs.remove(tab)
            Option(tab.getOnClosed).foreach(_.handle(javafx.event.Event(Tab.CLOSED_EVENT)))
      }
  private[forge] def switchTab(by: Int): Unit =
    val count = editorTabs.getTabs.size
    if count > 1 then
      editorTabs.getSelectionModel.select(Math.floorMod(editorTabs.getSelectionModel.getSelectedIndex + by, count))

  private[forge] var searched = ""
  private[forge] def oneLineSelection: String =
    Option(codeArea.getSelectedText).filter(text => text.nonEmpty && !text.contains('\n')).getOrElse("")
  private[forge] def findInFile(): Unit =
    ui.prompt(
      "Find in " + shortName(currentFile),
      "Text",
      "Find",
      Some(oneLineSelection).filter(_.nonEmpty).getOrElse(searched)
    ).foreach { text =>
      searched = text
      jumpTo(codeArea.getSelection.getStart, forward = true)
    }
  private[forge] def findAgain(forward: Boolean): Unit =
    if searched.isEmpty then findInFile()
    else jumpTo(if forward then codeArea.getSelection.getEnd else codeArea.getSelection.getStart, forward)
  private[forge] def jumpTo(from: Int, forward: Boolean): Unit =
    TextTools.find(editorText, searched, from, forward) match
      case Some(at) =>
        codeArea.selectRange(at, at + searched.length)
        codeArea.showParagraphAtTop((codeArea.getCurrentParagraph - 8).max(0))
        codeArea.requestFollowCaret()
        codeArea.requestFocus()
        setStatus("Found \"" + searched + "\"")
      case None => setStatus("\"" + searched + "\" is not in this file")
  private[forge] def replaceInFile(): Unit = inEditor {
    val from = TextField(Some(oneLineSelection).filter(_.nonEmpty).getOrElse(searched))
    val to = TextField()
    val ok = ButtonType("Replace all", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "Replace",
      "Replace in " + shortName(currentFile),
      VBox(12, Ui.field("Find", from), Ui.field("Replace with", to)),
      420,
      null,
      ButtonType.CANCEL,
      ok
    )
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(from.textProperty().isEmpty)
    dialog.setOnShown(_ => (if from.getText.isEmpty then from else to).requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
      searched = from.getText
      changed(TextTools.replaceAll(editorText, from.getText, to.getText), "Replaced")
  }
  private[forge] def renameInFile(): Unit =
    val word = Some(oneLineSelection).filter(TextTools.isName).getOrElse {
      val text = editorText
      val at = codeArea.getCaretPosition
      def part(char: Char) = char.isLetterOrDigit || char == '_' || char == '$'
      text.take(at).reverseIterator.takeWhile(part).mkString.reverse + text.drop(at).takeWhile(part)
    }
    if !TextTools.isName(word) then setStatus("Put the cursor on a name first")
    else if help.active then renameEverywhere(word)
    else
      renameContext(word) { context =>
        ui.prompt(s"Rename $word in this file", word, "Rename", word, context).filter(_ != word).foreach { name =>
          if TextTools.isName(name) then changed(TextTools.rename(editorText, word, name), "Renamed")
          else setStatus(s"\"$name\" cannot be a name")
        }
      }

  /** Takes a Java method away only when nothing in the project names it. */
  private[forge] def safeDelete(): Unit =
    val text = editorText
    val source = Analyzer.Source(currentFile.name, currentFile.language, text)
    JavaCode.method(source, codeArea.getCurrentParagraph) match
      case _ if currentFile.language != Language.Java => setStatus("Safe Delete works for Java methods")
      case None                                       => setStatus("Put the cursor in the method to delete")
      case Some((name, from, to))                     =>
        val word = ("(?<![\\w$])" + java.util.regex.Pattern.quote(name) + "(?![\\w$])").r
        val rest = text.substring(0, from) + text.substring(to)
        val (opened, open, all) = (currentFile, project, files)
        val memory = all.map(file => file -> open.fold(Some(file.code))(_.loaded(file))).toMap
        setStatus("Looking for " + name + " in the project…")
        searching { _ =>
          var unread = Vector.empty[String]
          val places = all.map(file =>
            file.name -> word.findAllIn(Analyzer.blank(
              if file == opened then rest
              else
                memory(file).orElse(open.flatMap(found => Try(found.peek(file)).toOption)).getOrElse {
                  unread :+= file.name
                  ""
                }
            )).size
          ).filter(_._2 > 0)
          places -> unread
        } { found =>
          if currentFile == opened && editorText == text then
            found.foreach((places, unread) => delete(name, places, unread, rest, text))
          else setStatus("The text changed meanwhile. Try again")
        }

  private lazy val searching = Tasks.Latest()
  private def delete(
    name: String,
    places: Vector[(String, Int)],
    unread: Vector[String],
    rest: String,
    text: String
  ): Unit =
    if places.isEmpty && project.exists(_.truncated) then
      ui.error(s"Cannot tell whether $name is used", "The project is very large and not all of its files are searched.")
    else if places.isEmpty && unread.nonEmpty then
      ui.error(s"Cannot tell whether $name is used", "These files cannot be read:\n" + unread.take(12).mkString("\n"))
    else if places.nonEmpty then
      ui.error(s"$name is still used", places.take(12).map((file, count) => s"$file ($count)").mkString("\n"))
    else if ui.confirm(
        s"Delete the method $name?",
        "Nothing in the project names it. Undo brings it back.",
        "Delete",
        danger = true
      ) && editorText == text
    then
      imports.edit(rest)
      setStatus("Deleted " + name)

  /** New parameters for a Java method; the calls in the whole project follow. */
  private[forge] def changeSignature(): Unit =
    val (opened, text, line) = (currentFile, editorText, codeArea.getCurrentParagraph)
    val here = Analyzer.Source(opened.name, opened.language, text)
    JavaCode.signature(here, line).filter(_ => opened.language == Language.Java) match
      case None        => setStatus("Put the cursor in a Java method")
      case Some(found) =>
        ui.prompt(
          "Change signature of " + found.name,
          "int count, String name = \"x\"",
          "Preview",
          found.parameters.mkString(", "),
          "Parameters in their new order. A new one needs a value for the existing calls after =. Comments are not changed."
        ).foreach { wanted =>
          val others = if project.isEmpty then Vector.empty
          else
            files.filter(file => file != opened && (file.language == Language.Java || file.language == Language.Kotlin))
          val texts = textsBeside
          setStatus("Reading the calls of " + found.name + "…")
          searching { _ =>
            val read = others.map(file => file -> texts(file)).toMap
            read -> JavaCode.change(
              here +: others.map(file => Analyzer.Source(file.name, file.language, read(file))),
              opened.name,
              line,
              wanted
            )
          } { answer =>
            if currentFile != opened || editorText != text then setStatus("The text changed meanwhile. Try again")
            else
              answer.fold(error => Left(InBackground.message(error)), (_, result) => result) match
                case Left(reason)  => ui.error("The signature cannot be changed", reason)
                case Right(result) =>
                  val read = answer.get._1
                  val changedOthers = others.filter(file => result.texts.contains(file.name))
                  val shown = result.calls.take(15).mkString("\n") +
                    (if result.calls.size > 15 then s"\nand ${result.calls.size - 15} more" else "")
                  val words = (if result.calls.isEmpty then "No calls were found." else "The calls become:\n" + shown) +
                    (if changedOthers.isEmpty then "" else "\n\nOther files are saved at once.")
                  if result.texts.nonEmpty && ui.confirm(s"Change ${found.name}?", words, "Change") &&
                    currentFile == opened && editorText == text
                  then
                    try
                      rewrite(changedOthers.map(file => (file, read(file), result.texts(file.name))))
                      result.texts.get(opened.name).foreach(imports.edit)
                      markTabs()
                      if changedOthers.nonEmpty then vcs.refresh()
                      setStatus("Changed " + found.name)
                    catch case error: Exception => ui.error("Cannot change every file", Problems.text(error))
          }
        }

  /** The same lines in several places of the project. */
  private[forge] def findDuplicates(): Unit =
    val code = files.filter(file => state.languageEnabled(file.language) && file.language != Language.Text).take(2000)
    val read = code.map(file => file.name -> (if file == currentFile then editorText else textOf(file)))
    val open = project
    setStatus("Looking for repeated code…")
    Thread.ofVirtual().start { () =>
      val found = Duplicates.find(read).take(200)
      Platform.runLater { () =>
        if project == open then
          if found.isEmpty then setStatus("No piece of 6 lines or more stands twice")
          else
            val list = ListView[(String, Option[Duplicates.Place])]()
            found.foreach { group =>
              list.getItems.add(s"${group.lines} lines in ${group.places.size} places" -> None)
              group.places.foreach(place =>
                list.getItems.add(s"      ${place.file}  ·  lines ${place.from + 1}–${place.to + 1}" -> Some(place))
              )
            }
            list.setCellFactory(_ =>
              new ListCell[(String, Option[Duplicates.Place])]:
                override protected def updateItem(item: (String, Option[Duplicates.Place]), empty: Boolean): Unit =
                  super.updateItem(item, empty)
                  setText(if empty || item == null then null else item._1)
            )
            list.getSelectionModel.selectedItemProperty.addListener((_, _, item) =>
              if item != null then
                item._2.foreach(place =>
                  files.find(_.name == place.file).foreach { file =>
                    openFile(file)
                    showLine(place.from)
                  }
                )
            )
            setStatus(s"${found.size} repeated piece${if found.size == 1 then "" else "s"}")
            ui.window("Duplicates", VBox(list).tap(_ => VBox.setVgrow(list, Priority.ALWAYS)), 620, 420).show()
      }
    }
