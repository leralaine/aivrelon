package forge

import java.nio.file.Path
import java.util.concurrent.{CompletableFuture, TimeUnit}
import javafx.application.Platform
import javafx.scene.control.{CheckBox, ScrollPane, TextArea, Tooltip}
import javafx.scene.layout.{HBox, Priority, VBox}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success}

/** Tools → Workflows: the steps as text, the same steps as columns, and what each of them said. */
object WorkflowWindow:
  val file = "workflows/check.workflow"

  def content(root: Path, confirm: String => Boolean, saveFiles: () => Boolean): VBox =
    val text = TextArea(Workflow.read(root, file).getOrElse(Workflow.example))
    text.setPrefRowCount(8)
    text.getStyleClass.add("code-output")
    val graph = HBox(24)
    val scroll = ScrollPane(graph)
    scroll.setPrefHeight(150)
    val said = TextArea()
    said.setEditable(false)
    VBox.setVgrow(said, Priority.ALWAYS)
    val note = Ui.label("Steps: " + Workflow.kinds.mkString(", ") + ". Write \"name: kind after other\".", "muted wrap")
    val allow = CheckBox("Allow tests (they run the code of the project)")
    var states = Map.empty[String, Workflow.Outcome]
    var running = false
    def draw(): Unit =
      Workflow.parse(text.getText) match
        case Left(problem) => graph.getChildren.setAll(Ui.label(problem, "muted wrap"))
        case Right(steps)  =>
          graph.getChildren.setAll(Workflow.levels(steps).map { column =>
            VBox(
              8,
              column.map { step =>
                val state = states.get(step.name)
                val box = Ui.label(
                  step.name + "\n" + step.kind + state.fold("")(found => "\n" + found.state.toString.toLowerCase),
                  "status-pill"
                )
                state.foreach(found => if found.state == Workflow.State.Failed then box.getStyleClass.add("danger"))
                if step.after.nonEmpty then box.setTooltip(Tooltip("after " + step.after.mkString(", ")))
                box
              }*
            ): javafx.scene.Node
          }.asJava)
      ()
    text.textProperty.addListener((_, _, _) => { states = Map.empty; draw() })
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
      InBackground(Workflow.execute(
        root,
        steps,
        allowed,
        approve,
        job = Some(mine),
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
    val whole = VBox(10, text, scroll, buttons, said, note)
    Ui.whenClosed(whole)(stop())
    whole
