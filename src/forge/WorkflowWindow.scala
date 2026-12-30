package forge

import java.nio.file.Path
import java.util.concurrent.{CompletableFuture, TimeUnit}
import javafx.application.Platform
import javafx.scene.control.{Button, CheckBox, ContextMenu, MenuItem, ScrollPane, TextArea, Tooltip}
import javafx.scene.input.MouseDragEvent
import javafx.scene.layout.{HBox, Priority, VBox}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success}

/** Tools → Workflows: the steps as text, the same steps as columns that can be changed with the mouse, and what each of
  * them said. The text stays what counts: a step dragged onto another, added or removed changes its line.
  */
object WorkflowWindow:
  val file = "workflows/check.workflow"

  def content(
    root: Path,
    confirm: String => Boolean,
    saveFiles: () => Boolean,
    ask: String => Option[String] = _ => None,
    agent: () => Option[AiProvider] = () => None
  ): VBox =
    val text = TextArea(Workflow.read(root, file).getOrElse(Workflow.example))
    text.setPrefRowCount(8)
    text.getStyleClass.add("code-output")
    val graph = HBox(14)
    graph.setAlignment(javafx.geometry.Pos.CENTER_LEFT)
    graph.setPadding(javafx.geometry.Insets(8))
    val scroll = ScrollPane(graph)
    scroll.setPrefHeight(150)
    val said = TextArea()
    said.setEditable(false)
    VBox.setVgrow(said, Priority.ALWAYS)
    val note = Ui.label(
      "Steps: " + Workflow.kinds.mkString(", ") +
        ". Write \"name: kind after other\", or add steps below and drag one onto another: the second waits for the first.",
      "muted wrap"
    )
    val allow = CheckBox("Allow tests (they run the code of the project)")
    var states = Map.empty[String, Workflow.Outcome]
    var running = false
    def draw(): Unit =
      Workflow.parse(text.getText) match
        case Left(problem) => graph.getChildren.setAll(Ui.label(problem, "muted wrap"))
        case Right(steps)  =>
          val columns = Workflow.levels(steps)
          graph.getChildren.setAll(columns.zipWithIndex.flatMap { (column, index) =>
            // An arrow between columns: those on the right wait for those on the left.
            Option.when(index > 0)(Ui.label("→", "workflow-arrow"): javafx.scene.Node).toVector :+
              (VBox(
                8,
                column.map { step =>
                  val state = states.get(step.name)
                  val box = Ui.label(
                    step.name + "\n" + step.kind + state.fold("")(found => "\n" + found.state.toString.toLowerCase),
                    "workflow-step"
                  )
                  state.foreach(found => box.getStyleClass.add("workflow-" + found.state.toString.toLowerCase))
                  val about =
                    (Option.when(step.task.nonEmpty)(step.task) ++
                      Option.when(step.after.nonEmpty)("after " + step.after.mkString(", "))).mkString("\n")
                  if about.nonEmpty then box.setTooltip(Tooltip(about))
                  box.setAccessibleText(s"Step ${step.name}, ${step.kind}" +
                    (if step.after.isEmpty then "" else ", after " + step.after.mkString(", ")))
                  // Dragged onto another step, this one comes first and the other waits for it.
                  box.setOnDragDetected(event => if !running then { box.startFullDrag(); event.consume() })
                  box.addEventHandler(
                    MouseDragEvent.MOUSE_DRAG_RELEASED,
                    (event: MouseDragEvent) =>
                      Option(event.getGestureSource).collect { case from: javafx.scene.control.Label =>
                        from.getUserData
                      }.foreach {
                        case first: String if first != step.name =>
                          text.setText(Workflow.Edit.link(text.getText, first, step.name))
                        case _ => ()
                      }
                  )
                  box.setUserData(step.name)
                  val menu = ContextMenu(
                    (Ui.item("Remove step " + step.name)(text.setText(Workflow.Edit.remove(text.getText, step.name))) +:
                      step.after.map(first =>
                        Ui.item(s"Do not wait for $first")(text.setText(Workflow.Edit.unlink(
                          text.getText,
                          first,
                          step.name
                        )))
                      ))*
                  )
                  box.setOnContextMenuRequested(event => menu.show(box, event.getScreenX, event.getScreenY))
                  box
                }*
              ): javafx.scene.Node)
          }.asJava)
      ()
    text.textProperty.addListener((_, _, _) => { states = Map.empty; draw() })
    val palette = Ui.row(
      (Ui.label("Add:", "muted") +: Workflow.kinds.map { kind =>
        val add = Button("+ " + kind)
        add.setAccessibleText("Add a step " + kind)
        add.setOnAction(_ =>
          if kind != "agent" then text.setText(Workflow.Edit.add(text.getText, kind))
          else
            ask("What should the assistant do?").filter(_.trim.nonEmpty).foreach(task =>
              text.setText(Workflow.Edit.add(text.getText, kind, task.trim))
            )
        )
        add: javafx.scene.Node
      })*
    )
    var job = Option.empty[Jobs.Job]
    var question = Option.empty[CompletableFuture[Boolean]]
    def stop(): Unit =
      job.foreach(_.cancel())
      question.foreach(_.complete(false))

    /** Asked from the thread of the run, answered in the window. */
    def approve(step: Workflow.Step, before: Vector[Workflow.Outcome]): Option[Boolean] =
      val answer = CompletableFuture[Boolean]()
      Platform.runLater { () =>
        question = Some(answer)
        if job.exists(_.state == Jobs.State.Cancelled) then answer.complete(false)
        else answer.complete(confirm(s"Step ${step.name}\n\n" + Workflow.report(before)))
        ()
      }
      Some(answer.get(1, TimeUnit.HOURS))
    def start(): Unit = if !running && saveFiles() then
      running = true
      states = Map.empty
      said.clear()
      draw()
      val (steps, allowed) = (text.getText, allow.isSelected)
      val mine = Jobs.Job("workflow", file)
      job = Some(mine)
      val assistant = agent()
      InBackground(Workflow.execute(
        root,
        steps,
        allowed,
        approve,
        job = Some(mine),
        agent = assistant,
        told = outcome =>
          Platform.runLater { () =>
            states += outcome.step.name -> outcome
            said.appendText(s"${outcome.step.name}: ${outcome.state.toString.toLowerCase} — ${outcome.words}\n")
            draw()
          }
      )) { result =>
        running = false
        result match
          case Success(Left(problem)) => said.setText(problem)
          case Success(Right(_))      => said.appendText("Finished.\n")
          case Failure(problem)       => said.appendText(Problems.text(problem))
      }
    val buttons = Ui.row(
      Ui.button("Run", "primary-button")(start()),
      Ui.button("Stop")(stop()),
      Ui.button("Save") {
        note.setText(OwnFiles.write(root, file, text.getText).fold(identity, _ => "Saved: " + file))
      },
      Ui.space(),
      allow
    )
    draw()
    val whole = VBox(10, text, palette, scroll, buttons, said, note)
    Ui.whenClosed(whole)(stop())
    whole
