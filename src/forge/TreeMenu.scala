package forge

import javafx.geometry.Side
import javafx.scene.control.*
import javafx.scene.input.{Clipboard, ClipboardContent, KeyCode, KeyEvent, MouseButton, MouseEvent}
import javafx.scene.layout.VBox
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** The menu of the project tree, like in IntelliJ IDEA: the right button, and the same keys. */
final class TreeMenu(ui: Ui, tree: TreeView[String], ide: TreeMenu.Ide):
  private val menu = ContextMenu()
  private var clipboard = Option.empty[(Path, Boolean)]

  /** The place of a row inside the project. Empty for the project itself. */
  private def inside(item: TreeItem[String]): String =
    val names = Iterator.iterate(item)(_.getParent).takeWhile(_ != tree.getRoot).map(_.getValue).toVector.reverse
    if ide.root.isEmpty && names.nonEmpty && names.head != "src" then "src/" + names.mkString("/")
    else names.mkString("/")

  private def chosen: String = Option(tree.getSelectionModel.getSelectedItem).fold("")(inside)

  /** The demo has no folder on disk, so one is made before the first change of a file. */
  private def onDisk(place: String)(work: (Path, Path) => Unit): Unit =
    ide.root.orElse {
      Option.when(ui.confirm(
        "The demo project has no folder yet",
        "To work with files, aivrelon saves it as a real folder:\n" + ide.demoFolder + "\n\nIt opens right after that.",
        "Create the folder"
      ))(()).flatMap(_ => ide.saveDemo())
    }.foreach { root =>
      val path = if place.isEmpty then root else root.resolve(place)
      work(root, path)
    }

  private def folderOf(path: Path): Path = if Files.isDirectory(path) then path else path.getParent

  /** Where a new thing will be made, as said to the person. */
  private def shown(root: Path, path: Path): String =
    val folder = folderOf(path)
    if folder == root then "the project folder" else root.relativize(folder).toString + "/"

  private def done[A](result: Either[String, A])(work: A => Unit): Unit = result match
    case Left(reason) => ui.error("This did not work", reason)
    case Right(value) => work(value)

  private def show(root: Path, path: Path, open: Boolean): Unit =
    ide.refresh(identity, Some(TreeFiles.slashed(root.relativize(path))), open)

  private def ask(headline: String, hint: String, action: String, initial: String = ""): Option[String] =
    ui.prompt(headline, hint, action, initial)

  def newFile(place: String = chosen): Unit = onDisk(place) { (root, path) =>
    ask("New file in " + shown(root, path), "name.txt or folder/name.txt", "Create").filter(_ => ide.settle()).foreach {
      name =>
        done(TreeFiles.createFile(root, folderOf(path), name))(show(root, _, true))
    }
  }

  private def newFolder(place: String, isPackage: Boolean): Unit = onDisk(place) { (root, path) =>
    ask(
      (if isPackage then "New package in " else "New directory in ") + shown(root, path),
      if isPackage then "com.example.web" else "name or name/inside",
      "Create"
    ).filter(_ => ide.settle()).foreach { name =>
      done(TreeFiles.createFolder(root, folderOf(path), if isPackage then name.replace('.', '/') else name))(show(
        root,
        _,
        false
      ))
    }
  }

  private def newType(place: String, title: String, extension: String): Unit = onDisk(place) { (root, path) =>
    val name = TextField()
    name.setPromptText("Name")
    val kind = ComboBox[String]()
    kind.getItems.setAll(TreeFiles.kinds(extension).map(_._1)*)
    kind.getSelectionModel.selectFirst()
    val ok = ButtonType("Create", ButtonBar.ButtonData.OK_DONE)
    val dialog = ui.dialog(
      "New " + title,
      "New " + title,
      VBox(12, Ui.field("Name", name), Ui.field("Kind", kind)),
      420,
      null,
      ButtonType.CANCEL,
      ok
    )
    dialog.getDialogPane.lookupButton(ok).disableProperty().bind(name.textProperty().isEmpty)
    dialog.setOnShown(_ => name.requestFocus())
    if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok && ide.settle() then
      done(TreeFiles.createType(root, folderOf(path), extension, kind.getValue, name.getText))(show(root, _, true))
  }

  /** Works away from the window. Nobody writes in the editor meanwhile, so nothing typed gets lost when the folder is
    * read again.
    */
  private def busy[A](what: String)(work: => A)(after: A => Unit): Unit =
    val root = ide.root
    ide.status(what + "…")
    ide.lock(true)
    InBackground(work) { result =>
      ide.lock(false)
      result.failed.foreach(error => ui.error("This did not work", InBackground.message(error)))
      // Another project may be open by now.
      if ide.root == root then result.foreach(after)
    }

  /** Moves a file or folder and, when asked, the Java, Kotlin and Scala code that names it. */
  private def relocate(root: Path, from: Path, to: Path): Unit =
    if to.toString != from.toString && ide.settle() then
      busy("Looking for code that names " + from.getFileName)(MoveCode.plan(root, from, to)) {
        case Left(reason) =>
          if ui.confirm("The code cannot be updated", reason + "\n\nMove or rename only the file?", "Only the file")
          then finish(root, from, to, Vector.empty)
        case Right(changes) =>
          val update = ButtonType("Update code", ButtonBar.ButtonData.OK_DONE)
          val only = ButtonType("Only the file", ButtonBar.ButtonData.OTHER)
          val choice =
            if changes.isEmpty then only
            // The class inside follows its file without a question.
            else if changes.map(_.file) == Vector(to) then update
            else
              val names = changes.map(change => TreeFiles.slashed(root.relativize(change.file))).sorted
              ui.choose(
                "Also update the code that names it?",
                names.take(12).mkString("\n") + (if names.size > 12 then s"\nand ${names.size - 12} more" else "") +
                  "\n\nThese files are saved at once. Comments with the same word change too.",
                Vector(ButtonType.CANCEL, only, update)
              )
          if choice != ButtonType.CANCEL then finish(root, from, to, if choice == update then changes else Vector.empty)
      }
  private def finish(root: Path, from: Path, to: Path, changes: Vector[MoveCode.Change]): Unit =
    busy("Moving " + from.getFileName)(MoveCode.run(root, from, to, changes))(done(_) { _ =>
      val (before, after) = (TreeFiles.slashed(root.relativize(from)), TreeFiles.slashed(root.relativize(to)))
      clipboard = None
      ide.refresh(
        name =>
          if name == before then after
          else if name.startsWith(before + "/") then after + name.substring(before.length) else name,
        Some(after),
        false
      )
    })

  def rename(place: String = chosen): Unit = onDisk(place) { (root, path) =>
    if path == root then ide.status("The project folder keeps its name")
    else
      val name = path.getFileName.toString
      val input = TextField(name)
      val ok = ButtonType("Rename", ButtonBar.ButtonData.OK_DONE)
      val dialog = ui.dialog("Rename", "Rename " + name, input, 420, null, ButtonType.CANCEL, ok)
      dialog.getDialogPane.lookupButton(ok).disableProperty().bind(input.textProperty().isEmpty)
      // As in IntelliJ, the extension stays unmarked.
      dialog.setOnShown(_ =>
        javafx.application.Platform.runLater { () =>
          input.requestFocus()
          input.selectRange(
            0,
            if !Files.isDirectory(path) && name.lastIndexOf('.') > 0 then name.lastIndexOf('.') else name.length
          )
        }
      )
      if dialog.showAndWait().orElse(ButtonType.CANCEL) == ok then
        val next = input.getText.trim
        TreeFiles.badName(next) match
          case Some(reason) => ui.error("This did not work", reason)
          case None         => relocate(root, path, path.resolveSibling(next))
  }

  private def moveTo(place: String): Unit = onDisk(place) { (root, path) =>
    if path == root then ide.status("The project folder stays where it is")
    // The box cannot be empty, so the top folder is written as a slash.
    else
      ask(
        "Move " + path.getFileName,
        "Folder in the project, / for the top",
        "Move",
        Some(TreeFiles.slashed(root.relativize(path.getParent))).filter(_.nonEmpty).getOrElse("/")
      ).foreach { answer =>
        val parts = answer.split("[/\\\\]").toVector.filter(_.nonEmpty)
        parts.flatMap(TreeFiles.badName).headOption match
          case Some(reason) => ui.error("This did not work", reason)
          case None         => relocate(root, path, parts.foldLeft(root)(_.resolve(_)).resolve(path.getFileName))
      }
  }

  def cut(place: String = chosen): Unit = remember(place, move = true)
  def copy(place: String = chosen): Unit = remember(place, move = false)
  private def remember(place: String, move: Boolean): Unit = onDisk(place) { (root, path) =>
    if path != root then
      clipboard = Some(path -> move)
      val content = ClipboardContent()
      content.putFiles(java.util.List.of(path.toFile))
      content.putString(path.toString)
      Clipboard.getSystemClipboard.setContent(content)
      ide.status((if move then "Cut " else "Copied ") + path.getFileName)
  }

  /** What was cut or copied here, or files copied in Finder or Explorer. */
  private def pasted: Vector[(Path, Boolean)] =
    val files = Option(Clipboard.getSystemClipboard.getFiles).fold(Vector.empty[Path])(_.asScala.toVector.map(_.toPath))
    clipboard.filter((path, _) => files == Vector(path) && Files.exists(path)).fold(files.map(_ -> false))(Vector(_))

  def paste(place: String = chosen): Unit = onDisk(place) { (root, path) =>
    val into = folderOf(path)
    pasted match
      case Vector()             => ide.status("There is no file to paste")
      case Vector((from, true)) => relocate(root, from, into.resolve(from.getFileName))
      case found                => copies(root, found.map(_._1), into)
  }

  private def copies(root: Path, from: Vector[Path], into: Path): Unit =
    if ide.settle() then
      busy("Copying")(from.map(path =>
        TreeFiles.copy(root, path, into, TreeFiles.freeName(into, path.getFileName.toString, Files.isDirectory(path)))
      )) { results =>
        results.collectFirst { case Left(reason) => reason }.foreach(ui.error("This did not work", _))
        results.collect { case Right(path) => path }.lastOption.foreach(show(root, _, false))
      }

  private def duplicate(place: String): Unit = onDisk(place) { (root, path) =>
    if path != root then copies(root, Vector(path), path.getParent)
  }

  def delete(place: String = chosen): Unit = onDisk(place) { (root, path) =>
    if path == root then ide.status("The project folder itself is not deleted here")
    else if !TreeFiles.within(root, path) then ui.error("This did not work", "This folder is outside the project.")
    else
      val what = if Files.isDirectory(path) then "folder " + path.getFileName + " with everything in it"
      else path.getFileName.toString
      if ui.confirm(
          "Delete " + what + "?",
          path.toString + "\n\nIt goes to the Trash of this computer.",
          "Delete",
          danger = true
        ) && ide.settle()
      then
        def gone() = ide.refresh(identity, None, false)
        busy("Deleting " + path.getFileName)(TreeFiles.trash(path)) { moved =>
          if moved then gone()
          else if ui.confirm(
              "The Trash is not available",
              "Delete " + path.getFileName + " for good? It cannot be brought back.",
              "Delete for good",
              danger = true
            )
          then
            busy("Deleting " + path.getFileName)(scala.util.Try(TreeFiles.erase(path))) { erased =>
              erased.failed.foreach(error => ui.error("It cannot be deleted", InBackground.message(error)))
              gone()
            }
        }
  }

  private def toClipboard(text: String): Unit =
    val content = ClipboardContent()
    content.putString(text)
    Clipboard.getSystemClipboard.setContent(content)
    ide.status("Copied " + text)

  private def items(place: String): Vector[MenuItem] =
    val root = ide.root
    val path = root.map(folder => if place.isEmpty then folder else folder.resolve(place))
    val top = place.isEmpty
    def item(title: String, keys: String = "", disabled: Boolean = false)(action: => Unit): MenuItem =
      val result = Ui.item(title, disabled)(action)
      // Only shown: the tree itself reacts to the keys.
      if keys.nonEmpty then result.setAccelerator(javafx.scene.input.KeyCombination.valueOf(keys))
      result
    def sub(title: String, entries: MenuItem*): Menu =
      val result = Menu(title)
      result.getItems.setAll(entries*)
      result

    val languages = Vector("Java Class" -> "java", "Kotlin Class" -> "kt", "Scala Class" -> "scala", "C# Class" -> "cs")
    val used = ide.extensions
    val offered = Some(languages.filter((_, extension) => used(extension))).filter(_.nonEmpty).getOrElse(languages)
    val created = Vector(item("File")(newFile(place))) ++
      offered.map((title, extension) => item(title)(newType(place, title, extension))) ++
      Vector(SeparatorMenuItem(), item("Directory")(newFolder(place, isPackage = false))) ++
      Option.when(Vector("java", "kt", "scala").exists(used))(item("Package")(newFolder(place, isPackage = true)))

    val folder = path.exists(Files.isDirectory(_))
    val full = path.map(_.toString)
    val fromSource = for at <- root; file <- path if !top yield TreeFiles.classPath(at, file)
    val qualified = for at <- root; file <- path if !top; name <- TreeFiles.qualifiedName(at, file) yield name
    def copied(title: String, value: Option[String]) =
      item(title + value.fold("")("   " + _), disabled = value.isEmpty)(value.foreach(toClipboard))
    val paths = sub(
      "Copy Path / Reference",
      item("Absolute Path")(onDisk(place)((_, file) => toClipboard(file.toString))),
      copied("Path From Project Root", Some(place).filter(_.nonEmpty)),
      copied("File Name", full.map(_ => path.get.getFileName.toString)),
      copied("Class Path", fromSource.filter(_.nonEmpty)),
      copied(if folder then "Package Name" else "Qualified Name", qualified)
    )

    Vector(
      sub("New", created*),
      SeparatorMenuItem(),
      item("Cut", "Shortcut+X", top)(cut(place)),
      item("Copy", "Shortcut+C", top)(copy(place)),
      paths,
      item("Paste", "Shortcut+V", pasted.isEmpty)(paste(place)),
      SeparatorMenuItem(),
      item("Rename…", "Shift+F6", top)(rename(place)),
      item("Move…", "F6", top)(moveTo(place)),
      item("Duplicate", disabled = top)(duplicate(place)),
      item("Delete…", if PlatformTools.mac then "Meta+Back_Space" else "Delete", top)(delete(place)),
      SeparatorMenuItem(),
      item(if PlatformTools.mac then "Reveal in Finder" else "Show in Explorer")(onDisk(place)((_, file) =>
        ide.outside(TreeFiles.reveal(file))
      )),
      item("Open in Terminal")(onDisk(place)((_, file) => ide.outside(TreeFiles.terminal(folderOf(file))))),
      item("Reload from Disk", disabled = root.isEmpty)(if ide.settle() then
        ide.refresh(identity, Some(place).filter(_.nonEmpty), false))
    )

  /** Rows the menu cannot work with, like the placeholder of a closed folder. */
  private def real(item: TreeItem[String]): Boolean = item != null && item.getValue.nonEmpty

  private def rowAt(target: Object): Option[TreeCell[String]] =
    Iterator.iterate(target match
      case node: javafx.scene.Node => node
      case _                       => null)(_.getParent).takeWhile(_ != null).collectFirst { case cell: TreeCell[?] =>
      cell.asInstanceOf[TreeCell[String]]
    }

  private def open(item: TreeItem[String], x: Double, y: Double): Unit =
    menu.hide()
    menu.getItems.setAll(items(inside(item))*)
    menu.show(tree.getScene.getWindow, x, y)

  private def context(event: MouseEvent): Boolean =
    event.getButton == MouseButton.SECONDARY ||
      PlatformTools.mac && event.getButton == MouseButton.PRIMARY && event.isControlDown

  // The right button chooses the row without opening the file, then shows the menu.
  tree.addEventFilter(
    MouseEvent.MOUSE_PRESSED,
    event =>
      menu.hide()
      if context(event) then
        val item = rowAt(event.getTarget).flatMap(cell => Option(cell.getTreeItem)).filter(real).getOrElse(tree.getRoot)
        ide.quietly(tree.getSelectionModel.select(item))
        tree.requestFocus()
        open(item, event.getScreenX, event.getScreenY)
        event.consume()
  )
  tree.addEventFilter(MouseEvent.MOUSE_RELEASED, event => if context(event) then event.consume())
  tree.setOnContextMenuRequested(event =>
    // The menu key of a keyboard. The mouse was handled above.
    if event.isKeyboardTrigger then
      menu.getItems.setAll(items(chosen)*)
      menu.show(tree, Side.BOTTOM, 0, 0)
    event.consume()
  )
  tree.addEventFilter(
    KeyEvent.KEY_PRESSED,
    event =>
      if event.getCode == KeyCode.DELETE || PlatformTools.mac && event.getCode == KeyCode.BACK_SPACE && event.isMetaDown
      then
        event.consume()
        delete()
      else if event.getCode == KeyCode.F6 && !event.isShiftDown then
        event.consume()
        moveTo(chosen)
      // On a Mac these come from the menu at the top of the screen, elsewhere the tree has to hear them itself.
      else if !PlatformTools.mac && event.isShortcutDown && !event.isShiftDown && !event.isAltDown &&
        Set(KeyCode.X, KeyCode.C, KeyCode.V)(event.getCode)
      then
        event.consume()
        event.getCode match
          case KeyCode.X => cut()
          case KeyCode.C => copy()
          case _         => paste()
  )

object TreeMenu:
  trait Ide:
    /** Empty for the demo. */
    def root: Option[Path]
    def demoFolder: Path

    /** Writes the demo to disk and opens it. */
    def saveDemo(): Option[Path]

    /** Extensions of the code in this project. */
    def extensions: Set[String]

    /** Saves the open files before others change them on disk. False when the person said no. */
    def settle(): Boolean

    /** While files are changed on disk, the editor and the tree wait. */
    def lock(on: Boolean): Unit

    /** Reads the folder again. Open tabs follow their files through `moved`; `show` is chosen in the tree. */
    def refresh(moved: String => String, show: Option[String], open: Boolean): Unit

    /** Chooses a row without opening it. */
    def quietly(work: => Unit): Unit
    def outside(work: => Unit): Unit
    def status(text: String): Unit
