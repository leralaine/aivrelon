package forge

import java.nio.file.Path
import javafx.application.Platform
import javafx.scene.control.{CheckBox, ListCell, ListView, TextArea}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success}

/** Tools → Agents and Battle: who works on the task, how far each is, and the results side by side. */
object BattleWindow:
  /** Someone who can be asked. */
  case class Contender(name: String, ask: String => AiRequest)

  private case class Running(
    name: String,
    state: String,
    result: Option[Battle.Result],
    request: Option[AiRequest],
    tests: Option[Jobs.Job] = None
  )

  def content(
    root: Path,
    project: () => Project,
    open: String,
    contenders: Vector[Contender],
    proposals: () => Unit,
    into: Path = Copies.usual
  ): VBox =
    val task = TextArea()
    task.setPromptText("What should be done?")
    task.setPrefRowCount(3)
    task.setWrapText(true)
    val shared = TextArea(open)
    shared.setPromptText("Files to show them, one on a line")
    shared.setPrefRowCount(3)
    val boxes = contenders.map(one => one -> CheckBox(one.name))
    boxes.foreach(_._2.setSelected(true))
    val runTests = CheckBox("Run the tests of each answer (this runs code the assistant wrote)")
    val list = ListView[Running]()
    list.setPrefHeight(130)
    list.setCellFactory(_ =>
      new ListCell[Running]:
        override def updateItem(item: Running, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty then null else item.result.fold(item.name + ": " + item.state)(_.summary))
    )
    val diff = TextArea()
    diff.setEditable(false)
    diff.getStyleClass.add("code-output")
    VBox.setVgrow(diff, Priority.ALWAYS)
    val said = Ui.label(
      if contenders.isEmpty then "No assistant is set up. Tools → AI Setup."
      else "The project is not changed until you accept a proposal.",
      "muted wrap"
    )
    def selected = Option(list.getSelectionModel.getSelectedItem)
    def update(name: String, change: Running => Running): Unit =
      val at = list.getItems.asScala.indexWhere(_.name == name)
      if at >= 0 then
        val chosen = list.getSelectionModel.getSelectedIndex
        list.getItems.set(at, change(list.getItems.get(at)))
        list.getSelectionModel.select(chosen)
    def busy = list.getItems.asScala.exists(_.result.isEmpty)
    // The project as it was when the task was sent: every answer is made for these files, not for what was saved since.
    var baseline = Option.empty[Path]
    // The copies are for comparing only: they go with the results, or they would pile up by gigabytes.
    var closed = false
    Threads.io(() => Copies.forgetBattles(into))
    var stopped = false
    // The task of the last Start in the ledger of the agents (F11): each contender is an agent of it.
    var ledgerTask = ""
    var settled = false
    def tag(name: String) = AgentLedger.Tag(ledgerTask, "battle", name, "contender")
    // Both what is being asked and what is being tested, and the copy that is made before anybody is asked.
    def stop(): Unit =
      stopped = true
      list.getItems.asScala.foreach { one =>
        one.request.foreach(_.cancel())
        one.tests.foreach(_.cancel())
      }
    def discard(): Unit =
      val copies = list.getItems.asScala.flatMap(_.result).flatMap(_.copy).toVector ++ baseline
      baseline = None
      if copies.nonEmpty then
        Threads.io(() => copies.foreach(copy => scala.util.Try(Copies.delete(copy, into))))
        ()
    def begin(): Unit =
      val chosen = boxes.filter(_._2.isSelected).map(_._1)
      if busy then said.setText("The last task is still being worked on.")
      else if task.getText.trim.isEmpty || chosen.isEmpty then
        said.setText("Write the task and choose at least one assistant.")
      else
        val found = project()
        val files = shared.getText.linesIterator.map(_.trim).filter(name => found.files.exists(_.name == name)).toVector
        val words = task.getText.trim
        val allowed = runTests.isSelected
        diff.clear()
        discard()
        stopped = false
        list.getItems.setAll(chosen.map(one => Running(one.name, "copying the project…", None, None)).asJava)
        FlightRecorder.record(root, "battle", s"started with ${chosen.map(_.name).mkString(", ")}")
        ledgerTask = "battle-" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        settled = false
        AgentLedger.started(root, AgentLedger.Tag(ledgerTask, "battle"))
        val asked = ledgerTask
        val known = found.files.map(_.name)
        def ask(from: Path): Unit = chosen.foreach { one =>
          val begun = System.nanoTime

          /** One conversation: asked-for files are added, and an answer that cannot be used goes back once with why. */
          def round(seen: Vector[String], read: Int, repaired: Int, why: Option[String]): Unit =
            val prompt = Battle.prompt(from, words, seen, known, more = read < Battle.reads, repair = why)
            def finish(answer: Either[String, String]): Unit =
              val seconds = (System.nanoTime - begun) / 1_000_000_000L
              val testing = Jobs.Job("battle-" + one.name, one.name)
              update(one.name, _.copy(state = "trying the answer…", request = None, tests = Some(testing)))
              InBackground(Battle.attempt(from, one.name, answer, allowed, seconds, into, Some(testing))) {
                case Success(result) =>
                  val broken = result.answer.nonEmpty && result.problem.nonEmpty
                  val failing = result.passed.contains(false)
                  // The tests of its copy are a check the contender did not write: a failure is caught by them.
                  result.passed.foreach { passed =>
                    val who = AgentLedger.Tag(asked, "battle", one.name, "contender")
                    AgentLedger.checked(root, who, passed, detail = "tests in its copy")
                    if !passed then AgentLedger.outcome(root, who, AgentLedger.Outcome.Caught)
                  }
                  if !closed && !stopped && repaired < Battle.repairs && (broken || failing) then
                    result.copy.foreach(copy => Threads.io(() => Copies.delete(copy, into)))
                    update(one.name, _.copy(state = "repairing its answer…", tests = None))
                    round(
                      seen,
                      read,
                      repaired + 1,
                      Some(if broken then result.problem
                      else "the tests failed in a copy with your changes: " + result.tests)
                    )
                  else
                    if closed then result.copy.foreach(Copies.delete(_, into))
                    val told = result.copy(read = seen.size - files.size, repaired = repaired)
                    FlightRecorder.record(root, "battle", told.journal)
                    update(one.name, _.copy(result = Some(told)))
                case Failure(problem) => update(
                    one.name,
                    _.copy(result =
                      Some(Battle.Result(one.name, None, None, 0, 0, "not run", None, seconds, Problems.text(problem)))
                    )
                  )
              }
            def heard(answer: Either[String, String]): Unit = answer match
              case Right(text) if !closed && !stopped =>
                Battle.reply(text, known) match
                  case Battle.Reply.Read(more) if read < Battle.reads =>
                    update(one.name, _.copy(state = s"reading ${more.size} more files…", request = None))
                    round((seen ++ more).distinct, read + 1, repaired, None)
                  case Battle.Reply.Broken(problem) if repaired < Battle.repairs =>
                    update(one.name, _.copy(state = "repairing its answer…", request = None))
                    round(seen, read, repaired + 1, Some(problem))
                  case _ => finish(answer)
              // An answer that came just before Stop or the closing of the window is not tried: no tests run after Stop.
              case Right(_) => finish(Left("Stopped"))
              case Left(_)  => finish(answer)
            try
              val request =
                AgentLedger.watch(root, AgentLedger.Tag(asked, "battle", one.name, "contender"))(one.ask(prompt))
              update(
                one.name,
                _.copy(state = if read + repaired == 0 then "asking…" else "asking again…", request = Some(request))
              )
              request.result.whenComplete((result, problem) =>
                Platform.runLater(() =>
                  heard(
                    if problem != null then Left(Problems.text(problem))
                    else if result.cancelled then Left("Stopped")
                    else if result.timedOut then Left("No answer in time")
                    else if result.exitCode != 0 then Left(result.combinedOutput.takeRight(500))
                    else Right(result.stdout)
                  )
                )
              )
            catch case scala.util.control.NonFatal(problem) => finish(Left(Problems.text(problem)))
          round(files, 0, 0, None)
        }
        InBackground(Copies.make(root, "battle-base", into, stopped = () => stopped || closed)) { made =>
          made.fold(problem => Left(Problems.text(problem)), identity) match
            case Left(problem) =>
              list.getItems.clear()
              said.setText(problem)
            case Right(copy) =>
              if closed || stopped then
                Copies.delete(copy, into)
                list.getItems.clear()
                said.setText("Stopped before anybody was asked.")
              else
                baseline = Some(copy)
                said.setText("The project is not changed until you accept a proposal.")
                ask(copy)
        }
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).flatMap(_.result).foreach { result =>
        diff.setText(result.answer.fold(result.problem)(answer =>
          (result.problem +: answer.changes.map((file, text) => s"--- $file\n" + text.getOrElse("(deleted)"))).mkString(
            "\n"
          )
        ))
      }
    )
    val buttons = Ui.row(
      Ui.button("Start", "primary-button")(begin()),
      Ui.button("Stop")(stop()),
      Ui.space(),
      Ui.button("Propose This One to the Project")(selected.flatMap(_.result) match
        case Some(result) =>
          Battle.choose(root, result, Option.when(ledgerTask.nonEmpty)(tag(result.name))).fold(
            said.setText,
            _ =>
              // The others were not chosen: rejected. The chosen one is accepted when its proposal is applied.
              if ledgerTask.nonEmpty && !settled then
                settled = true
                list.getItems.asScala.flatMap(_.result).map(_.name).filterNot(_ == result.name).distinct.foreach(name =>
                  AgentLedger.outcome(root, tag(name), AgentLedger.Outcome.Rejected)
                )
              proposals()
          )
        case None => said.setText("Choose a finished answer in the list."))
    )
    val whole = VBox(10, task, shared, VBox(4, boxes.map(_._2)*), runTests, buttons, list, diff, said)
    def close(): Unit =
      closed = true
      stop()
      discard()
    Ui.whenClosed(whole)(close())
    whole
