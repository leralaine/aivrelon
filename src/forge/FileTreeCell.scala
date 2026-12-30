package forge

import javafx.scene.control.{OverrunStyle, Tooltip, TreeCell, TreeItem}

/** A row of the project tree. A long name keeps its start, as a sorted list is read, and the row says the whole path
  * when the pointer rests on it; the icon says the kind of file (aivrelon-137). Cut in the middle, the names of a
  * narrow tree all read "Ord...ava" (seen in the window at its least size).
  */
final class FileTreeCell(where: TreeItem[String] => Option[String]) extends TreeCell[String]:
  setTextOverrun(OverrunStyle.ELLIPSIS)
  // A row as wide as its text made the tree wider than its panel: the end was cut by the edge, past the ellipsis
  // (seen in the window). Asking for no width, the row takes the width of the tree and its text is cut in it.
  setPrefWidth(0)
  setMinWidth(0)
  override protected def updateItem(item: String, empty: Boolean): Unit =
    super.updateItem(item, empty)
    if empty || item == null then
      setText(null)
      setGraphic(null)
      setTooltip(null)
    else
      setText(item)
      setGraphic(Option(getTreeItem).map(_.getGraphic).orNull)
      setTooltip(Option(getTreeItem).flatMap(where).map(Tooltip(_)).orNull)
