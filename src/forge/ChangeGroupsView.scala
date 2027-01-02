package forge

import javafx.scene.control.{ListCell, ListView, SplitPane}
import javafx.scene.layout.{Priority, VBox}
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success}

/** The groups of one proposal (roadmap F7), to place where changes of the AI are read: the Proposals window now, the
  * Changes tab of the AI screen later. Each group is marked Accept, Reject or left undecided, remarked on a line, or
  * prepared again; what the accepted groups need is shown before they are applied. After a partial accept the checks
  * and the commit take exactly the accepted set.
  */
final class ChangeGroupsView(root: Path, hooks: ChangeGroupsView.Hooks = ChangeGroupsView.Hooks()):
  import ChangeGroupsView.Choice
  import ChangeGroups.{Group, Line, Split}

  private var split = Option.empty[Split]
  private var choices = Map.empty[String, Choice]
  private var last = Option.empty[ChangeGroups.Accepted]

  private val title = Ui.label("", "section-title wrap")
  private val groups = ListView[Group]()
  groups.setAccessibleText("Groups of the proposal")
  groups.setCellFactory(_ =>
    new ListCell[Group]:
      override def updateItem(item: Group, empty: Boolean): Unit =
        super.updateItem(item, empty)
        getStyleClass.removeAll("warning-text", "muted")
        if empty || item == null then setText(null)
        else
          val mark = choices.getOrElse(item.id, Choice.Undecided) match
            case Choice.Accept    => "✓ "
            case Choice.Reject    => "✗ "
            case Choice.Undecided => "· "
          val files = split.fold(0)(_.files(item.id).size)
          val needs =
            item.needs.flatMap(need => split.flatMap(_.group(need.group)).map(_.title + " (" + need.why + ")"))
          val notes = Vector(s"$files ${if files == 1 then "file" else "files"}") ++
            Option.when(needs.nonEmpty)("needs " + needs.mkString(", ")) ++
            item.conflict.map(_ => "touches your edit: prepare again") ++
            Option.when(item.remarks.nonEmpty)(s"${item.remarks.size} remarks")
          setText(mark + item.title + "  ·  " + notes.mkString("  ·  "))
          if item.conflict.nonEmpty then getStyleClass.add("warning-text")
          else if choices.get(item.id).contains(Choice.Reject) then getStyleClass.add("muted")
  )
  groups.setPrefHeight(150)

  private val lines = ListView[Line]()
  lines.setAccessibleText("Changes of the group")
  lines.getStyleClass.addAll("code-output", "group-lines")
  lines.setCellFactory(_ =>
    new ListCell[Line]:
      override def updateItem(item: Line, empty: Boolean): Unit =
        super.updateItem(item, empty)
        getStyleClass.removeAll("line-add", "line-del", "line-file", "line-stale")
        if empty || item == null then setText(null)
        else
          item.mark match
            case '@' => setText(item.text)
            case '~' => setText("   ⋯")
            case _   => setText(f"${item.number.fold("")(_.toString)}%5s ${item.mark} ${item.text}")
          getStyleClass.add(item.mark match
            case '+' => "line-add"
            case '-' => "line-del"
            case '@' => "line-file"
            case _   => "line-plain")
          if item.stale then getStyleClass.add("line-stale")
  )
  VBox.setVgrow(lines, Priority.ALWAYS)

  private val why = Ui.label("", "muted wrap")
  private val needs = Ui.label("", "warning-text wrap")
  private val said = Ui.label("Nothing is changed until you apply your decisions.", "muted wrap")
  private val made = Ui.label("", "wrap")

  private def selected: Option[Group] = Option(groups.getSelectionModel.getSelectedItem)
  private def choose(choice: Choice): Unit = selected.foreach { group =>
    choices += group.id -> choice
    redraw()
  }

  private val checks = Ui.button("Run Checks")(last.foreach(runChecks))
  private val commit = Ui.button("Commit Accepted…")(last.foreach(commitAccepted))
  private val acceptedRow = Ui.row(made, Ui.space(), checks, commit)
  acceptedRow.setVisible(false)
  acceptedRow.setManaged(false)

  private val groupButtons = Ui.row(
    Ui.button("Accept")(choose(Choice.Accept)),
    Ui.button("Reject")(choose(Choice.Reject)),
    Ui.button("Undecided")(choose(Choice.Undecided)),
    Ui.space(),
    Ui.button("Remark on Line…")(remark()),
    Ui.button("Prepare Again")(prepareAgain())
  )
  private val applyRow = Ui.row(
    Ui.button("Accept All")(split.foreach(one =>
      choices = one.groups.map(_.id -> Choice.Accept).toMap
      redraw()
    )),
    Ui.space(),
    Ui.button("Apply Decisions", "primary-button")(applyDecisions())
  )

  private val top = VBox(8, title, groups, groupButtons)
  private val bottom = VBox(8, why, lines)
  private val parts = SplitPane(top, bottom)
  parts.setOrientation(javafx.geometry.Orientation.VERTICAL)
  parts.setDividerPositions(0.38)
  VBox.setVgrow(parts, Priority.ALWAYS)

  /** The view: put it where the changes are read. */
  val node: VBox = VBox(8, parts, needs, applyRow, said, acceptedRow)
  node.getStyleClass.add("change-groups")

  groups.getSelectionModel.selectedItemProperty.addListener((_, _, now) => showGroup(Option(now)))

  /** The proposal shown, as it was read last. */
  def current: Option[Split] = split

  /** What was accepted last, for the checks and the commit. */
  def accepted: Option[ChangeGroups.Accepted] = last

  /** Shows a waiting proposal, None for none. Hand edits made since it was read are found here. */
  def show(id: Option[String]): Unit =
    val was = split.map(_.id)
    split = id.flatMap(one =>
      ChangeGroups.refresh(root, one).fold(
        problem =>
          said.setText(problem)
          None
        ,
        Some(_)
      )
    )
    if split.map(_.id) != was then choices = Map.empty
    choices = choices.filter((group, _) => split.exists(_.group(group).nonEmpty))
    val keep = selected.map(_.id)
    title.setText(split.fold("No proposal is chosen.")(_.title))
    groups.getItems.setAll(split.fold(Vector.empty[Group])(_.groups).asJava)
    keep.flatMap(one => split.flatMap(_.groups.find(_.id == one))).fold(groups.getSelectionModel.selectFirst())(
      groups.getSelectionModel.select
    )
    if split.isEmpty then showGroup(None)
    redraw()

  private def redraw(): Unit =
    groups.refresh()
    val missing = split.fold(Vector.empty)(_.missing(accepting))
    needs.setText(
      if missing.isEmpty then ""
      else
        "Before accepting: " + missing.map((one, other, why) => s"\"${one.title}\" needs \"${other.title}\" ($why)")
          .mkString("; ")
    )
    needs.setVisible(missing.nonEmpty)
    needs.setManaged(missing.nonEmpty)

  private def accepting = choices.collect { case (group, Choice.Accept) => group }.toSet
  private def rejecting = choices.collect { case (group, Choice.Reject) => group }.toSet

  private def showGroup(group: Option[Group]): Unit =
    why.setText(group.fold("")(one =>
      (Vector(one.why).filter(_.nonEmpty) ++ one.conflict.map("To prepare again: " + _) ++
        one.remarks.map(remark => s"Remark on ${remark.file}:${remark.line}: ${remark.text}")).mkString("\n")
    ))
    lines.getItems.setAll(group.flatMap(one => split.map(ChangeGroups.shown(_, one.id))).getOrElse(Vector.empty).asJava)

  private def remark(): Unit = (split, selected) match
    case (Some(one), Some(group)) =>
      Option(lines.getSelectionModel.getSelectedItem).filter(_.number.nonEmpty).filterNot(_.stale) match
        case None       => said.setText("Choose a line of the group first.")
        case Some(line) =>
          hooks.ask(s"Remark on ${line.file}, line ${line.number.get}", "").foreach(text =>
            ChangeGroups.remark(root, one.id, group.id, line.file, line.number.get, text).fold(
              said.setText,
              _ =>
                said.setText("The remark is kept: prepare the group again to send it to the assistant.")
                show(Some(one.id))
            )
          )
    case _ => said.setText("Choose a group first.")

  private def prepareAgain(): Unit = (split, selected, hooks.provider()) match
    case (Some(one), Some(group), Some(provider)) =>
      said.setText(s"${provider.name} prepares \"${group.title}\" again…")
      InBackground(ChangeGroups.prepareAgain(root, one.id, group.id, provider)) {
        case Success(Right(_)) =>
          said.setText(s"\"${group.title}\" was prepared again. Read it before accepting.")
          // The person may have turned to another proposal meanwhile: that one stays shown.
          if split.exists(_.id == one.id) then show(Some(one.id))
        case Success(Left(problem)) => said.setText(problem)
        case Failure(error)         => said.setText(InBackground.message(error))
      }
    case (Some(_), Some(_), None) => said.setText("Turn on an assistant to prepare the group again.")
    case _                        => said.setText("Choose a group first.")

  private def applyDecisions(): Unit = split.foreach { one =>
    val missing = one.missing(accepting)
    val lost = rejecting.toVector.flatMap(group =>
      one.groups.filter(other => accepting(other.id) && other.needs.exists(_.group == group)).map(other =>
        s"\"${other.title}\" needs \"${one.group(group).fold(group)(_.title)}\""
      )
    )
    val told = missing.map((group, other, why) => s"\"${group.title}\" needs \"${other.title}\" ($why)") ++ lost
    // The dependencies are shown before a partial accept: going on without them is the person's choice.
    val go = told.isEmpty || hooks.confirm(told.mkString("\n") + "\n\nAccept without them?")
    if go then
      ChangeGroups.decide(root, one.id, accepting, rejecting, hooks.unsaved(), Some(one), despite = told.nonEmpty)
        .fold(
          problem =>
            // What the person decided on may be out of date: the proposal is read again, the words stay.
            show(Some(one.id))
            said.setText(problem)
          ,
          decided =>
            said.setText(decided.said)
            decided.accepted.foreach { accepted =>
              last = Some(accepted)
              commit.setDisable(false)
              made.setText("Accepted: " + accepted.files.mkString(", "))
              acceptedRow.setVisible(true)
              acceptedRow.setManaged(true)
            }
            choices = Map.empty
            if decided.accepted.nonEmpty then hooks.changed()
            // This view first, then the place: it may choose another proposal to show, which then stays shown.
            show(decided.left.map(_.id))
            hooks.decided()
        )
  }

  private def runChecks(accepted: ChangeGroups.Accepted): Unit =
    checks.setDisable(true)
    made.setText("Checking " + accepted.files.mkString(", ") + "…")
    InBackground(ChangeGroups.check(root, accepted, hooks.files())) { outcome =>
      checks.setDisable(false)
      made.setText(outcome match
        case Success(Right(words))  => words
        case Success(Left(problem)) => problem
        case Failure(error)         => InBackground.message(error))
    }

  private def commitAccepted(accepted: ChangeGroups.Accepted): Unit =
    hooks.ask("Commit message", accepted.title).foreach(message =>
      InBackground(ChangeGroups.commit(root, accepted, message)) {
        case Success(Right(commit)) =>
          made.setText(s"Committed ${commit.id.take(10)}: exactly the accepted changes" +
            (if commit.staged.isEmpty then ""
             else
               ". Your staged edits of " + commit.staged.mkString(", ") +
                 " could not be moved onto it: stage them again"))
          commitDone()
        case Success(Left(problem)) => made.setText(problem)
        case Failure(error)         => made.setText(InBackground.message(error))
      }
    )

  private def commitDone(): Unit =
    commit.setDisable(true)
    hooks.changed()

object ChangeGroupsView:
  enum Choice:
    case Accept, Reject, Undecided

  /** What the view asks of the place it stands in. `ask` gets a question and the text to start from; `files` are the
    * files of the project, to choose the tests by; `decided` is told after each decision, to list the proposals again.
    */
  case class Hooks(
    unsaved: () => Set[String] = () => Set.empty,
    changed: () => Unit = () => (),
    confirm: String => Boolean = _ => false,
    ask: (String, String) => Option[String] = (_, _) => None,
    provider: () => Option[AiProvider] = () => None,
    files: () => Vector[String] = () => Vector.empty,
    decided: () => Unit = () => ()
  )
