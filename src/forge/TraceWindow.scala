package forge

import javafx.animation.{KeyFrame, Timeline}
import javafx.scene.control.{ListCell, ListView, TextArea}
import javafx.scene.layout.{Priority, VBox}
import javafx.util.Duration
import scala.jdk.CollectionConverters.*
import scala.util.{Failure, Success, Try}

/** Tools → Live Backend Map: what a running program told about its requests. */
object TraceWindow:
  private enum Row:
    case Service(name: String)
    case Summary(operation: Traces.Operation)
    case Request(span: Traces.Span, count: Int)
    case Step(depth: Int, span: Traces.Span, share: Double)

  val howTo: String =
    """Nothing has arrived yet.
      |
      |Start the program with OpenTelemetry and send its traces here. For Java, with the OpenTelemetry agent you have:
      |  java -javaagent:opentelemetry-javaagent.jar -Dotel.service.name=shop -Dotel.exporter.otlp.endpoint=ADDRESS -jar app.jar
      |A program started from its .java file needs -Dotel.javaagent.enabled=true too: the agent takes it for a tool of the JDK.
      |Or set OTEL_EXPORTER_OTLP_ENDPOINT=ADDRESS for any OpenTelemetry library that sends protobuf or JSON over HTTP.
      |
      |Only what the program sends is shown.""".stripMargin

  /** `jump` opens a class, with a method when the trace names one, and says whether it was found. */
  def content(
    jump: (String, Option[String]) => Boolean,
    store: Traces.Store = Traces.Store(),
    port: Int = 4318
  ): (VBox, () => Unit) =
    var receiver = Option.empty[Traces.Receiver]
    val list = ListView[Row]()
    VBox.setVgrow(list, Priority.ALWAYS)
    val details = TextArea()
    details.setEditable(false)
    details.setPrefRowCount(8)
    details.getStyleClass.add("code-output")
    val said = Ui.label("Not listening.", "muted wrap")
    var shown = -1L
    var request = Option.empty[String]
    list.setCellFactory(_ =>
      new ListCell[Row]:
        override def updateItem(item: Row, empty: Boolean): Unit =
          super.updateItem(item, empty)
          setText(if empty then null
          else
            item match
              case Row.Service(name) => name
              case Row.Summary(one)  =>
                f"    ${one.name}%s   ${one.calls}%d ${if one.calls == 1 then "call" else "calls"}, ${one.average}%.1f ms on average, ${one.longest}%.1f ms longest" +
                  (if one.failed > 0 then s", ${one.failed} failed" else "") +
                  (if one.targets.nonEmpty then "  → " + one.targets.mkString(", ") else "")
              case Row.Request(span, count) => f"${span.service}  ${span.name}   ${span.millis}%.1f ms, $count steps" +
                  (if span.failed then "  failed" else "")
              case Row.Step(depth, span, share) =>
                f"${"    " * (depth + 1)}${"▮" * (share * 20).round.toInt.max(1)}  ${span.name}  ${span.millis}%.1f ms  (${span.service})" +
                  (if span.failed then "  failed" else ""))
    )
    var requests = false
    def rows(): Vector[Row] =
      val spans = store.spans
      request match
        case Some(trace) =>
          val found = Traces.tree(spans.filter(_.trace == trace))
          val whole = found.map(_._2.millis).maxOption.filter(_ > 0).getOrElse(1.0)
          found.map((depth, span) => Row.Step(depth, span, span.millis / whole))
        case None if requests =>
          val firsts = spans.groupBy(_.trace).values.toVector.flatMap(found =>
            Traces.tree(found).headOption.map(first => first._2 -> found.size)
          )
          firsts.sortBy((first, _) => -first.start).map((first, count) => Row.Request(first, count))
        case None =>
          Traces.operations(spans).groupBy(_.service).toVector.sortBy(_._1).flatMap((service, operations) =>
            Row.Service(service) +: operations.map(Row.Summary(_))
          )
    def refresh(): Unit =
      shown = store.version
      list.getItems.setAll(rows().asJava)
      if list.getItems.isEmpty then
        details.setText(howTo.replace("ADDRESS", receiver.fold("http://127.0.0.1:" + port)(_.address)))
    def listen(): Unit = if receiver.isEmpty then
      Try(Traces.Receiver(store, port)) match
        case Success(started) =>
          receiver = Some(started)
          said.setText("Listening on " + started.address + ", on this computer only.")
          refresh()
        case Failure(problem) => said.setText(s"Port $port cannot be used: " + Problems.text(problem))
    val watch = Timeline(KeyFrame(Duration.seconds(1), _ => if store.version != shown then refresh()))
    watch.setCycleCount(javafx.animation.Animation.INDEFINITE)
    def close(): Unit =
      watch.stop()
      receiver.foreach(_.close())
      receiver = None
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).foreach {
        case Row.Request(span, _) => details.setText(s"Request ${span.trace}\nDouble click to see its steps.")
        case Row.Step(_, span, _) => details.setText((Vector(span.name, f"${span.millis}%.3f ms") ++
            span.attributes.toVector.sorted.map((key, value) => s"$key = ${value.take(500)}")).mkString("\n"))
        case _ => ()
      }
    )
    list.setOnMouseClicked(event =>
      if event.getClickCount == 2 then
        Option(list.getSelectionModel.getSelectedItem).foreach {
          case Row.Request(span, _) => request = Some(span.trace); refresh()
          case Row.Step(_, span, _) =>
            span.source match
              case Some((name, method)) =>
                if !jump(name, method) then said.setText("Not found in this project: " + name)
              case None => said.setText("The trace does not say which code this is.")
          case _ => ()
        }
    )
    val buttons = Ui.row(
      Ui.button("Listen", "primary-button") { listen(); watch.play() },
      Ui.button("Stop") { close(); said.setText("Not listening.") },
      Ui.button("Services") { request = None; requests = false; refresh() },
      Ui.button("Requests") { request = None; requests = true; refresh() },
      Ui.space(),
      Ui.button("Clear") { store.clear(); request = None; refresh() }
    )
    refresh()
    (VBox(10, buttons, list, details, said), () => close())
