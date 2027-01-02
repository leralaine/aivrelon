package forge

import javafx.scene.control.{ListCell, ListView}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** Changes that agents and scripts proposed: a person reads them by groups of meaning and accepts, rejects or remarks
  * each group here (`ChangeGroupsView`).
  */
object ProposalWindow:
  def content(root: java.nio.file.Path, hooks: ChangeGroupsView.Hooks): VBox =
    val list = ListView[ChangeSets.Proposal]()
    list.setAccessibleText("Proposals")
    list.setCellFactory(_ =>
      new ListCell[ChangeSets.Proposal]:
        override def updateItem(item: ChangeSets.Proposal, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty then null else s"${item.title}  ·  ${item.changes.map(_.file).mkString(", ")}")
    )
    list.setPrefHeight(90)
    val marks = Ui.label("", "warning-text wrap")
    val said = Ui.label("", "muted wrap")
    def selected = Option(list.getSelectionModel.getSelectedItem)
    lazy val groups: ChangeGroupsView = ChangeGroupsView(root, hooks.copy(decided = () => refresh()))
    def refresh(): Unit =
      val keep = selected.map(_.id)
      list.getItems.setAll(ChangeSets.proposals(root).asJava)
      keep.flatMap(id => list.getItems.asScala.find(_.id == id)).fold(list.getSelectionModel.selectFirst())(
        list.getSelectionModel.select
      )
      if list.getItems.isEmpty then groups.show(None)
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      marks.setText("")
      groups.show(Option(now).map(_.id))
      Option(now).foreach { one =>
        // The rules of the architecture read the files and may ask Git: beside the window, and only for the one shown.
        InBackground(Firewall.marked(Firewall.marks(
          root,
          one.changes.map(change => change.file -> change.after).toMap
        ))) {
          case scala.util.Success(found) if found.nonEmpty && list.getSelectionModel.getSelectedItem == one =>
            marks.setText(found.trim)
          case _ => ()
        }
      }
    )
    val buttons = Ui.row(
      Ui.button("Refresh")(refresh()),
      Ui.space(),
      Ui.button("Undo Last Applied")(ChangeSets.made(root).lastOption match
        case Some(one) =>
          val result = ChangeSets.undo(root, one.id)
          said.setText(result.fold(identity, _ => "Taken back: " + one.title))
          if result.isRight then hooks.changed()
          refresh()
        case None => said.setText("Nothing to take back."))
    )
    VBox.setVgrow(groups.node, Priority.ALWAYS)
    refresh()
    VBox(10, list, marks, groups.node, buttons, said)
