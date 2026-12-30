package forge

import java.nio.file.Path
import javafx.scene.Node
import javafx.scene.control.TreeItem
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/** The folders of the project tree. What a folder holds is read each time it is opened, and the items it had before are
  * forgotten, so `paths` and `folders` know only what is in the tree now. `reading` runs around the filling of an
  * opened folder.
  */
final class FolderTree(
  list: Path => Vector[(Path, Boolean)],
  folderIcon: () => Node,
  fileIcon: String => Node,
  reading: (() => Unit) => Unit
):
  /** Items of files. */
  val paths = mutable.Map.empty[TreeItem[String], Path]
  val folders = mutable.Map.empty[TreeItem[String], Path]

  def clear(): Unit =
    paths.clear()
    folders.clear()

  /** The folders under `item` that are open now. */
  def openUnder(item: TreeItem[String]): Set[Path] =
    def under(item: TreeItem[String]): Iterator[Path] =
      item.getChildren.asScala.iterator.filter(_.isExpanded).flatMap(child =>
        folders.get(child).iterator ++ under(child)
      )
    under(item).toSet

  def fill(item: TreeItem[String], folder: Path, open: Set[Path]): Unit =
    item.getChildren.forEach(forget)
    item.getChildren.setAll(list(folder).map { (path, isFolder) =>
      val name = path.getFileName.toString
      if isFolder then folderItem(name, path, open)
      else
        val leaf = TreeItem(name, fileIcon(name))
        paths(leaf) = path
        leaf
    }.asJava)

  private def forget(item: TreeItem[String]): Unit =
    paths -= item
    folders -= item
    item.getChildren.forEach(forget)

  /** A folder is read when it is first opened, so a huge one costs nothing until then. */
  private def folderItem(name: String, path: Path, open: Set[Path]): TreeItem[String] =
    val item = TreeItem(name, folderIcon())
    folders(item) = path
    // Something to open. It is replaced by what is really there.
    item.getChildren.add(TreeItem(""))
    item.expandedProperty().addListener((_, _, expanded) =>
      // An item that left the tree stays quiet.
      if expanded && folders.contains(item) then
        // The first reading opens what was asked for, a later one what the user had open.
        val first = item.getChildren.asScala.forall(child => !paths.contains(child) && !folders.contains(child))
        val inside = if first then open else openUnder(item)
        reading(() => fill(item, path, inside))
    )
    if open(path) then item.setExpanded(true)
    item
