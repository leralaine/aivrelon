package forge

import forge.Swarm.{Board, Part, State, Supply}
import javafx.beans.property.SimpleStringProperty
import javafx.collections.FXCollections
import javafx.scene.control.{ComboBox, ListView, TableColumn, TableView, TextField}
import javafx.scene.layout.{Priority, VBox}
import scala.util.Try

/** The swarm of a feature (roadmap F10), to place on the AI screen; Tools → Swarm shows it in a window until then. It
  * shows each subtask's state, role, cost so far and the criteria it serves, the supply and what is left of it, the
  * board, and the integration branch with its checks and Passport. Plan asks the coordinator; Start, Stop, Approve and
  * Publish are separate steps, and Approve lists every part.
  */
final class SwarmView(engine: SwarmEngine, hooks: SwarmView.Hooks = SwarmView.Hooks()):
  private var board = Option.empty[Board]
  private var asking = false

  private val title = Ui.label("Swarm", "section-title")
  private val features = ComboBox[String]()
  features.setAccessibleText("Feature")
  private def number(name: String, value: Long) =
    val field = TextField(value.toString)
    field.setAccessibleText(name)
    field.setPrefColumnCount(5)
    field
  private val usual = Supply.of(hooks.task().fold(Guards.Limits.usual)(_.guards.limits))
  private val workers = number("Workers at once", usual.workers)
  private val tokens = number("Thousands of tokens", usual.tokens)
  private val minutes = number("Minutes", usual.minutes)

  private val mode = Ui.label("", "wrap")
  private val table = TableView[Part]()
  table.setAccessibleText("Subtasks of the swarm")
  private def column(name: String, width: Double)(text: Part => String): TableColumn[Part, String] =
    val made = TableColumn[Part, String](name)
    made.setCellValueFactory(cell => SimpleStringProperty(text(cell.getValue)))
    made.setPrefWidth(width)
    made
  table.getColumns.addAll(
    column("Subtask", 200)(part => s"${part.id}: ${part.subtask.title}"),
    column("Role", 90)(_.subtask.role.title),
    column("State", 90)(_.state.title),
    column("Cost", 120)(_.cost),
    column("Criteria", 120)(part =>
      if part.subtask.criteria.isEmpty then "—" else part.subtask.criteria.mkString(", ")
    ),
    column("Files", 160)(part => if part.subtask.files.isEmpty then "none" else part.subtask.files.mkString(", ")),
    column("Says", 260)(_.words)
  )
  table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN)
  table.setPrefHeight(220)
  VBox.setVgrow(table, Priority.ALWAYS)

  private val supplied = Ui.label("", "muted wrap")
  private val left = Ui.label("", "warning-text wrap")
  private val integration = Ui.label("", "wrap")
  private val said = Ui.label("", "muted wrap")
  private val shared = ListView[String]()
  shared.setAccessibleText("Board of the swarm")
  shared.setPrefHeight(120)

  private def selected: Option[Part] = Option(table.getSelectionModel.getSelectedItem)

  private def supply: Either[String, Supply] =
    Try(Supply(workers.getText.trim.toInt, tokens.getText.trim.toLong, minutes.getText.trim.toLong)).toEither.left.map(
      problem => "Supply: " + InBackground.message(problem)
    )

  private def busy(words: String, after: String = "")(work: => Either[String, Board]): Unit =
    asking = true
    said.setText(words)
    redraw()
    InBackground(work) { done =>
      asking = false
      done.fold(
        problem => said.setText(InBackground.message(problem)),
        {
          case Left(problem) => said.setText(problem)
          case Right(made)   =>
            board = Some(made)
            said.setText(after)
        }
      )
      redraw()
    }

  private val planButton = Ui.button("Plan", "primary-button") {
    (Option(features.getValue).toRight("Choose a feature first"), supply) match
      case (Left(problem), _)            => said.setText(problem)
      case (_, Left(problem))            => said.setText(problem)
      case (Right(feature), Right(kept)) =>
        busy(s"The coordinator splits $feature...")(engine.plan(feature, kept, hooks.task()))
  }
  private val startButton = Ui.button("Start")(board.foreach { now =>
    supply match
      case Left(problem) => said.setText(problem)
      case Right(kept)   =>
        if kept != now.supply then board = Some(engine.supply(now.id, kept))
        engine.start(now.id)
        said.setText("Started: workers begin as the needs, the files and the supply allow")
  })
  private val stopButton = Ui.button("Stop")(board.foreach(now => engine.stop(now.id)))
  // What stands before the approval reads Git, so it is asked beside the window; the person answers on it.
  private val approveButton = Ui.button("Approve...")(board.foreach { now =>
    asking = true
    redraw()
    InBackground(engine.unapprovable(now)) { done =>
      asking = false
      done.fold(problem => Some(InBackground.message(problem)), identity) match
        case Some(problem) => said.setText(problem)
        case None          =>
          val weak = now.check.exists(!_.proved)
          if hooks.confirm(
              "Approve the whole swarm",
              Swarm.approval(now) + (if weak then "\n\nThe Passport has not proved every criterion." else ""),
              "Approve",
              weak
            )
          then busy("Approving...", "Approved. Publishing is its own step.")(engine.approve(now.id))
      redraw()
    }
  })
  private val publishButton = Ui.button("Publish...")(board.foreach { now =>
    if hooks.confirm(
        "Publish the integration branch",
        s"Push ${now.branch} to the remote of the project.",
        "Publish",
        false
      )
    then busy(s"Pushing ${now.branch}...")(engine.publish(now.id))
  })
  private val againButton = Ui.button("Try Again")(for now <- board; part <- selected do
    busy(s"${part.id} waits again")(engine.retry(now.id, part.id)))
  private val mergedButton = Ui.button("Merged")(for now <- board; part <- selected do
    busy(s"Looks for ${part.branch} in ${now.branch}...")(engine.resolved(now.id, part.id)))
  private val dropButton = Ui.button("Drop")(for now <- board; part <- selected do
    if hooks.confirm("Drop the subtask", s"${part.id} is left out; the approval lists it as dropped.", "Drop", false)
    then
      busy(s"Drops ${part.id}")(engine.drop(now.id, part.id)))
  private val checkButton = Ui.button("Run Checks")(board.foreach(now =>
    busy("Runs the checks and the Passport...")(engine.recheck(now.id))
  ))

  val node: VBox = VBox(
    8,
    title,
    Ui.row(
      Ui.field("Feature", features),
      Ui.field("Workers", workers),
      Ui.field("Tokens (k)", tokens),
      Ui.field("Minutes", minutes)
    ),
    Ui.row(planButton, startButton, stopButton, Ui.space(), checkButton, approveButton, publishButton),
    mode,
    table,
    Ui.row(againButton, mergedButton, dropButton),
    supplied,
    left,
    integration,
    shared,
    said
  )
  node.getStyleClass.add("swarm-view")
  table.getSelectionModel.selectedItemProperty.addListener((_, _, _) => redraw())

  // Notices of the engine may arrive out of order: the view always takes the board as it is now.
  private val unlisten = engine.listen(changed =>
    Threads.ui {
      board.filter(_.id == changed.id).flatMap(one => engine.board(one.id)).foreach { latest =>
        board = Some(latest)
        redraw()
      }
    }
  )

  /** The view is gone: it hears the engine no more. */
  def close(): Unit = unlisten()

  /** Reads the features again and shows `shown`, a board of this project, or none. */
  def show(shown: Option[Board]): Unit =
    val names = Specs.read(engine.root).filter(_.requirements.exists(_.criteria.nonEmpty)).map(_.name)
    val chosen = shown.map(_.feature).orElse(Option(features.getValue)).filter(names.contains).orElse(names.headOption)
    features.setItems(FXCollections.observableArrayList(names*))
    chosen.foreach(features.setValue)
    board = shown
    shown.foreach { one =>
      workers.setText(one.supply.workers.toString)
      tokens.setText(one.supply.tokens.toString)
      minutes.setText(one.supply.minutes.toString)
    }
    redraw()

  def shownBoard: Option[Board] = board

  private def redraw(): Unit =
    val chosen = selected.map(_.id)
    val parts = board.fold(Vector.empty[Part])(_.parts)
    table.setItems(FXCollections.observableArrayList(parts*))
    chosen.flatMap(id => parts.find(_.id == id)).foreach(table.getSelectionModel.select)
    val running = board.exists(one => engine.running(one.id))
    mode.setText(board.fold("Choose a feature and press Plan: the coordinator splits it into subtasks.")(one =>
      if one.swarmed then
        s"Swarm for ${one.feature}: ${one.parts.size} subtasks, integration branch ${one.branch}" +
          (if running then " — running" else "")
      else s"One agent does ${one.feature}: it has fewer than two independent parts, so no swarm is offered."
    ))
    supplied.setText(board.fold("")(one =>
      val minutesUsed = if one.started == 0 then 0 else (System.currentTimeMillis() - one.started) / 60_000
      s"Supply: ${one.supply.workers} workers at once (${one.running.size} working), " +
        s"${(one.spent + 999) / 1000}k of ${one.supply.tokens}k tokens, ${if running then minutesUsed else 0} of " +
        s"${one.supply.minutes} minutes"
    ))
    left.setText(board.filter(_.left.nonEmpty).fold("")(one =>
      s"No new workers: ${one.reached}. Left: " +
        one.left.map(part => s"${part.id} (${part.subtask.title})").mkString(", ")
    ))
    left.setVisible(left.getText.nonEmpty)
    left.setManaged(left.isVisible)
    integration.setText(board.fold("")(one =>
      val checked = one.check.fold("not checked yet")(check =>
        s"checks: ${check.words}; Passport: ${if check.passport.isEmpty then "not run" else check.passport}"
      )
      s"Integration branch ${one.branch}: $checked" +
        (if one.approved > 0 then "; approved" else "") + (if one.published then "; published" else "")
    ))
    shared.setItems(FXCollections.observableArrayList(board.fold(Vector.empty[String])(one =>
      one.facts.map(fact =>
        s"Fact: ${fact.text} (${fact.by}${if fact.source.isEmpty then "" else ", " + fact.source})"
      ) ++
        one.decisions.map(decision => s"Decision: ${decision.question}: ${decision.answer}") ++
        one.findings.map(finding => s"Finding: ${finding.criterion} in ${finding.file}: ${finding.problem}")
    )*))
    val part = selected
    planButton.setDisable(asking || running)
    startButton.setDisable(asking || running ||
      board.forall(one => one.finished && one.check.nonEmpty || one.approved > 0))
    stopButton.setDisable(!running)
    checkButton.setDisable(asking || running || board.forall(one => !one.finished || one.copy.isEmpty))
    approveButton.setDisable(asking || running || board.forall(one =>
      one.approved > 0 || !one.finished || !one.check.exists(_.passed.contains(true))
    ))
    publishButton.setDisable(asking || running || board.forall(one => one.approved == 0 || one.published))
    againButton.setDisable(running ||
      !part.exists(one => Set(State.Failed, State.Stopped, State.Left, State.Conflict)(one.state)))
    mergedButton.setDisable(running || !part.exists(_.state == State.Conflict))
    dropButton.setDisable(running || part.forall(one => one.state == State.Running || one.state == State.Done))

object SwarmView:
  /** `confirm(headline, words, action, danger)` asks the person; `task` is the local task the AI screen shows. */
  case class Hooks(
    confirm: (String, String, String, Boolean) => Boolean = (_, _, _, _) => true,
    task: () => Option[Pipeline.Run] = () => None
  )
