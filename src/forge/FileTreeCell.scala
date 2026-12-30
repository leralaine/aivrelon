package forge

import javafx.scene.control.{OverrunStyle, Tooltip, TreeCell, TreeItem}

/** A row of the project tree. A long name is cut in its middle, so its start and its end ("…Repository.java") both
  * stay, and the row says the whole path when the pointer rests on it (aivrelon-137).
  */
final class FileTreeCell(where: TreeItem[String] => Option[String]) extends TreeCell[String]:
  setTextOverrun(OverrunStyle.CENTER_ELLIPSIS)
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
