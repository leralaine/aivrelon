package forge

import java.nio.file.Path
import javafx.application.Platform
import javafx.scene.control.{CheckBox, ComboBox, ListView, TextArea, TextField}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** Tools → Arena: questions for several assistants, one per stance, a judge's verdict, and the person's decision. */
object ArenaWindow:
  /** `approved` hears the folders of the tasks that an approved verdict made. */
  def content(
    root: Path,
    open: String,
    contenders: Vector[BattleWindow.Contender],
    approved: Vector[String] => Unit = _ => (),
    into: Path = Copies.usual
  ): VBox =
    val title = TextField()
    title.setPromptText("Title of the arena")
    val questions = TextArea()
    questions.setPromptText("Questions, one on a line")
    questions.setPrefRowCount(3)
    questions.setWrapText(true)
    val files = TextArea(open)
    files.setPromptText("Files the questions concern, one on a line")
    files.setPrefRowCount(2)
    val stances = TextArea(Arena.stances.map(stance => s"${stance.name}: ${stance.words}").mkString("\n"))
    stances.setPromptText("Stances, one on a line: name: what it puts first")
    stances.setPrefRowCount(3)
    stances.setWrapText(true)
    val boxes = contenders.map(one => one -> CheckBox(one.name))
    boxes.foreach(_._2.setSelected(true))
    val judge = ComboBox[String]()
    judge.getItems.setAll(contenders.map(_.name).asJava)
    judge.setPromptText("Judge")
    contenders.headOption.foreach(one => judge.getSelectionModel.select(one.name))
    val progress = ListView[String]()
    progress.setPrefHeight(90)
    val verdict = TextArea()
    verdict.setEditable(false)
    verdict.setWrapText(true)
    verdict.setAccessibleText("Verdict")
    VBox.setVgrow(verdict, Priority.ALWAYS)
    val points = ListView[String]()
    points.setPrefHeight(90)
    val point = TextArea()
    point.setPromptText("The words of the chosen point")
    point.setPrefRowCount(2)
    point.setWrapText(true)
    val reason = TextField()
    reason.setPromptText("Why reject (the arena runs again with it)")
    val said = Ui.label(
      if contenders.isEmpty then "No assistant is set up. Tools → AI Setup."
      else "Nothing is built until you approve a verdict.",
      "muted wrap"
    )
    var record = Option.empty[Arena.Record]
    var running = Option.empty[Arena.Run]
    var closed = false
    def chosenPoint = Option(points.getSelectionModel.getSelectedItem).map(_.takeWhile(_ != '.'))
    def show(now: Arena.Record): Unit =
      record = Some(now)
      verdict.setText(Arena.verdictText(now))
      points.getItems.setAll(now.verdict.points.map(one =>
        s"${one.id}. ${if one.pick then "[pick] " else ""}${one.text.linesIterator.mkString(" ")}"
      ).asJava)
      point.clear()
    def told(name: String, state: String): Unit = Platform.runLater(() =>
      if !closed then
        val at = progress.getItems.asScala.indexWhere(_.startsWith(name + ": "))
        if at >= 0 then progress.getItems.set(at, s"$name: $state") else progress.getItems.add(s"$name: $state")
    )
    def brief(): Either[String, Arena.Brief] =
      def list(area: TextArea) =
        area.getText.linesIterator.map(_.trim.stripPrefix("- ").trim).filter(_.nonEmpty).map("- " + _).mkString("\n")
      Arena.Brief.parse(
        s"# ${title.getText.trim}\n## Questions\n${list(questions)}\n## Files\n${list(files)}\n## Stances\n${list(stances)}\n"
      )

    /** `before` is the verdict the person rejected: it is marked so only when the new one is there. */
    def run(wanted: Arena.Brief, before: Option[(Arena.Record, String)]): Unit =
      val speakers = boxes.filter(_._2.isSelected).map(_._1)
      val judging = Option(judge.getSelectionModel.getSelectedItem).flatMap(name => contenders.find(_.name == name))
      if running.nonEmpty then said.setText("The arena is still running.")
      else if speakers.isEmpty || judging.isEmpty then said.setText("Choose at least one assistant and a judge.")
      else
        progress.getItems.clear()
        verdict.clear()
        points.getItems.clear()
        record = None
        said.setText("The contestants are answering, each on its own.")
        FlightRecorder.record(root, "arena", s"started with ${wanted.stances.size} stances")
        val started = Arena.start(
          root,
          wanted,
          Arena.contestants(wanted, speakers.map(one => one.name -> one.ask)),
          judging.get.name -> judging.get.ask,
          into,
          told
        )
        running = Some(started)
        started.result.whenComplete((result, problem) =>
          Platform.runLater(() =>
            running = None
            if !closed then
              Option(problem).map(Problems.text).toLeft(result).flatMap(identity) match
                case Left(why) =>
                  said.setText(why)
                  before.foreach((old, _) => show(old))
                case Right(made) =>
                  before.foreach((old, why) =>
                    Arena.save(root, old.copy(state = Arena.State.Rejected, reason = why)).left.foreach(said.setText)
                    FlightRecorder.record(root, "arena", s"rejected ${old.id}, ran again as ${made.id}")
                  )
                  show(made)
                  said.setText(
                    s"The verdict waits for you: ${made.verdict.points.size} points, ${made.falsePremises.size} false premises."
                  )
          )
        )
    def begin(): Unit = brief().fold(said.setText, run(_, None))
    def waiting(action: Arena.Record => Unit): Unit = record match
      case Some(now) if now.state == Arena.State.Waiting && running.isEmpty => action(now)
      case Some(_) if running.isEmpty => said.setText("This verdict was already decided.")
      case _                          => said.setText("There is no verdict yet.")
    def changed(edit: Arena.Record => Either[String, Arena.Record]): Unit = waiting(now =>
      edit(now).flatMap(next => Arena.save(root, next).map(_ => next)).fold(
        said.setText,
        next => {
          show(next); said.setText("The point is changed. Approve when the verdict is right.")
        }
      )
    )
    points.getSelectionModel.selectedItemProperty.addListener((_, _, _) =>
      chosenPoint.flatMap(id => record.flatMap(_.verdict.points.find(_.id == id))).foreach(one =>
        point.setText(one.text)
      )
    )
    def stop(): Unit = running.foreach(_.cancel())
    val buttons = Ui.row(
      Ui.button("Start", "primary-button")(begin()),
      Ui.button("Stop")(stop()),
      Ui.space(),
      Ui.label("Judge:"),
      judge
    )
    val editing = Ui.row(
      Ui.button("Save Point")(chosenPoint match
        case Some(id) if point.getText.trim.nonEmpty => changed(Arena.edit(_, id, point.getText))
        case Some(_)                                 => said.setText("Write the point, or remove it.")
        case None                                    => said.setText("Choose a point in the list.")),
      Ui.button("Remove Point")(chosenPoint match
        case Some(id) => changed(Arena.edit(_, id, ""))
        case None     => said.setText("Choose a point in the list."))
    )
    val deciding = Ui.row(
      Ui.button("Approve", "primary-button")(waiting(now =>
        Arena.approve(root, now).fold(
          said.setText,
          done =>
            show(done)
            said.setText("Approved. Tasks: " + done.tasks.map(name => s"specs/$name").mkString(", "))
            approved(done.tasks)
        )
      )),
      reason,
      Ui.button("Reject and Run Again")(waiting(now =>
        Arena.rejected(now.brief, reason.getText).fold(
          said.setText,
          next =>
            val why = next.rejected.last
            reason.clear()
            run(next, Some(now -> why))
        )
      ))
    )
    javafx.scene.layout.HBox.setHgrow(reason, Priority.ALWAYS)
    val whole = VBox(
      10,
      title,
      questions,
      files,
      stances,
      VBox(4, boxes.map(_._2)*),
      buttons,
      progress,
      verdict,
      points,
      point,
      editing,
      deciding,
      said
    )
    Ui.whenClosed(whole) {
      closed = true
      stop()
    }
    whole
