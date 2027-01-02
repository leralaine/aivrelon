package forge

import javafx.scene.control.{ListCell, ListView, TextArea}
import javafx.scene.input.{Clipboard, ClipboardContent, MouseButton}
import javafx.scene.layout.{Priority, VBox}
import scala.jdk.CollectionConverters.*

/** The Spec Workbench: features, their criteria, what is linked to each and what is proved. */
object PassportWindow:
  private case class Row(feature: Passport.Feature, item: Passport.Item)

  /** `scan` reads the project afresh, so that the states are those of the files now. `tests` runs the tests of the
    * chosen files with the project's check recipe when its pattern names them (aivrelon-178), None for the found ones.
    */
  def content(
    scan: () => Project,
    open: (String, Int) => Unit,
    say: String => Unit,
    saved: () => Boolean,
    tests: () => Option[Vector[String] => Either[String, Vector[TestResult]]] = () => None
  ): VBox =
    val list = ListView[Row]()
    list.setCellFactory(_ =>
      new ListCell[Row]:
        override def updateItem(row: Row, empty: Boolean): Unit =
          super.updateItem(row, empty)
          setText(if empty then null
          else s"${row.item.state.title}  ·  ${row.feature.name} ${row.item.criterion.id}  ${row.item.criterion.text}")
    )
    VBox.setVgrow(list, Priority.ALWAYS)
    val detail = TextArea()
    detail.setEditable(false)
    detail.setWrapText(true)
    detail.setPrefRowCount(7)
    detail.getStyleClass.add("code-output")
    val said = Ui.label("Name a criterion in code or a test with: spec: <feature>/AC-1.2", "muted wrap")
    def selected = Option(list.getSelectionModel.getSelectedItem)
    def refresh(): Unit =
      val index = list.getSelectionModel.getSelectedIndex
      InBackground(Passport.read(scan())) { found =>
        list.getItems.setAll(found.getOrElse(Vector.empty).flatMap(feature =>
          feature.items.map(Row(feature, _))
        ).asJava)
        list.getSelectionModel.select(index.max(0))
        if list.getItems.isEmpty then
          detail.setText("No specs/<feature>/requirements.md with criteria in this project.")
      }
    list.getSelectionModel.selectedItemProperty.addListener((_, _, now) =>
      Option(now).foreach { row =>
        val item = row.item
        def places(links: Vector[Passport.Link]) =
          if links.isEmpty then "  none" else links.map(link => s"  ${link.file}:${link.line}").mkString("\n")
        val root = row.feature.file.getParent.getParent.getParent
        val decided = Passport.decisions(root, item).take(12).map(event =>
          s"  ${FlightRecorder.when(event)}  ${event.kind}: ${event.text}"
        )
        val results = item.run.map(_.tests) match
          case None              => "  not run"
          case Some(None)        => "  not kept: the run counted whole files"
          case Some(Some(Seq())) => "  none told apart"
          case Some(Some(tests)) =>
            tests.map(test => s"  ${test.state.toString.toLowerCase}  ${test.file}: ${test.name}").mkString("\n")
        detail.setText(
          s"${row.feature.name}: ${Passport.summary(row.feature)}\n${item.requirement}\n${item.criterion.id} ${item.criterion.text}\n${item.state.title}: ${item.why}\nCode:\n${places(item.code)}\nTests:\n${places(item.tests)}\nResults of its tests in the last run:\n$results\nDecisions about these files:\n" +
            (if decided.isEmpty then "  none in the journal of the last month" else decided.mkString("\n"))
        )
      }
    )
    def show(links: Passport.Item => Vector[Passport.Link]): Unit =
      selected.flatMap(row => links(row.item).headOption) match
        case Some(link) => open(link.file, link.line)
        case None       => said.setText("Nothing is linked there.")
    list.setOnMouseClicked(event =>
      if event.getButton == MouseButton.PRIMARY && event.getClickCount == 2 then
        selected.foreach(row =>
          open(
            row.feature.file.getParent.getParent.getParent.relativize(row.feature.file).toString.replace('\\', '/'),
            row.item.criterion.line
          )
        )
    )
    val buttons = Ui.row(
      Ui.button("Open Code")(show(_.code)),
      Ui.button("Open Test")(show(_.tests)),
      // The tests read the disk, so the edits go there first.
      Ui.button("Run Its Tests", "primary-button")(selected.filter(_ => saved()).foreach { row =>
        said.setText("Running the tests of " + row.feature.name + "...")
        val runner = tests()
        InBackground(Passport.verify(scan(), row.feature.name, tests = runner.orNull)) { done =>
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
      Ui.button("Refresh")(refresh())
    )
    refresh()
    VBox(10, list, detail, said, buttons)
