package forge

import javafx.scene.control.{Button, Hyperlink, Label}
import javafx.scene.layout.{Priority, VBox}

/** What an AI saw, as a person reads it (F6): the parts of one request grouped by kind, each with its version and a
  * mark when it was shortened, left out or had secrets taken out. One component for the assistant, the pipeline and
  * whatever screen shows answers next (the AI screen): give it a `SentContext`.
  */
object ContextView:
  import SentContext.{Fit, Item}

  /** The lines the view shows, also for tests and for a journal: one per part, marks included. */
  def lines(context: SentContext): Vector[String] =
    val head = Vector(
      "What the AI saw" + (if context.model.isEmpty then "" else " · " + context.model.trim.stripPrefix("· ")) +
        " · " + context.summary
    )
    head ++ SentContext.Part.values.toVector.flatMap { part =>
      val items = context.of(part)
      if items.isEmpty then Vector.empty else (part.title + ":") +: items.map("  " + line(_))
    }

  def line(item: Item): String =
    val version = if item.version.isEmpty then "" else s" @${item.version}"
    val size = if item.size > 0 then s" · ${chars(item.size)}" else ""
    val fit = item.fit match
      case Fit.Whole     => ""
      case Fit.Shortened => s" · SHORTENED to ${chars(item.sent)}"
      case Fit.LeftOut   => " · LEFT OUT"
    val why = if item.why.isEmpty then "" else s" (${item.why})"
    val removed =
      if item.removed.isEmpty then ""
      else
        s" · REMOVED ${item.removed.size} ${if item.removed.size == 1 then "secret" else "secrets"}: " +
          item.removed.take(5).mkString("; ") + (if item.removed.size > 5 then "; …" else "")
    item.name + version + size + fit + why + removed

  private def chars(n: Int): String =
    if n >= 10_000 then s"${n / 1000}K characters" else s"$n characters"

  /** The list as a node. */
  def apply(context: SentContext): VBox =
    val box = VBox(2)
    box.getStyleClass.add("context-view")
    box.setAccessibleText("Context: what the AI saw")
    lines(context).zipWithIndex.foreach { (text, at) =>
      val row = Label(text.trim)
      row.setWrapText(true)
      row.getStyleClass.add(
        if at == 0 then "chat-role"
        else if !text.startsWith("  ") then "section-title"
        else if text.contains("LEFT OUT") || text.contains("REMOVED") then "context-warning"
        else if text.contains("SHORTENED") then "context-note"
        else "muted"
      )
      if text.startsWith("  ") then row.setPadding(javafx.geometry.Insets(0, 0, 0, 10))
      box.getChildren.add(row)
    }
    box

  /** A button under an answer that shows and hides the list below it, inside `holder`. */
  def toggle(context: SentContext, holder: VBox): Button =
    val view = apply(context)
    view.setVisible(false)
    view.setManaged(false)
    val title = "Context · " + context.summary
    val button = Button(title)
    button.getStyleClass.add("chip-button")
    button.setAccessibleText("Context: show what the AI saw for this answer")
    button.setOnAction(_ =>
      val on = !view.isVisible
      view.setVisible(on)
      view.setManaged(on)
      button.setText(if on then "Hide context" else title)
    )
    holder.getChildren.addAll(button, view)
    VBox.setVgrow(view, Priority.NEVER)
    button

  /** The facts and assumptions of a plan: a proved fact opens its place with `open`; an unproved one says so. */
  def marks(found: Vector[PlanMarks.Mark], open: (String, Int) => Unit): VBox =
    val box = VBox(2)
    box.getStyleClass.add("context-view")
    box.setAccessibleText("Facts and assumptions")
    val head = Label("Facts and assumptions · " + PlanMarks.summary(found))
    head.getStyleClass.add("chat-role")
    box.getChildren.add(head)
    found.foreach { mark =>
      val node = mark.kind match
        case PlanMarks.Kind.Fact if mark.proved =>
          val link = Hyperlink("Fact: " + mark.text)
          link.setWrapText(true)
          link.setOnAction(_ => mark.place.foreach(open.tupled))
          link
        case PlanMarks.Kind.Fact =>
          val row = Label("Unproved fact" +
            (if mark.where.isEmpty then " (no file and line)"
             else s" (${mark.where} is not in the project)") + ": " + mark.text)
          row.getStyleClass.add("context-warning")
          row
        case PlanMarks.Kind.Assumption =>
          val row = Label("Assumption: " + mark.text)
          row.getStyleClass.add("muted")
          row
      node match
        case label: Label => label.setWrapText(true)
        case _            => ()
      box.getChildren.add(node)
    }
    box
