package forge

import javafx.scene.control.{ListCell, ListView, TextArea}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** Changes that agents and scripts proposed: a person reads them and accepts or rejects them here. */
object ProposalWindow:
  def content(root: java.nio.file.Path, unsaved: () => Set[String], changed: () => Unit): VBox =
    val list = ListView[ChangeSets.Proposal]()
    list.setCellFactory(_ =>
      new ListCell[ChangeSets.Proposal]:
        override def updateItem(item: ChangeSets.Proposal, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty then null else s"${item.title}  ·  ${item.changes.map(_.file).mkString(", ")}")
    )
    list.setPrefHeight(140)
    val diff = TextArea()
    diff.setEditable(false)
    diff.getStyleClass.add("code-output")
    VBox.setVgrow(diff, Priority.ALWAYS)
    val said = Ui.label("Nothing is changed until you apply a proposal.", "muted wrap")
    def selected = Option(list.getSelectionModel.getSelectedItem)
    def refresh(): Unit =
      list.getItems.setAll(ChangeSets.proposals(root).asJava)
      list.getSelectionModel.selectFirst()
      if list.getItems.isEmpty then diff.setText("No proposals wait.")
    def done(result: Either[String, Unit], words: String): Unit =
      said.setText(result.fold(identity, _ => words))
      if result.isRight then changed()
      refresh()
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).foreach { one =>
        diff.setText(ChangeSets.diff(root, one))
        // The rules of the architecture read the files and may ask Git: beside the window, and only for the one shown.
        InBackground(Firewall.marked(Firewall.marks(
          root,
          one.changes.map(change => change.file -> change.after).toMap
        ))) {
          case scala.util.Success(marks) if marks.nonEmpty && list.getSelectionModel.getSelectedItem == one =>
            diff.setText(marks + ChangeSets.diff(root, one))
          case _ => ()
        }
      }
    )
    val buttons = Ui.row(
      Ui.button("Apply", "primary-button")(selected.foreach(one =>
        done(ChangeSets.apply(root, one.id, unsaved(), Some(one)), "Applied: " + one.title)
      )),
      Ui.button("Reject")(selected.foreach(one => done(ChangeSets.reject(root, one.id), "Rejected: " + one.title))),
      Ui.space(),
      Ui.button("Undo Last Applied")(ChangeSets.made(root).lastOption match
        case Some(one) => done(ChangeSets.undo(root, one.id), "Taken back: " + one.title)
        case None      => said.setText("Nothing to take back."))
    )
    refresh()
    VBox(10, list, diff, said, buttons)
