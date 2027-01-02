package forge

import javafx.scene.control.{ComboBox, ListCell, ListView, TextArea}
import javafx.scene.input.{Clipboard, ClipboardContent, MouseButton}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** The Spec Workbench: features, their criteria, what is linked to each and what is proved. The requirements come from
  * the project's format (F5); the project is offered the format it uses, edits made outside aivrelon are shown with
  * their diff, and what the format could not carry over is named.
  */
object PassportWindow:
  /** A criterion of a feature, or the feature alone when none of its criteria is left but something is to be seen:
    * edits made outside (a removal), what the format cannot carry over, or a record that cannot be read.
    */
  private[forge] case class Row(feature: Passport.Feature, item: Option[Passport.Item])

  private[forge] def rows(feature: Passport.Feature): Vector[Row] =
    val source = feature.source
    if feature.items.nonEmpty then feature.items.map(item => Row(feature, Some(item)))
    else if source.edits.nonEmpty || source.losses.nonEmpty || source.broken.nonEmpty then Vector(Row(feature, None))
    else Vector.empty

  /** What the window says about the format of the project, and the formats the person may choose from (none when
    * nothing is to be chosen).
    */
  def formatLine(root: java.nio.file.Path): (String, Vector[SpecFormats.Format]) =
    val found = SpecFormats.detected(root)
    SpecFormats.offer(root) match
      case Some(offer) => offer -> found
      case None        =>
        SpecFormats.active(root) match
          case Right(format) =>
            val chosen = if SpecFormats.chosen(root).nonEmpty then ", chosen for this project" else ""
            s"Requirements: ${format.title}$chosen" -> Vector.empty
          case Left(several) => "Choose the format of requirements" -> several

  /** The edits of the feature made outside aivrelon, each with its diff, and what its format did not carry over. */
  def outside(feature: SpecFormats.Feature): String =
    val edits = feature.edits.map(edit =>
      s"  ${edit.kind} ${edit.id} ${edit.title}\n" + edit.diff.linesIterator.map("    " + _).mkString("\n")
    )
    val lost = feature.losses.map(loss => "  " + loss.said)
    (feature.broken.map("The record of identities " + _) ++ Option.when(edits.nonEmpty)(
      "Edited outside aivrelon since it last saw the document (only the checks of these criteria are out of date):\n" +
        edits.mkString("\n")
    ) ++ Option.when(lost.nonEmpty)("Not carried over by " + feature.format.title + ":\n" + lost.mkString("\n")))
      .mkString("\n")

  /** `scan` reads the project afresh, so that the states are those of the files now. */
  def content(
    scan: () => Project,
    open: (String, Int) => Unit,
    say: String => Unit,
    saved: () => Boolean,
    confirm: (String, String) => Boolean = (_, _) => false
  ): VBox =
    val list = ListView[Row]()
    list.setCellFactory(_ =>
      new ListCell[Row]:
        override def updateItem(row: Row, empty: Boolean): Unit =
          super.updateItem(row, empty)
          setText(if empty then null
          else
            row.item match
              case Some(item) =>
                val edited =
                  if row.feature.source.edits.exists(_.id == item.criterion.id) then "  · edited outside" else ""
                s"${item.state.title}  ·  ${row.feature.name} ${item.criterion.id}  ${item.criterion.title}$edited"
              case None =>
                val edited = if row.feature.source.edits.nonEmpty then "  · edited outside" else ""
                s"No criterion left  ·  ${row.feature.name}$edited")
    )
    VBox.setVgrow(list, Priority.ALWAYS)
    val detail = TextArea()
    detail.setEditable(false)
    detail.setWrapText(true)
    detail.setPrefRowCount(7)
    detail.getStyleClass.add("code-output")
    val said = Ui.label("Name a criterion in code or a test with: spec: <feature>/AC-1.2", "muted wrap")
    val format = Ui.label("", "muted wrap")
    val formats = ComboBox[SpecFormats.Format]()
    formats.setCellFactory(_ =>
      new ListCell[SpecFormats.Format]:
        override def updateItem(one: SpecFormats.Format, empty: Boolean): Unit =
          super.updateItem(one, empty)
          setText(if empty || one == null then null else one.title)
    )
    formats.setButtonCell(formats.getCellFactory.call(null))
    // The active changes of OpenSpec, to archive one: any of them, also one that only removes or renames requirements.
    val changes = ComboBox[String]()
    val archiveButton = Ui.button("Archive Change…")(())
    val archive = Ui.row(changes, archiveButton)
    val use = Ui.button("Use This Format")(())
    def selected = Option(list.getSelectionModel.getSelectedItem)
    // The root of the project as the last reading found it: read on the window's thread without scanning again.
    var root = Option.empty[java.nio.file.Path]
    def refresh(): Unit =
      val index = list.getSelectionModel.getSelectedIndex
      InBackground {
        val project = scan()
        val open =
          if SpecFormats.active(project.root) == Right(SpecFormats.Format.OpenSpec) then OpenSpec.active(project.root)
          else Vector.empty
        (formatLine(project.root), Passport.read(project), project.root, open)
      } { done =>
        done.foreach(found => root = Some(found._3))
        val open = done.map(_._4).getOrElse(Vector.empty)
        val was = Option(changes.getSelectionModel.getSelectedItem)
        changes.getItems.setAll(open.asJava)
        was.filter(open.contains).orElse(open.headOption).foreach(changes.getSelectionModel.select)
        archive.setVisible(open.nonEmpty)
        archive.setManaged(open.nonEmpty)
        val (line, choices) = done.map(_._1).getOrElse("" -> Vector.empty)
        format.setText(line)
        formats.getItems.setAll(choices.asJava)
        if choices.nonEmpty then formats.getSelectionModel.select(0)
        formats.setVisible(choices.nonEmpty)
        formats.setManaged(choices.nonEmpty)
        use.setVisible(choices.nonEmpty)
        use.setManaged(choices.nonEmpty)
        val found = done.map(_._2)
        list.getItems.setAll(found.getOrElse(Vector.empty).flatMap(feature =>
          rows(feature)
        ).asJava)
        list.getSelectionModel.select(index.max(0))
        if list.getItems.isEmpty then
          detail.setText(
            "No requirements with criteria in this project: specs/<feature>/requirements.md, OpenSpec, Spec Kit or Kiro."
          )
      }
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).flatMap(_.item).map(_.criterion.origin).filter(changes.getItems.contains).foreach(
        changes.getSelectionModel.select
      )
      Option(now).filter(_.item.isEmpty).foreach(row =>
        detail.setText(
          s"${row.feature.name}: no criterion is left in ${row.feature.source.document}\n" + outside(row.feature.source)
        )
      )
      Option(now).flatMap(row => row.item.map(row -> _)).foreach { (row, item) =>
        def places(links: Vector[Passport.Link]) =
          if links.isEmpty then "  none" else links.map(link => s"  ${link.file}:${link.line}").mkString("\n")
        val decided = root.fold(Vector.empty[FlightRecorder.Event])(Passport.decisions(_, item)).take(12).map(event =>
          s"  ${FlightRecorder.when(event)}  ${event.kind}: ${event.text}"
        )
        val results = item.run.map(_.tests) match
          case None              => "  not run"
          case Some(None)        => "  not kept: the run counted whole files"
          case Some(Some(Seq())) => "  none told apart"
          case Some(Some(tests)) =>
            tests.map(test => s"  ${test.state.toString.toLowerCase}  ${test.file}: ${test.name}").mkString("\n")
        detail.setText(
          s"${row.feature.name}: ${Passport.summary(row.feature)}\n${item.requirement}\n${item.criterion.id} ${item.criterion.title}\n${Option.when(item.criterion.text !=
              item.criterion.title)(item.criterion.text + "\n").getOrElse("")}${item.state.title}: ${item.why}\nCode:\n${places(item.code)}\nTests:\n${places(item.tests)}\nResults of its tests in the last run:\n$results\nDecisions about these files:\n" +
            (if decided.isEmpty then "  none in the journal of the last month" else decided.mkString("\n")) +
            Option(outside(row.feature.source)).filter(_.nonEmpty).fold("")("\n" + _)
        )
      }
    )
    def show(links: Passport.Item => Vector[Passport.Link]): Unit =
      selected.flatMap(_.item).flatMap(item => links(item).headOption) match
        case Some(link) => open(link.file, link.line)
        case None       => said.setText("Nothing is linked there.")
    list.setOnMouseClicked(event =>
      if event.getButton == MouseButton.PRIMARY && event.getClickCount == 2 then
        selected.foreach(row =>
          row.item.fold(open(row.feature.source.document, 1))(item => open(item.criterion.file, item.criterion.line))
        )
    )
    val buttons = Ui.row(
      Ui.button("Open Code")(show(_.code)),
      Ui.button("Open Test")(show(_.tests)),
      // The tests read the disk, so the edits go there first.
      Ui.button("Run Its Tests", "primary-button")(selected.filter(_ => saved()).foreach { row =>
        said.setText("Running the tests of " + row.feature.name + "...")
        InBackground(Passport.verify(scan(), row.feature.name, format = Some(row.feature.source.format))) { done =>
          said.setText(done.fold(InBackground.message, _.fold(identity, _ => "The run is written down.")))
          refresh()
        }
      }),
      Ui.space(),
      Ui.button("Copy Report")(selected.foreach { row =>
        val copy = ClipboardContent()
        copy.putString(Passport.markdown(row.feature))
        Clipboard.getSystemClipboard.setContent(copy)
        say("The passport of " + row.feature.name + " is copied")
      }),
      // An OpenSpec change is archived as OpenSpec does: its deltas go into the specs, the folder into the archive.
      Ui.button("Take Edits as Seen")(selected.foreach { row =>
        val source = row.feature.source
        if source.edits.isEmpty then said.setText("Nothing of " + row.feature.name + " was edited outside aivrelon.")
        else
          InBackground(SpecFormats.acknowledge(scan().root, source.format, source.name)) { _ =>
            said.setText("The edits of " + row.feature.name + " are taken as seen; run its tests again to prove them.")
            refresh()
          }
      }),
      Ui.button("Refresh")(refresh())
    )
    archiveButton.setOnAction(_ =>
      Option(changes.getSelectionModel.getSelectedItem).foreach { change =>
        if confirm(
            "Archive " + change + "?",
            s"The deltas of $change go into openspec/specs and the change moves to openspec/changes/archive. " +
              "Nothing is archived when one delta cannot be applied."
          )
        then
          InBackground(OpenSpec.archive(scan().root, change)) { done =>
            said.setText(done.fold(
              InBackground.message,
              _.fold(identity, files => s"$change is archived: " + files.mkString(", "))
            ))
            refresh()
          }
      }
    )
    use.setOnAction(_ =>
      Option(formats.getSelectionModel.getSelectedItem).foreach(chosen =>
        InBackground(SpecFormats.choose(scan().root, chosen)) { done =>
          said.setText(done.fold(
            InBackground.message,
            _.fold(identity, _ => s"${chosen.title} is the format of this project.")
          ))
          refresh()
        }
      )
    )
    refresh()
    VBox(10, Ui.row(format, formats, use), list, detail, said, buttons, archive)
